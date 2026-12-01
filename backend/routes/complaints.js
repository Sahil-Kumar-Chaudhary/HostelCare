const express = require("express");
const mongoose = require("mongoose");
const Complaint = require("../models/Complaint");
const User = require("../models/User");
const Notification = require("../models/Notification");
const auth = require("../middleware/auth");
const { buildHostelRegex, isHostelMatch, buildBlockFilter, isChiefWardenUser, CHIEF_WARDEN_EMAIL } = require("../utils/hostelUtils");

const multer = require("multer");
const upload = multer({
  storage: multer.memoryStorage(),
  limits: { fileSize: 5 * 1024 * 1024 }, // 5 MB
  fileFilter: (req, file, cb) => {
    if (["image/jpeg", "image/png", "image/webp"].includes(file.mimetype)) {
      cb(null, true);
    } else {
      cb(new Error("Only JPEG, PNG, and WebP images are allowed."));
    }
  }
});

const router = express.Router();

const IDEMPOTENCY_KEY_PATTERN = /^[A-Za-z0-9._:-]{8,128}$/;

function extractIdempotencyKey(req) {
  const headerRaw = typeof req.get === "function"
    ? req.get("Idempotency-Key")
    : req.headers && req.headers["idempotency-key"];
  const bodyRaw = req.body ? req.body.clientRequestId : undefined;

  if (headerRaw !== undefined && (typeof headerRaw !== "string" || !headerRaw.trim())) {
    return { error: "Idempotency-Key header must be a non-empty string." };
  }
  if (bodyRaw !== undefined && (typeof bodyRaw !== "string" || !bodyRaw.trim())) {
    return { error: "clientRequestId must be a non-empty string." };
  }

  const headerKey = typeof headerRaw === "string" ? headerRaw.trim() : undefined;
  const bodyKey = typeof bodyRaw === "string" ? bodyRaw.trim() : undefined;

  if (headerKey && bodyKey && headerKey !== bodyKey) {
    return { error: "Idempotency-Key header and clientRequestId field must match." };
  }

  const key = headerKey || bodyKey;
  if (!key) {
    return { key: undefined };
  }

  if (!IDEMPOTENCY_KEY_PATTERN.test(key)) {
    return {
      error: "Invalid idempotency key format. Use 8-128 characters from [A-Za-z0-9._:-]."
    };
  }

  return { key };
}

function isDuplicateKeyError(error) {
  if (!error) return false;
  return error.code === 11000 || (error.cause && error.cause.code === 11000);
}

async function resolveExistingIdempotentResponse(key, studentId, res) {
  const existing = await Complaint.findOne({ clientRequestId: key });
  if (!existing) {
    return false;
  }
  if (existing.student.toString() !== studentId.toString()) {
    res.status(409).json({
      message: "Idempotency key conflicts with an existing request."
    });
    return true;
  }
  res.status(200).json({
    message: "Complaint already registered",
    idempotentReplay: true,
    complaint: existing
  });
  return true;
}

