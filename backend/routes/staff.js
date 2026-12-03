const express = require("express");
const mongoose = require("mongoose");
const Complaint = require("../models/Complaint");
const User = require("../models/User");
const Notification = require("../models/Notification");
const auth = require("../middleware/auth");
const { buildHostelRegex, buildBlockFilter, isChiefWardenUser, CHIEF_WARDEN_EMAIL } = require("../utils/hostelUtils");
const {
  formatComplaintTimeline,
  populateDocumentTimeline
} = require("../utils/complaintTimeline");
const {
  applyTenantFilter,
  buildScopedWardenNotificationQuery,
  isSameTenant,
  resolveTenantId
} = require("../utils/tenantUtils");

const router = express.Router();

/**
 * 1. GET /api/staff/tasks
 * Tasks strictly assigned to the authenticated staff member within their tenant
 */
router.get("/tasks", auth, auth.requireStaff, async (req, res) => {
  try {
    const { status } = req.query;
    const actorTenantId = resolveTenantId(req.user && req.user.tenantId);

    const baseQuery = { assignedStaff: req.user.userId };
    if (status && status !== "all") {
      baseQuery.status = status.toLowerCase();
    }
    const query = applyTenantFilter(baseQuery, actorTenantId);

    const [tasks, totalAssigned, inProgressCount, completedCount, pendingCount, pendingReviewCount] = await Promise.all([
      Complaint.find(query)
        .sort({ updatedAt: -1 })
        .populate({
          path: "student",
          select: "name studentId phone roomNumber hostelBlock hostelName"
        }),
      Complaint.countDocuments(applyTenantFilter({ assignedStaff: req.user.userId }, actorTenantId)),
      Complaint.countDocuments(applyTenantFilter({ assignedStaff: req.user.userId, status: "in_progress" }, actorTenantId)),
      Complaint.countDocuments(applyTenantFilter({ assignedStaff: req.user.userId, status: "resolved" }, actorTenantId)),
      Complaint.countDocuments(applyTenantFilter({ assignedStaff: req.user.userId, status: "assigned" }, actorTenantId)),
      Complaint.countDocuments(applyTenantFilter({ assignedStaff: req.user.userId, status: "under_review" }, actorTenantId))
    ]);

    const formattedTasks = tasks.map((t) => ({
      id: t._id.toString(),
      ticketId: t.ticketId || "",
      title: t.title,
      description: t.description,
      category: t.category,
      priority: t.priority,
      status: t.status,
      hostelName: t.hostelName || (t.student && t.student.hostelName) || "",
      hostelBlock: t.hostelBlock,
      roomNumber: t.roomNumber,
      photoUrl: t.photoUrl || "",
      aiSummary: t.aiSummary || "",
      assignmentInstructions: t.assignmentInstructions || "",
      workNotes: t.workNotes || "",
      createdAt: t.createdAt,
      student: t.student
        ? {
            id: t.student._id ? t.student._id.toString() : "",
            name: t.student.name || "Student",
            studentId: t.student.studentId || "",
            phone: t.student.phone || "",
            roomNumber: t.roomNumber,
            hostelBlock: t.hostelBlock,
            hostelName: t.hostelName || (t.student && t.student.hostelName) || ""
          }
        : null
    }));

    res.json({
      success: true,
      stats: {
        totalAssigned,
        inProgressCount,
        completedCount,
        pendingCount,
        pendingReviewCount
      },
      tasks: formattedTasks
    });
  } catch (error) {
    console.error("Staff tasks error:", error.message);
    res.status(500).json({ message: "Server error" });
  }
});

/**
 * 2. GET /api/staff/tasks/:id
 * Task details for staff member
 */
