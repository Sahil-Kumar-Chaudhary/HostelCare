const express = require("express");
const User = require("../models/User");
const auth = require("../middleware/auth");
const { isChiefWardenUser } = require("../utils/hostelUtils");
const { resolveTenantId } = require("../utils/tenantUtils");

const multer = require('multer');
const upload = multer({
  storage: multer.memoryStorage(),
  limits: { fileSize: 5 * 1024 * 1024 }, // 5 MB
  fileFilter: (req, file, cb) => {
    if (['image/jpeg', 'image/png', 'image/webp'].includes(file.mimetype)) {
      cb(null, true);
    } else {
      cb(new Error('Only JPEG, PNG, and WebP images are allowed.'));
    }
  }
});

const router = express.Router();

const PROTECTED_IDENTITY_FIELDS = [
  "tenantId",
  "role",
  "isChiefWarden",
  "isActive",
  "mustChangePassword",
  "studentId",
  "staffId",
  "wardenId",
  "department"
];

function normalizeScopeField(value) {
  return typeof value === "string" ? value.trim().toLowerCase() : "";
}

const getProfileHandler = async (req, res) => {
  try {
    const user = await User.findById(req.user.userId).select("-password");

    if (!user) {
      return res.status(404).json({
        message: "User not found"
      });
    }

    if (user.isActive === false) {
      return res.status(403).json({
        message: "Account has been deactivated."
      });
    }

    res.json({
      user: {
        id: user._id,
        tenantId: resolveTenantId(user.tenantId),
        name: user.name,
        studentId: user.studentId || "",
        staffId: user.staffId || "",
        wardenId: user.wardenId || "",
        gender: user.gender || "",
        email: user.email,
        phone: user.phone || "",
        collegeName: user.collegeName || "",
        course: user.course || "",
        currentYear: user.currentYear || "",
        semester: user.semester || "",
        hostelName: user.hostelName || "",
        hostelBlock: user.hostelBlock || "",
        roomNumber: user.roomNumber || "",
        profilePhoto: user.profilePhoto || "",
        role: user.role,
        isChiefWarden: isChiefWardenUser(user)
      }
    });
  } catch (error) {
    console.error("Profile error:", error.message);

    res.status(500).json({
      message: "Server error"
    });
  }
};

router.get("/", auth, getProfileHandler);