const createComplaintHandler = async (req, res) => {
  let idempotencyKey;
  try {
    const keyResult = extractIdempotencyKey(req);
    if (keyResult.error) {
      return res.status(400).json({ message: keyResult.error });
    }
    idempotencyKey = keyResult.key;

    // 1. Verify student session and retrieve trusted student profile
    const student = await User.findById(req.user.userId);
    if (!student) {
      return res.status(404).json({ message: "Student account not found" });
    }
    if (student.role !== "student") {
      return res.status(403).json({ message: "Only registered students can submit complaints" });
    }

    if (idempotencyKey) {
      const handled = await resolveExistingIdempotentResponse(idempotencyKey, student._id, res);
      if (handled) return;
    }

    // 2. Validate student has a saved hostel assignment in their profile
    if (!student.hostelName || !student.hostelName.trim()) {
      return res.status(400).json({
        message: "Please complete your hostel information in your profile before submitting a complaint."
      });
    }

    // Prevent spoofing: students cannot submit complaints for a hostel they do not belong to
    if (req.body.hostelName && !isHostelMatch(req.body.hostelName, student.hostelName)) {
      return res.status(403).json({
        message: "You cannot submit complaints for a hostel you do not belong to."
      });
    }

    const {
      title,
      description,
      category,
      priority,
      hostelBlock,
      roomNumber,
      aiSummary
    } = req.body;

    let photoUrl = req.body.photoUrl;
    if (req.file) {
      const base64Image = req.file.buffer.toString("base64");
      photoUrl = `data:${req.file.mimetype};base64,${base64Image}`;
    }

    // Validate required core fields
    if (!title || !title.trim()) {
      return res.status(400).json({ message: "Complaint title is required" });
    }
    if (!description || !description.trim()) {
      return res.status(400).json({ message: "Complaint description is required" });
    }
    if (!category || !category.trim()) {
      return res.status(400).json({ message: "Complaint category is required" });
    }

    // 3. Resolve location: strictly use student's trusted profile hostelName
    const resolvedHostelName = student.hostelName.trim();
    const resolvedBlock =
      (hostelBlock && hostelBlock.trim()) ||
      (student.hostelBlock && student.hostelBlock.trim()) ||
      "";
    const resolvedRoom =
      (roomNumber && roomNumber.trim()) ||
      (student.roomNumber && student.roomNumber.trim()) ||
      "";

    // If student has a registered block, validate that provided block matches or is compatible with registered block
    if (student.hostelBlock && student.hostelBlock.trim() && hostelBlock && hostelBlock.trim()) {
      const studentBlock = student.hostelBlock.trim().toLowerCase();
      const reqBlock = hostelBlock.trim().toLowerCase();
      if (!reqBlock.includes(studentBlock) && !studentBlock.includes(reqBlock)) {
        return res.status(400).json({
          message: "Hostel block does not match your registered block."
        });
      }
    }

    if (!resolvedBlock) {
      return res.status(400).json({ message: "Hostel block is required" });
    }
    if (!resolvedRoom) {
      return res.status(400).json({ message: "Room number is required" });
    }

    const validCategories = ["plumbing", "electrical", "internet", "cleaning", "furniture", "other"];
    const normCategory = category.trim().toLowerCase();
    const finalCategory = validCategories.includes(normCategory) ? normCategory : "other";

    const validPriorities = ["low", "medium", "high", "emergency"];
    const normPriority = priority ? priority.trim().toLowerCase() : "medium";
    const finalPriority = validPriorities.includes(normPriority) ? normPriority : "medium";

    const createPayload = {
      student: student._id,
      title: title.trim(),
      description: description.trim(),
      category: finalCategory,
      priority: finalPriority,
      hostelName: resolvedHostelName,
      hostelBlock: resolvedBlock,
      roomNumber: resolvedRoom,
      photoUrl: photoUrl || "",
      aiSummary: (aiSummary && aiSummary.trim()) || "",
      aiStatus: (aiSummary && aiSummary.trim()) ? "completed" : "not_started",
      status: "submitted",
      timeline: [
        {
          status: "submitted",
          note: "Complaint submitted by student",
          updatedBy: student._id
        }
      ]
    };
    if (idempotencyKey) {
      createPayload.clientRequestId = idempotencyKey;
    }

    const complaint = await Complaint.create(createPayload);

    // Create notifications for student and wardens of this hostel
    try {
      if (mongoose.Types.ObjectId.isValid(student._id) && mongoose.Types.ObjectId.isValid(complaint._id)) {
        // 1. Student confirmation notification
        const existingStudentNotif = await Notification.findOne({
          recipient: student._id,
          type: "complaint_created",
          complaintId: complaint._id
        });
        if (!existingStudentNotif) {
          await Notification.create({
            recipient: student._id,
            title: "Complaint Registered",
            message: `Your complaint "${complaint.title}" has been registered successfully with ticket ID ${complaint.ticketId}.`,
            type: "complaint_created",
            complaintId: complaint._id
          });
        }

        // 2. Warden notifications: notify Chief Warden campus-wide, plus any hostel-assigned warden
        const hostelRegex = buildHostelRegex(resolvedHostelName);
        const wardens = await User.find({
          role: "warden",
          $or: [
            { isChiefWarden: true },
            { email: CHIEF_WARDEN_EMAIL },
            { hostelName: { $regex: hostelRegex } }
          ]
        });

        for (const w of wardens) {
          const isChief = isChiefWardenUser(w);

          // Check block authorization if non-chief warden has a specific block assigned
          if (!isChief) {
            if (w.hostelBlock && w.hostelBlock.trim() && w.hostelBlock.trim().toLowerCase() !== "all") {
              const blockRegex = buildBlockFilter(w.hostelBlock);
              if (blockRegex && !blockRegex.test(complaint.hostelBlock || "")) {
                continue; // Skip warden who does not cover this block
              }
            }
          }

          const existingWardenNotif = await Notification.findOne({
            recipient: w._id,
            type: "complaint_created",
            complaintId: complaint._id
          });
          if (!existingWardenNotif) {
            await Notification.create({
              recipient: w._id,
              title: `New Complaint: ${complaint.title}`,
              message: `New complaint ${complaint.ticketId || ""} lodged in ${complaint.hostelName}, Room ${complaint.roomNumber}, Block ${complaint.hostelBlock}.`,
              type: "complaint_created",
              complaintId: complaint._id
            });
          }
        }
      }
    } catch (nErr) {
      console.warn("Notification creation warning:", nErr.message);
    }

    res.status(201).json({
      message: "Complaint created successfully",
      complaint
    });
  } catch (error) {
    if (idempotencyKey && isDuplicateKeyError(error)) {
      try {
        const handled = await resolveExistingIdempotentResponse(idempotencyKey, req.user.userId, res);
        if (handled) return;
      } catch (lookupErr) {
        console.error("Idempotency duplicate recovery error:", lookupErr.message);
      }
    }
    console.error("Create complaint error:", error.message);
    res.status(500).json({
      message: "Server error"
    });
  }
};