router.get("/tasks/:id", auth, auth.requireStaff, async (req, res) => {
  try {
    const actorTenantId = resolveTenantId(req.user && req.user.tenantId);
    const task = await Complaint.findById(req.params.id)
      .populate({
        path: "student",
        select: "name studentId phone email roomNumber hostelBlock"
      })
      .populate({
        path: "timeline.updatedBy",
        select: "name role"
      });

    if (!task) {
      return res.status(404).json({ message: "Task not found" });
    }

    if (!isSameTenant(task.tenantId, actorTenantId)) {
      return res.status(403).json({ message: "Access denied. Task belongs to another tenant." });
    }

    if (!task.assignedStaff || task.assignedStaff.toString() !== req.user.userId) {
      return res.status(403).json({ message: "Access denied. Task is not assigned to you." });
    }

    res.json({
      success: true,
      task: {
        id: task._id.toString(),
        ticketId: task.ticketId,
        title: task.title,
        description: task.description,
        category: task.category,
        priority: task.priority,
        status: task.status,
        hostelName: task.hostelName || (task.student && task.student.hostelName) || "",
        hostelBlock: task.hostelBlock,
        roomNumber: task.roomNumber,
        photoUrl: task.photoUrl || "",
        completionPhotoUrl: task.completionPhotoUrl || "",
        assignmentInstructions: task.assignmentInstructions || "",
        workNotes: task.workNotes || "",
        aiSummary: task.aiSummary || "",
        createdAt: task.createdAt,
        student: task.student
          ? {
              id: task.student._id ? task.student._id.toString() : "",
              name: task.student.name,
              studentId: task.student.studentId || "",
              phone: task.student.phone || "",
              email: task.student.email || "",
              roomNumber: task.roomNumber,
              hostelBlock: task.hostelBlock,
              hostelName: task.hostelName || task.student.hostelName || ""
            }
          : null,
        timeline: formatComplaintTimeline(task.timeline)
      }
    });
  } catch (error) {
    if (error.name === "CastError" || error.kind === "ObjectId") {
      return res.status(404).json({ message: "Task not found" });
    }
    console.error("Staff task details error:", error.message);
    res.status(500).json({ message: "Server error" });
  }
});

/**
 * 3. PATCH /api/staff/tasks/:id/status
 * Staff updates work progress (e.g. starts work or adds work note)
 */
router.patch("/tasks/:id/status", auth, auth.requireStaff, async (req, res) => {
  try {
    const actorTenantId = resolveTenantId(req.user && req.user.tenantId);
    const { status, workNotes } = req.body;

    const task = await Complaint.findById(req.params.id);
    if (!task) return res.status(404).json({ message: "Task not found" });

    if (!isSameTenant(task.tenantId, actorTenantId)) {
      return res.status(403).json({ message: "Access denied. Task belongs to another tenant." });
    }

    if (!task.assignedStaff || task.assignedStaff.toString() !== req.user.userId) {
      return res.status(403).json({ message: "Access denied. Task is not assigned to you." });
    }

    const taskTenantId = resolveTenantId(task.tenantId);

    if (status && ["in_progress"].includes(status.toLowerCase())) {
      task.status = status.toLowerCase();
    }

    if (workNotes) {
      task.workNotes = workNotes.trim();
    }

    task.timeline.push({
      status: task.status,
      note: workNotes ? workNotes.trim() : `Staff updated task status to ${task.status}`,
      updatedBy: req.user.userId
    });

    await task.save();
    await populateDocumentTimeline(task);

    // Create notification for student in the same tenant when work starts
    try {
      if (task.student && mongoose.Types.ObjectId.isValid(task.student) && mongoose.Types.ObjectId.isValid(task._id)) {
        const existingNotif = await Notification.findOne(
          applyTenantFilter({
            recipient: task.student,
            type: "work_started",
            complaintId: task._id
          }, taskTenantId)
        );
        if (!existingNotif) {
          await Notification.create({
            tenantId: taskTenantId,
            recipient: task.student,
            title: "Work Started",
            message: `Maintenance staff has started work on ticket ${task.ticketId || ""}.`,
            type: "work_started",
            complaintId: task._id
          });
        }
      }
    } catch (notifErr) {
      console.warn("Notification error:", notifErr.message);
    }

    res.json({
      success: true,
      message: "Task progress updated",
      status: task.status,
      workNotes: task.workNotes,
      timeline: formatComplaintTimeline(task.timeline)
    });
  } catch (error) {
    if (error.name === "CastError" || error.kind === "ObjectId") {
      return res.status(404).json({ message: "Task not found" });
    }
    console.error("Staff update task error:", error.message);
    res.status(500).json({ message: "Server error" });
  }
});

/**
 * 4. POST /api/staff/tasks/:id/complete
 * Staff submits completion request to Warden with optional photo and note
 */