const updateProfileHandler = async (req, res) => {
  try {
    const body = req.body || {};

    for (const field of PROTECTED_IDENTITY_FIELDS) {
      if (Object.prototype.hasOwnProperty.call(body, field) && body[field] !== undefined) {
        return res.status(403).json({
          message: `Protected field "${field}" cannot be modified via self-service profile updates`
        });
      }
    }

    const {
      name,
      email,
      hostelBlock,
      roomNumber,
      phone,
      collegeName,
      course,
      currentYear,
      semester,
      hostelName
    } = body;

    const user = await User.findById(req.user.userId);
    if (!user) {
      return res.status(404).json({
        message: "User not found"
      });
    }

    if (user.isActive === false) {
      return res.status(403).json({
        message: "Account has been deactivated."
      });
    }

    if (hostelName !== undefined && (typeof hostelName !== "string" || !hostelName.trim())) {
      return res.status(400).json({
        message: "Hostel name cannot be empty"
      });
    }

    if (hostelName !== undefined && normalizeScopeField(hostelName) !== normalizeScopeField(user.hostelName || "")) {
      return res.status(403).json({
        message: "Hostel assignment cannot be changed through self-service profile updates. Contact administration."
      });
    }

    if (hostelBlock !== undefined && normalizeScopeField(hostelBlock) !== normalizeScopeField(user.hostelBlock || "")) {
      return res.status(403).json({
        message: "Hostel block cannot be changed through self-service profile updates. Contact administration."
      });
    }

    if (user.role === "student" && (!name || !String(name).trim() || !email || !String(email).trim() || !roomNumber || !String(roomNumber).trim())) {
      return res.status(400).json({
        message: "Please provide all required fields (name, email, roomNumber)"
      });
    } else if (user.role !== "student" && (!name || !String(name).trim() || !email || !String(email).trim())) {
      return res.status(400).json({
        message: "Please provide all required fields (name, email)"
      });
    }

    const trimmedEmail = String(email).trim().toLowerCase();

    const existingUser = await User.findOne({ email: trimmedEmail });
    if (existingUser && existingUser._id.toString() !== req.user.userId) {
      return res.status(409).json({
        message: "Email is already in use by another user"
      });
    }

    user.name = String(name).trim();
    user.email = trimmedEmail;
    if (phone !== undefined) {
      user.phone = String(phone).trim();
    }
    if (user.role === "student") {
      if (roomNumber !== undefined) {
        user.roomNumber = String(roomNumber).trim();
      }
      if (collegeName !== undefined) {
        user.collegeName = String(collegeName).trim();
      }
      if (course !== undefined) {
        user.course = String(course).trim();
      }
      if (currentYear !== undefined) {
        user.currentYear = String(currentYear).trim();
      }
      if (semester !== undefined) {
        user.semester = String(semester).trim();
      }
    }

    await user.save();

    res.status(200).json({
      message: "Profile updated successfully",
      user: {
        id: user._id,
        tenantId: resolveTenantId(user.tenantId),
        name: user.name,
        studentId: user.studentId || "",
        staffId: user.staffId || "",
        wardenId: user.wardenId || "",
        email: user.email,
        phone: user.phone || "",
        collegeName: user.collegeName || "",
        course: user.course || "",
        currentYear: user.currentYear || "",
        semester: user.semester || "",
        hostelName: user.hostelName || "",
        hostelBlock: user.hostelBlock || "",
        roomNumber: user.roomNumber || "",
        profilePhoto: user.profilePhoto || "",
        role: user.role,
        isChiefWarden: isChiefWardenUser(user)
      }
    });

  } catch (error) {
    console.error("Update profile error:", error.message);
    res.status(500).json({
      message: "Server error"
    });
  }
};

router.put("/", auth, updateProfileHandler);


router.post("/photo", auth, (req, res, next) => {
  upload.single('photo')(req, res, (err) => {
    if (err) {
      if (err.code === 'LIMIT_FILE_SIZE') {
        return res.status(400).json({ message: "Image must be 5 MB or smaller." });
      }
      return res.status(400).json({ message: err.message });
    }
    next();
  });
}, async (req, res) => {
  try {
    if (!req.file) {
      return res.status(400).json({ message: "No photo provided" });
    }

    const user = await User.findById(req.user.userId);
    if (!user) {
      return res.status(404).json({ message: "User not found" });
    }
    if (user.isActive === false) {
      return res.status(403).json({ message: "Account has been deactivated." });
    }

    const base64Image = req.file.buffer.toString('base64');
    user.profilePhoto = `data:${req.file.mimetype};base64,${base64Image}`;
    await user.save();

    res.status(200).json({
      message: "Profile photo updated successfully",
      photoUrl: user.profilePhoto
    });
  } catch (error) {
    console.error("Profile photo upload error:", error);
    res.status(500).json({ message: "Server error during photo upload" });
  }
});

router.delete("/photo", auth, async (req, res) => {
  try {
    const user = await User.findById(req.user.userId);
    if (!user) {
      return res.status(404).json({ message: "User not found" });
    }
    if (user.isActive === false) {
      return res.status(403).json({ message: "Account has been deactivated." });
    }

    user.profilePhoto = "";
    await user.save();

    res.status(200).json({
      message: "Profile photo removed successfully"
    });
  } catch (error) {
    console.error("Profile photo remove error:", error);
    res.status(500).json({ message: "Server error during photo removal" });
  }
});

router.getProfileHandler = getProfileHandler;
router.updateProfileHandler = updateProfileHandler;

module.exports = router;