router.post(
  "/",
  auth,
  auth.requireStudent,
  (req, res, next) => {
    upload.single("photo")(req, res, (err) => {
      if (err) {
        if (err.code === "LIMIT_FILE_SIZE") {
          return res.status(400).json({ message: "Image must be 5 MB or smaller." });
        }
        return res.status(400).json({ message: err.message });
      }
      next();
    });
  },
  createComplaintHandler
);

router.get("/", auth, auth.requireStudent, async (req, res) => {
  try {
    const complaints = await Complaint.find({ student: req.user.userId }).sort({ createdAt: -1 });
    res.json({ complaints });
  } catch (error) {
    console.error("Get complaints error:", error.message);
    res.status(500).json({ message: "Server error" });
  }
});

router.get("/:id", auth, async (req, res) => {
  try {
    const complaint = await Complaint.findById(req.params.id);
    if (!complaint) {
      return res.status(404).json({ message: "Complaint not found" });
    }

    // Ensure the student can only access their own complaint
    if (complaint.student.toString() !== req.user.userId) {
      return res.status(403).json({ message: "Not authorized to view this complaint" });
    }

    res.json({ complaint });
  } catch (error) {
    console.error("Get complaint by ID error:", error.message);
    if (error.kind === "ObjectId") {
      return res.status(404).json({ message: "Complaint not found" });
    }
    res.status(500).json({ message: "Server error" });
  }
});

/**
 * POST /api/complaints/:id/withdraw
 * PATCH /api/complaints/:id/withdraw
 * Allows an authenticated student to safely withdraw an unassigned complaint (status === "submitted").
 */
const withdrawComplaintHandler = async (req, res) => {
  try {
    const complaint = await Complaint.findById(req.params.id);
    if (!complaint) {
      return res.status(404).json({ message: "Complaint not found" });
    }

    // Ensure only the owning student can withdraw
    if (complaint.student.toString() !== req.user.userId) {
      return res.status(403).json({ message: "You are not authorized to withdraw this complaint" });
    }

    // Double-withdrawal check
    if (complaint.status === "withdrawn") {
      return res.status(400).json({ message: "Complaint is already withdrawn" });
    }

    // Transition rule: only submitted (unassigned, not yet in progress) can be withdrawn
    if (complaint.status !== "submitted") {
      return res.status(400).json({
        message: "Only unassigned complaints in submitted status can be withdrawn. Assigned or in-progress complaints cannot be withdrawn."
      });
    }

    const reason = (req.body && req.body.reason && req.body.reason.trim()) || "Complaint withdrawn by student";

    complaint.status = "withdrawn";
    complaint.timeline.push({
      status: "withdrawn",
      note: reason,
      updatedBy: req.user.userId
    });

    await complaint.save();

    // Create notifications for student and wardens
    try {
      if (mongoose.Types.ObjectId.isValid(req.user.userId) && mongoose.Types.ObjectId.isValid(complaint._id)) {
        await Notification.create({
          recipient: req.user.userId,
          title: "Complaint Withdrawn",
          message: `Your complaint "${complaint.title}" (${complaint.ticketId}) has been successfully withdrawn.`,
          type: "complaint_withdrawn",
          complaintId: complaint._id
        });

        const hostelRegex = buildHostelRegex(complaint.hostelName || "");
        const wardens = await User.find({
          role: "warden",
          $or: [
            { isChiefWarden: true },
            { email: CHIEF_WARDEN_EMAIL },
            { hostelName: { $regex: hostelRegex } }
          ]
        });

        for (const w of wardens) {
          const isChief = isChiefWardenUser(w);
          if (!isChief && w.hostelBlock && w.hostelBlock.trim() && w.hostelBlock.trim().toLowerCase() !== "all") {
            const blockRegex = buildBlockFilter(w.hostelBlock);
            if (blockRegex && !blockRegex.test(complaint.hostelBlock || "")) {
              continue;
            }
          }

          await Notification.create({
            recipient: w._id,
            title: `Complaint Withdrawn: ${complaint.title}`,
            message: `Complaint ${complaint.ticketId || ""} in ${complaint.hostelName || "hostel"}, Block ${complaint.hostelBlock}, Room ${complaint.roomNumber} has been withdrawn by student.`,
            type: "complaint_withdrawn",
            complaintId: complaint._id
          });
        }
      }
    } catch (nErr) {
      console.warn("Withdrawal notification warning:", nErr.message);
    }

    res.json({
      message: "Complaint withdrawn successfully",
      complaint
    });
  } catch (error) {
    console.error("Withdraw complaint error:", error.message);
    if (error.kind === "ObjectId") {
      return res.status(404).json({ message: "Complaint not found" });
    }
    res.status(500).json({ message: "Server error" });
  }
};

router.post("/:id/withdraw", auth, auth.requireStudent, withdrawComplaintHandler);
router.patch("/:id/withdraw", auth, auth.requireStudent, withdrawComplaintHandler);

router.extractIdempotencyKey = extractIdempotencyKey;
router.createComplaintHandler = createComplaintHandler;

module.exports = router;
