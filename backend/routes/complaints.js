const express = require("express");
const mongoose = require("mongoose");
const Complaint = require("../models/Complaint");
const User = require("../models/User");
const Notification = require("../models/Notification");
const auth = require("../middleware/auth");
const { buildHostelRegex, isHostelMatch, buildBlockFilter, isChiefWardenUser, CHIEF_WARDEN_EMAIL } = require("../utils/hostelUtils");
const {
  execQueryWithTimelinePopulate,
  populateDocumentTimeline,
  serializeStudentComplaint
} = require("../utils/complaintTimeline");
const {
  applyTenantFilter,
  buildScopedWardenNotificationQuery,
  isSameTenant,
  resolveTenantId
} = require("../utils/tenantUtils");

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

async function resolveExistingIdempotentResponse(key, studentId, actorTenantId, res) {
  const existing = await execQueryWithTimelinePopulate(
    Complaint.findOne({ clientRequestId: key })
  );
  if (!existing) {
    return false;
  }
  if (existing.student.toString() !== studentId.toString() || !isSameTenant(existing.tenantId, actorTenantId)) {
    res.status(409).json({
      message: "Idempotency key conflicts with an existing request."
    });
    return true;
  }
  res.status(200).json({
    message: "Complaint already registered",
    idempotentReplay: true,
    complaint: serializeStudentComplaint(existing)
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
    if (student.isActive === false) {
      return res.status(403).json({ message: "Account has been deactivated" });
    }
    if (student.role !== "student") {
      return res.status(403).json({ message: "Only registered students can submit complaints" });
    }

    const actorTenantId = resolveTenantId(student.tenantId);
    if (!actorTenantId) {
      return res.status(403).json({ message: "Account tenant configuration is invalid" });
    }

    // Reject client attempts to set or override tenant membership
    if (req.body.tenantId !== undefined) {
      return res.status(403).json({ message: "Tenant cannot be set or overridden by client request" });
    }

    if (idempotencyKey) {
      const handled = await resolveExistingIdempotentResponse(idempotencyKey, student._id, actorTenantId, res);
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
      tenantId: actorTenantId,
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

    // Create notifications ONLY for recipients in the SAME tenant
    try {
      if (mongoose.Types.ObjectId.isValid(student._id) && mongoose.Types.ObjectId.isValid(complaint._id)) {
        // 1. Student confirmation notification
        const existingStudentNotif = await Notification.findOne(
          applyTenantFilter({
            recipient: student._id,
            type: "complaint_created",
            complaintId: complaint._id
          }, actorTenantId)
        );
        if (!existingStudentNotif) {
          await Notification.create({
            tenantId: actorTenantId,
            recipient: student._id,
            title: "Complaint Registered",
            message: `Your complaint "${complaint.title}" has been registered successfully with ticket ID ${complaint.ticketId}.`,
            type: "complaint_created",
            complaintId: complaint._id
          });
        }

        // 2. Warden notifications: tenant-scoped query so demo complaints never notify production Chief Warden
        const hostelRegex = buildHostelRegex(resolvedHostelName);
        const wardens = await User.find(
          buildScopedWardenNotificationQuery(hostelRegex, actorTenantId, CHIEF_WARDEN_EMAIL)
        );

        for (const w of wardens) {
          if (!isSameTenant(w.tenantId, actorTenantId) || w.isActive === false) {
            continue;
          }
          const isChief = isChiefWardenUser(w);

          // Check block authorization if non-chief warden has a specific block assigned
          if (!isChief) {
            if (!w.hostelName || !w.hostelName.trim()) {
              continue;
            }
            if (w.hostelBlock && w.hostelBlock.trim() && w.hostelBlock.trim().toLowerCase() !== "all") {
              const blockRegex = buildBlockFilter(w.hostelBlock);
              if (blockRegex && !blockRegex.test(complaint.hostelBlock || "")) {
                continue; // Skip warden who does not cover this block
              }
            }
          }

          const existingWardenNotif = await Notification.findOne(
            applyTenantFilter({
              recipient: w._id,
              type: "complaint_created",
              complaintId: complaint._id
            }, actorTenantId)
          );
          if (!existingWardenNotif) {
            await Notification.create({
              tenantId: actorTenantId,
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

    await populateDocumentTimeline(complaint);

    res.status(201).json({
      message: "Complaint created successfully",
      complaint: serializeStudentComplaint(complaint)
    });
  } catch (error) {
    if (idempotencyKey && isDuplicateKeyError(error)) {
      try {
        const actorTenantId = resolveTenantId(req.user && req.user.tenantId);
        const handled = await resolveExistingIdempotentResponse(idempotencyKey, req.user.userId, actorTenantId, res);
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

const getComplaintsHandler = async (req, res) => {
  try {
    const actorTenantId = resolveTenantId(req.user && req.user.tenantId);
    const complaints = await execQueryWithTimelinePopulate(
      Complaint.find(applyTenantFilter({ student: req.user.userId }, actorTenantId)).sort({ createdAt: -1 })
    );
    res.json({
      complaints: (complaints || []).map(serializeStudentComplaint)
    });
  } catch (error) {
    console.error("Get complaints error:", error.message);
    res.status(500).json({ message: "Server error" });
  }
};

router.get("/", auth, auth.requireStudent, getComplaintsHandler);

const getComplaintByIdHandler = async (req, res) => {
  try {
    const actorTenantId = resolveTenantId(req.user && req.user.tenantId);
    const complaint = await execQueryWithTimelinePopulate(
      Complaint.findById(req.params.id)
    );
    if (!complaint) {
      return res.status(404).json({ message: "Complaint not found" });
    }

    // Ensure the student belongs to the same tenant and owns the complaint
    if (!isSameTenant(complaint.tenantId, actorTenantId) || complaint.student.toString() !== req.user.userId) {
      return res.status(403).json({ message: "Not authorized to view this complaint" });
    }

    res.json({ complaint: serializeStudentComplaint(complaint) });
  } catch (error) {
    console.error("Get complaint by ID error:", error.message);
    if (error.kind === "ObjectId") {
      return res.status(404).json({ message: "Complaint not found" });
    }
    res.status(500).json({ message: "Server error" });
  }
};

router.get("/:id", auth, getComplaintByIdHandler);

/**
 * POST /api/complaints/:id/withdraw
 * PATCH /api/complaints/:id/withdraw
 * Allows an authenticated student to safely withdraw an unassigned complaint (status === "submitted").
 */
const withdrawComplaintHandler = async (req, res) => {
  try {
    const actorTenantId = resolveTenantId(req.user && req.user.tenantId);
    const complaint = await Complaint.findById(req.params.id);
    if (!complaint) {
      return res.status(404).json({ message: "Complaint not found" });
    }

    // Ensure same tenant and only the owning student can withdraw
    if (!isSameTenant(complaint.tenantId, actorTenantId) || complaint.student.toString() !== req.user.userId) {
      return res.status(403).json({ message: "You are not authorized to withdraw this complaint" });
    }

    const complaintTenantId = resolveTenantId(complaint.tenantId);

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
    await populateDocumentTimeline(complaint);

    // Create notifications strictly within the complaint's tenant
    try {
      if (mongoose.Types.ObjectId.isValid(req.user.userId) && mongoose.Types.ObjectId.isValid(complaint._id)) {
        await Notification.create({
          tenantId: complaintTenantId,
          recipient: req.user.userId,
          title: "Complaint Withdrawn",
          message: `Your complaint "${complaint.title}" (${complaint.ticketId}) has been successfully withdrawn.`,
          type: "complaint_withdrawn",
          complaintId: complaint._id
        });

        const hostelRegex = buildHostelRegex(complaint.hostelName || "");
        const wardens = await User.find(
          buildScopedWardenNotificationQuery(hostelRegex, complaintTenantId, CHIEF_WARDEN_EMAIL)
        );

        for (const w of wardens) {
          if (!isSameTenant(w.tenantId, complaintTenantId) || w.isActive === false) {
            continue;
          }
          const isChief = isChiefWardenUser(w);
          if (!isChief) {
            if (!w.hostelName || !w.hostelName.trim()) continue;
            if (w.hostelBlock && w.hostelBlock.trim() && w.hostelBlock.trim().toLowerCase() !== "all") {
              const blockRegex = buildBlockFilter(w.hostelBlock);
              if (blockRegex && !blockRegex.test(complaint.hostelBlock || "")) {
                continue;
              }
            }
          }

          await Notification.create({
            tenantId: complaintTenantId,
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
      complaint: serializeStudentComplaint(complaint)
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
router.getComplaintsHandler = getComplaintsHandler;
router.getComplaintByIdHandler = getComplaintByIdHandler;
router.withdrawComplaintHandler = withdrawComplaintHandler;

module.exports = router;
