const jwt = require("jsonwebtoken");
const User = require("../models/User");
const { TENANT_IDS, isValidTenantId, resolveTenantId } = require("../utils/tenantUtils");
const { isChiefWardenUser } = require("../utils/hostelUtils");

function buildVerifiedUserContext(user) {
  return {
    userId: user._id.toString(),
    role: String(user.role || "").trim().toLowerCase(),
    tenantId: resolveTenantId(user.tenantId),
    isChiefWarden: isChiefWardenUser(user),
    hostelName: user.hostelName || "",
    hostelBlock: user.hostelBlock || "",
    isActive: user.isActive !== false,
    _verifiedUser: true
  };
}

const auth = async (req, res, next) => {
  try {
    const authHeader = req.headers.authorization;

    if (!authHeader || !authHeader.startsWith("Bearer ")) {
      return res.status(401).json({
        message: "Authentication required"
      });
    }

    const token = authHeader.split(" ")[1];
    const decoded = jwt.verify(token, process.env.JWT_SECRET);

    if (!decoded || !decoded.userId) {
      return res.status(401).json({
        message: "Invalid or expired token"
      });
    }

    const userQuery = User.findById(decoded.userId);
    const user = userQuery && typeof userQuery.select === "function"
      ? await userQuery.select("-password")
      : await userQuery;

    if (!user) {
      return res.status(401).json({
        message: "Account not found or no longer valid"
      });
    }

    if (user.isActive === false) {
      return res.status(403).json({
        message: "Account has been deactivated. Please contact your administrator."
      });
    }

    const serverRole = String(user.role || "").trim().toLowerCase();
    const tokenRole = decoded.role ? String(decoded.role).trim().toLowerCase() : null;
    if (tokenRole && tokenRole !== serverRole) {
      return res.status(401).json({
        message: "Token role mismatch"
      });
    }

    const serverTenantId = resolveTenantId(user.tenantId);
    if (!serverTenantId) {
      return res.status(401).json({
        message: "Account tenant configuration is invalid"
      });
    }

    if (decoded.tenantId !== undefined) {
      if (!isValidTenantId(decoded.tenantId) || resolveTenantId(decoded.tenantId) !== serverTenantId) {
        return res.status(401).json({
          message: "Token tenant mismatch"
        });
      }
    } else if (serverTenantId !== TENANT_IDS.PRODUCTION) {
      // Legacy JWTs without tenantId belong strictly to pre-migration production accounts
      return res.status(401).json({
        message: "Token missing tenant claim for isolated tenant"
      });
    }

    req.user = buildVerifiedUserContext(user);
    next();
  } catch (error) {
    return res.status(401).json({
      message: "Invalid or expired token"
    });
  }
};

/**
 * Reusable role authorization middleware generator
 * @param  {...string} allowedRoles Roles permitted to access the route
 */
const requireRole = (...allowedRoles) => {
  const normalized = allowedRoles.map((r) => r.toLowerCase());
  return (req, res, next) => {
    if (!req.user || !req.user.role) {
      return res.status(401).json({
        message: "Authentication required"
      });
    }

    if (req.user.isActive === false) {
      return res.status(403).json({
        message: "Account has been deactivated. Please contact your administrator."
      });
    }

    const userRole = req.user.role.toLowerCase();
    if (!normalized.includes(userRole)) {
      return res.status(403).json({
        message: `Forbidden: requires one of [${allowedRoles.join(", ")}] role`
      });
    }

    next();
  };
};

// Reusable helpers attached directly to auth function
auth.requireRole = requireRole;
auth.requireWarden = requireRole("warden");
auth.requireStaff = requireRole("staff", "warden");
auth.requireStudent = requireRole("student");
auth.buildVerifiedUserContext = buildVerifiedUserContext;

module.exports = auth;
module.exports.auth = auth;
module.exports.requireRole = requireRole;
module.exports.requireWarden = auth.requireWarden;
module.exports.requireStaff = auth.requireStaff;
module.exports.requireStudent = auth.requireStudent;
module.exports.buildVerifiedUserContext = buildVerifiedUserContext;