router.post("/tasks/:id/complete", auth, auth.requireStaff, async (req, res) => {
  try {
    const actorTenantId = resolveTenantId(req.user && req.user.tenantId);
    const { completionNotes, completionPhotoUrl } = req.body;

    const task = await Complaint.findById(req.params.id);
    if (!task) return res.status(404).json({ message: "Task not found" });

    if (!isSameTenant(task.tenantId, actorTenantId)) {
      return res.status(403).json({ message: "Access denied. Task belongs to another tenant." });
    }

    if (!task.assignedStaff || task.assignedStaff.toString() !== req.user.userId) {
      return res.status(403).json({ message: "Access denied. Task is not assigned to you." });
    }

    const taskTenantId = resolveTenantId(task.tenantId);

    if (completionPhotoUrl) {
      task.completionPhotoUrl = completionPhotoUrl;
    }

    if (completionNotes) {
      task.workNotes = completionNotes.trim();
    }

    task.status = "under_review";
    task.timeline.push({
      status: "under_review",
      note: completionNotes ? `Work completed by staff: ${completionNotes.trim()}` : "Work completed by staff. Awaiting warden review.",
      updatedBy: req.user.userId
    });

    await task.save();
    await populateDocumentTimeline(task);

    // Create notification ONLY for active Wardens in the SAME tenant covering this hostel/block
    try {
      if (mongoose.Types.ObjectId.isValid(task.student) && mongoose.Types.ObjectId.isValid(task._id)) {
        const student = await User.findById(task.student);
        const validStudentSameTenant = !student || isSameTenant(student.tenantId, taskTenantId);
        const hostelName = task.hostelName || (validStudentSameTenant && student ? student.hostelName : "");
        if (hostelName && validStudentSameTenant) {
          const hostelRegex = buildHostelRegex(hostelName);
          const wardens = await User.find(
            buildScopedWardenNotificationQuery(hostelRegex, taskTenantId, CHIEF_WARDEN_EMAIL)
          );
          for (const w of wardens) {
            if (!isSameTenant(w.tenantId, taskTenantId) || w.isActive === false) {
              continue;
            }
            const isChief = isChiefWardenUser(w);
            if (!isChief) {
              if (!w.hostelName || !w.hostelName.trim()) continue;
              if (w.hostelBlock && w.hostelBlock.trim() && w.hostelBlock.trim().toLowerCase() !== "all") {
                const blockRegex = buildBlockFilter(w.hostelBlock);
                if (blockRegex && !blockRegex.test(task.hostelBlock || "")) {
                  continue;
                }
              }
            }

            const existingWardenNotif = await Notification.findOne(
              applyTenantFilter({
                recipient: w._id,
                type: "completion_requested",
                complaintId: task._id
              }, taskTenantId)
            );
            if (!existingWardenNotif) {
              await Notification.create({
                tenantId: taskTenantId,
                recipient: w._id,
                title: `Completion Review: ${task.title}`,
                message: `Staff member completed work on ${task.ticketId} in ${task.hostelName || hostelName}, Room ${task.roomNumber}. Review and resolve.`,
                type: "completion_requested",
                complaintId: task._id
              });
            }
          }
        }
      }
    } catch (notifErr) {
      console.warn("Notification error:", notifErr.message);
    }

    // Create notification for Student within the same tenant
    try {
      if (task.student && mongoose.Types.ObjectId.isValid(task.student) && mongoose.Types.ObjectId.isValid(task._id)) {
        const existingStudentNotif = await Notification.findOne(
          applyTenantFilter({
            recipient: task.student,
            type: "work_submitted",
            complaintId: task._id
          }, taskTenantId)
        );
        if (!existingStudentNotif) {
          await Notification.create({
            tenantId: taskTenantId,
            recipient: task.student,
            title: "Work Submitted for Review",
            message: `Work on ticket ${task.ticketId || ""} has been completed by staff and submitted for warden review.`,
            type: "work_submitted",
            complaintId: task._id
          });
        }
      }
    } catch (notifErr) {
      console.warn("Notification error:", notifErr.message);
    }

    res.json({
      success: true,
      message: "Work submitted for completion review",
      status: task.status,
      timeline: formatComplaintTimeline(task.timeline)
    });
  } catch (error) {
    if (error.name === "CastError" || error.kind === "ObjectId") {
      return res.status(404).json({ message: "Task not found" });
    }
    console.error("Staff complete task error:", error.message);
    res.status(500).json({ message: "Server error" });
  }
});

module.exports = router;
