/**
 * tenantUtils.js
 *
 * Explicit multi-tenant isolation helpers for HostelCare ("production" vs "play_demo").
 * Legacy documents missing tenantId are treated safely as "production" during migration rollout,
 * while "play_demo" queries strictly match ONLY { tenantId: "play_demo" }.
 */

const mongoose = require("mongoose");

const TENANT_IDS = Object.freeze({
  PRODUCTION: "production",
  PLAY_DEMO: "play_demo"
});

const VALID_TENANTS = Object.freeze([
  TENANT_IDS.PRODUCTION,
  TENANT_IDS.PLAY_DEMO
]);

function isValidTenantId(value) {
  if (typeof value !== "string") return false;
  return VALID_TENANTS.includes(value.trim().toLowerCase());
}

function isMissingTenantValue(value) {
  return value === undefined || value === null || (typeof value === "string" && value.trim() === "");
}

/**
 * Resolves a stored document's tenantId cleanly.
 * Missing/null/empty values represent legacy pre-migration "production" records.
 * Returns null for invalid strings (e.g. "staging") or invalid non-string types (e.g. 123, {})
 * so corrupt/forged values never implicitly match "production" or "play_demo".
 */
function resolveTenantId(value) {
  if (isMissingTenantValue(value)) {
    return TENANT_IDS.PRODUCTION;
  }
  if (typeof value === "string") {
    const clean = value.trim().toLowerCase();
    if (VALID_TENANTS.includes(clean)) {
      return clean;
    }
  }
  return null;
}

function isSameTenant(tenantA, tenantB) {
  const resolvedA = resolveTenantId(tenantA);
  const resolvedB = resolveTenantId(tenantB);
  return Boolean(resolvedA && resolvedB && resolvedA === resolvedB);
}

/**
 * Builds a MongoDB filter constraining queries strictly to tenantId.
 * - "play_demo": matches ONLY explicit tenantId === "play_demo"
 * - "production": matches "production" OR legacy missing/null/empty tenantId
 * - invalid tenant: returns an unmatchable sentinel query
 */
function buildTenantFilter(tenantId) {
  const resolved = resolveTenantId(tenantId);
  if (resolved === TENANT_IDS.PLAY_DEMO) {
    return { tenantId: TENANT_IDS.PLAY_DEMO };
  }
  if (resolved === TENANT_IDS.PRODUCTION) {
    return {
      $or: [
        { tenantId: TENANT_IDS.PRODUCTION },
        { tenantId: { $exists: false } },
        { tenantId: null },
        { tenantId: "" }
      ]
    };
  }
  return { tenantId: "__invalid_unmatchable_tenant__" };
}

/**
 * Merges a base MongoDB query filter with the mandatory tenant filter without clobbering existing $or/$and clauses.
 */
function applyTenantFilter(baseQuery = {}, tenantId) {
  const tenantFilter = buildTenantFilter(tenantId);
  const query = { ...baseQuery };

  if (tenantFilter.tenantId !== undefined) {
    if (query.tenantId && query.tenantId !== tenantFilter.tenantId) {
      query.$and = [...(Array.isArray(query.$and) ? query.$and : []), tenantFilter];
      delete query.tenantId;
    } else {
      query.tenantId = tenantFilter.tenantId;
    }
    return query;
  }

  // tenantFilter uses $or for legacy production compatibility
  if (query.$or) {
    query.$and = [...(Array.isArray(query.$and) ? query.$and : []), tenantFilter];
  } else {
    query.$or = tenantFilter.$or;
  }
  return query;
}

/**
 * Builds a tenant-scoped warden lookup query for complaint/task notifications.
 * Prevents demo tenant activity from notifying the production Chief Warden.
 */
function buildScopedWardenNotificationQuery(hostelRegex, tenantId, chiefEmail) {
  const resolved = resolveTenantId(tenantId);
  const orBranches = [
    { isChiefWarden: true },
    { hostelName: { $regex: hostelRegex } }
  ];
  if (resolved === TENANT_IDS.PRODUCTION && chiefEmail) {
    orBranches.push({ email: chiefEmail });
  }
  return applyTenantFilter(
    {
      role: "warden",
      $or: orBranches
    },
    resolved
  );
}

/**
 * Resolves User.findById cleanly whether backed by Mongoose Query (.select/.lean) or a unit-test Promise mock.
 */
async function resolveUserById(UserModel, userId, selectExpr = "-password") {
  if (!UserModel || !userId) return null;
  const queryOrPromise = UserModel.findById(userId);
  if (queryOrPromise && typeof queryOrPromise.select === "function") {
    return await queryOrPromise.select(selectExpr);
  }
  return await queryOrPromise;
}

/**
 * Checks if User.findById can safely be called (connected DB or mocked in tests).
 */
function canQueryUserModel(UserModel) {
  if (!UserModel) return false;
  if (mongoose.connection && mongoose.connection.readyState === 1) return true;
  return UserModel.findById !== mongoose.Model.findById;
}

module.exports = {
  TENANT_IDS,
  VALID_TENANTS,
  isValidTenantId,
  isMissingTenantValue,
  resolveTenantId,
  isSameTenant,
  buildTenantFilter,
  applyTenantFilter,
  buildScopedWardenNotificationQuery,
  resolveUserById,
  canQueryUserModel
};
