const express = require("express");
const mongoose = require("mongoose");
const bcrypt = require("bcryptjs");
const User = require("../models/User");
const Complaint = require("../models/Complaint");
const Notification = require("../models/Notification");
const auth = require("../middleware/auth");
const {
  escapeRegex,
  normalizeHostelName,
  buildHostelRegex,
  isHostelMatch,
  buildBlockFilter,
  checkBlockAuthorized,
  isValidHostelForGender,
  getCanonicalHostelName,
  ALL_CAMPUS_HOSTELS,
  CHIEF_WARDEN_EMAIL,
  isChiefWardenUser,
  isComplaintAuthorized,
  isStaffAuthorizedForWarden
} = require("../utils/hostelUtils");
const {
  generateUniqueWardenId,
  generateUniqueStaffId,
  generateSecureTemporaryPassword
} = require("../utils/idGenerator");
const {
  formatComplaintTimeline,
  populateDocumentTimeline
} = require("../utils/complaintTimeline");
const {
  TENANT_IDS,
  applyTenantFilter,
  buildTenantFilter,
  isSameTenant,
  resolveTenantId
} = require("../utils/tenantUtils");

const router = express.Router();

function sendWardenRouteError(res, logLabel, error, notFoundMessage = "Resource not found") {
  if (error && (error.name === "CastError" || error.kind === "ObjectId")) {
    return res.status(404).json({ message: notFoundMessage });
  }
  console.error(`${logLabel}:`, error.message);
  return res.status(error.status || 500).json({ message: error.message || "Server error" });
}

/**
 * Helper to resolve the authenticated Warden's authorized tenant and hostel/block scope
 */
async function getWardenScope(wardenId) {
  const warden = await User.findById(wardenId).select("-password");
  if (!warden) {
    const error = new Error("Warden account not found");
    error.status = 404;
    throw error;
  }

  if (warden.isActive === false) {
    const error = new Error("Warden account has been deactivated");
    error.status = 403;
    throw error;
  }

  const tenantId = resolveTenantId(warden.tenantId);
  if (!tenantId) {
    const error = new Error("Warden account has invalid tenant configuration.");
    error.status = 403;
    throw error;
  }
  const tenantFilter = buildTenantFilter(tenantId);
  const isChief = isChiefWardenUser(warden);

  if (isChief) {
    // Explicit server-side scope: Chief Warden manages campus hostels strictly within their own tenant
    const studentIds = await User.find(applyTenantFilter({ role: "student" }, tenantId)).distinct("_id");
    const complaintQuery = { ...tenantFilter };
    return {
      warden,
      tenantId,
      isChiefWarden: true,
      cleanHostelName: tenantId === TENANT_IDS.PLAY_DEMO ? (warden.hostelName || "Play-Demo") : "All Hostels (Campus-Wide)",
      studentIds,
      complaintQuery,
      hostelRegex: null
    };
  }

  if (!warden.hostelName || !warden.hostelName.trim()) {
    const error = new Error(
      "Warden account does not have an authorized hostel assignment. Scoped access cannot be determined."
    );
    error.status = 400;
    throw error;
  }

  const cleanHostelName = warden.hostelName.trim();
  const hostelRegex = buildHostelRegex(cleanHostelName);

  const studentIds = await User.find(
    applyTenantFilter(
      {
        role: "student",
        hostelName: { $regex: hostelRegex }
      },
      tenantId
    )
  ).distinct("_id");

  const complaintQuery = applyTenantFilter(
    {
      student: { $in: studentIds },
      hostelName: { $regex: hostelRegex }
    },
    tenantId
  );

  if (warden.hostelBlock && warden.hostelBlock.trim() && warden.hostelBlock.trim().toLowerCase() !== "all") {
    const blockRegex = buildBlockFilter(warden.hostelBlock);
    if (blockRegex) {
      complaintQuery.hostelBlock = { $regex: blockRegex };
    }
  }

  return { warden, tenantId, isChiefWarden: false, cleanHostelName, studentIds, complaintQuery, hostelRegex };
}

/**
 * 1. GET /api/warden/dashboard
 * Aggregated metrics and recent complaints scoped to Warden's hostel
 */
router.get("/dashboard", auth, auth.requireWarden, async (req, res) => {
  try {
    const { warden, isChiefWarden, complaintQuery } = await getWardenScope(req.user.userId);

    const [
      totalCount,
      submittedCount,
      underReviewCount,
      assignedCount,
      inProgressCount,
      resolvedCount,
      priorityIssuesCount,
      recentComplaintsList
    ] = await Promise.all([
      Complaint.countDocuments(complaintQuery),
      Complaint.countDocuments({ ...complaintQuery, status: "submitted" }),
      Complaint.countDocuments({ ...complaintQuery, status: "under_review" }),
      Complaint.countDocuments({ ...complaintQuery, status: "assigned" }),
      Complaint.countDocuments({ ...complaintQuery, status: "in_progress" }),
      Complaint.countDocuments({ ...complaintQuery, status: "resolved" }),
      Complaint.countDocuments({
        ...complaintQuery,
        priority: { $in: ["high", "emergency"] },
        status: { $nin: ["resolved", "withdrawn"] }
      }),
      Complaint.find(complaintQuery)
        .sort({ createdAt: -1 })
        .limit(10)
        .populate({
          path: "student",
          select: "name studentId email phone hostelName hostelBlock roomNumber"
        })
        .populate({
          path: "assignedStaff",
          select: "name email phone staffId department"
        })
    ]);

    const pendingCount = submittedCount + underReviewCount;
    const activeInProgressCount = assignedCount + inProgressCount;

    const formattedRecentComplaints = recentComplaintsList.map((c) => ({
      id: c._id.toString(),
      ticketId: c.ticketId || "",
      title: c.title,
      description: c.description,
      category: c.category,
      priority: c.priority,
      status: c.status,
      hostelName: c.hostelName || (c.student && c.student.hostelName) || "",
      hostelBlock: c.hostelBlock,
      roomNumber: c.roomNumber,
      photoUrl: c.photoUrl || "",
      aiSummary: c.aiSummary || "",
      createdAt: c.createdAt,
      student: c.student
        ? {
            id: c.student._id ? c.student._id.toString() : "",
            name: c.student.name || "Student",
            studentId: c.student.studentId || "",
            roomNumber: c.roomNumber,
            hostelBlock: c.hostelBlock,
            hostelName: c.hostelName || c.student.hostelName || ""
          }
        : null,
      assignedStaff: c.assignedStaff
        ? {
            id: c.assignedStaff._id ? c.assignedStaff._id.toString() : "",
            name: c.assignedStaff.name || "Staff",
            department: c.assignedStaff.department || ""
          }
        : null
    }));

    res.json({
      success: true,
      warden: {
        name: warden.name,
        email: warden.email,
        hostelName: isChiefWarden ? "All Hostels (Campus-Wide)" : warden.hostelName,
        hostelBlock: isChiefWarden ? "All Blocks" : (warden.hostelBlock || ""),
        isChiefWarden: !!isChiefWarden
      },
      stats: {
        total: totalCount,
        pending: pendingCount,
        inProgress: activeInProgressCount,
        resolved: resolvedCount,
        priorityIssues: priorityIssuesCount
      },
      recentComplaints: formattedRecentComplaints
    });
  } catch (error) {
    console.error("Warden dashboard error:", error.message);
    res.status(error.status || 500).json({ message: error.message || "Server error" });
  }
});

/**
 * 2. GET /api/warden/complaints
 * Search and filter complaints scoped to Warden's hostel
 */
router.get("/complaints", auth, auth.requireWarden, async (req, res) => {
  try {
    const { complaintQuery, isChiefWarden, cleanHostelName, tenantId } = await getWardenScope(req.user.userId);
    const { search, status, category, priority, hostelName } = req.query;

    const query = { ...complaintQuery };

    // Explicit hostel filter: only Chief Warden can pivot across hostels inside their tenant
    if (hostelName && hostelName !== "all") {
      if (!isChiefWarden && !isHostelMatch(hostelName, cleanHostelName)) {
        return res.status(403).json({ message: "Access denied. Cannot filter complaints outside your authorized hostel." });
      }
      query.hostelName = { $regex: buildHostelRegex(hostelName) };
    }

    // Status filter
    if (status && status !== "all") {
      if (status === "pending") {
        query.status = { $in: ["submitted", "under_review"] };
      } else if (status === "in_progress") {
        query.status = { $in: ["assigned", "in_progress"] };
      } else {
        query.status = status.toLowerCase();
      }
    }

    // Category filter
    if (category && category !== "all") {
      query.category = category.toLowerCase();
    }

    // Priority filter
    if (priority && priority !== "all") {
      query.priority = priority.toLowerCase();
    }

    // Search filter across title, ticketId, roomNumber, hostelBlock, hostelName
    if (search && search.trim()) {
      const cleanSearch = search.trim();
      const searchRegex = new RegExp(escapeRegex(cleanSearch), "i");

      // Also find students matching name strictly inside the same tenant
      const studentFilter = { role: "student", name: searchRegex };
      if (!isChiefWarden) {
        studentFilter.hostelName = { $regex: buildHostelRegex(cleanHostelName) };
      }
      const matchingStudentIds = await User.find(applyTenantFilter(studentFilter, tenantId)).distinct("_id");

      query.$and = [
        ...(Array.isArray(query.$and) ? query.$and : []),
        {
          $or: [
            { title: searchRegex },
            { ticketId: searchRegex },
            { roomNumber: searchRegex },
            { hostelBlock: searchRegex },
            { hostelName: searchRegex },
            { category: searchRegex },
            { student: { $in: matchingStudentIds } }
          ]
        }
      ];
    }

    const complaintsList = await Complaint.find(query)
      .sort({ createdAt: -1 })
      .populate({
        path: "student",
        select: "name studentId email phone hostelBlock roomNumber"
      })
      .populate({
        path: "assignedStaff",
        select: "name email phone staffId department"
      });

    const formattedComplaints = complaintsList.map((c) => ({
      id: c._id.toString(),
      ticketId: c.ticketId || "",
      title: c.title,
      description: c.description,
      category: c.category,
      priority: c.priority,
      status: c.status,
      hostelBlock: c.hostelBlock,
      roomNumber: c.roomNumber,
      photoUrl: c.photoUrl || "",
      aiSummary: c.aiSummary || "",
      createdAt: c.createdAt,
      student: c.student
        ? {
            id: c.student._id ? c.student._id.toString() : "",
            name: c.student.name || "Student",
            studentId: c.student.studentId || "",
            roomNumber: c.roomNumber,
            hostelBlock: c.hostelBlock
          }
        : null,
      assignedStaff: c.assignedStaff
        ? {
            id: c.assignedStaff._id ? c.assignedStaff._id.toString() : "",
            name: c.assignedStaff.name || "Staff",
            department: c.assignedStaff.department || ""
          }
        : null
    }));

    res.json({
      success: true,
      count: formattedComplaints.length,
      complaints: formattedComplaints
    });
  } catch (error) {
    console.error("Warden complaints list error:", error.message);
    res.status(error.status || 500).json({ message: error.message || "Server error" });
  }
});

/**
 * 3. GET /api/warden/complaints/:id
 * Detailed complaint view with student, staff, and timeline
 */
router.get("/complaints/:id", auth, auth.requireWarden, async (req, res) => {
  try {
    const { warden, studentIds } = await getWardenScope(req.user.userId);

    const complaint = await Complaint.findById(req.params.id)
      .populate({
        path: "student",
        select: "name studentId email phone hostelName hostelBlock roomNumber"
      })
      .populate({
        path: "assignedStaff",
        select: "name email phone staffId department"
      })
      .populate({
        path: "timeline.updatedBy",
        select: "name role"
      });

    if (!complaint) {
      return res.status(404).json({ message: "Complaint not found" });
    }

    if (!isComplaintAuthorized(complaint, warden, studentIds)) {
      return res.status(403).json({ message: "Access denied. Complaint is outside authorized hostel scope." });
    }

    res.json({
      success: true,
      complaint: {
        id: complaint._id.toString(),
        ticketId: complaint.ticketId || "",
        title: complaint.title,
        description: complaint.description,
        category: complaint.category,
        priority: complaint.priority,
        status: complaint.status,
        hostelName: complaint.hostelName || (complaint.student ? complaint.student.hostelName : "") || "",
        hostelBlock: complaint.hostelBlock,
        roomNumber: complaint.roomNumber,
        photoUrl: complaint.photoUrl || "",
        completionPhotoUrl: complaint.completionPhotoUrl || "",
        aiSummary: complaint.aiSummary || "",
        assignmentInstructions: complaint.assignmentInstructions || "",
        workNotes: complaint.workNotes || "",
        resolutionNote: complaint.resolutionNote || "",
        createdAt: complaint.createdAt,
        student: complaint.student
          ? {
              id: complaint.student._id.toString(),
              name: complaint.student.name,
              studentId: complaint.student.studentId || "",
              email: complaint.student.email,
              phone: complaint.student.phone || "",
              hostelName: complaint.student.hostelName || complaint.hostelName || "",
              hostelBlock: complaint.hostelBlock || complaint.student.hostelBlock || "",
              roomNumber: complaint.roomNumber || complaint.student.roomNumber || ""
            }
          : null,
        assignedStaff: complaint.assignedStaff
          ? {
              id: complaint.assignedStaff._id.toString(),
              name: complaint.assignedStaff.name,
              staffId: complaint.assignedStaff.staffId || "",
              department: complaint.assignedStaff.department || "",
              phone: complaint.assignedStaff.phone || ""
            }
          : null,
        timeline: formatComplaintTimeline(complaint.timeline)
      }
    });
  } catch (error) {
    sendWardenRouteError(res, "Warden complaint details error", error, "Complaint not found");
  }
});

/**
 * 4. PATCH /api/warden/complaints/:id/status
 * Update complaint status, resolution note, and timeline
 */
router.patch("/complaints/:id/status", auth, auth.requireWarden, async (req, res) => {
  try {
    const { warden, tenantId } = await getWardenScope(req.user.userId);
    const { status, note, resolutionNote } = req.body;

    const allowedStatuses = ["submitted", "under_review", "assigned", "in_progress", "resolved"];
    if (!status || !allowedStatuses.includes(status.toLowerCase())) {
      return res.status(400).json({
        message: `Invalid status. Must be one of: ${allowedStatuses.join(", ")}`
      });
    }

    const complaint = await Complaint.findById(req.params.id);
    if (!complaint) {
      return res.status(404).json({ message: "Complaint not found" });
    }

    if (!isComplaintAuthorized(complaint, warden)) {
      return res.status(403).json({ message: "Access denied. Complaint is outside authorized hostel scope." });
    }

    const complaintTenantId = resolveTenantId(complaint.tenantId || tenantId);
    const normalizedStatus = status.toLowerCase();
    complaint.status = normalizedStatus;

    if (normalizedStatus === "resolved") {
      complaint.resolutionNote = resolutionNote ? resolutionNote.trim() : (note ? note.trim() : "Resolved by Warden");
    }

    // Add entry to timeline
    complaint.timeline.push({
      status: normalizedStatus,
      note: note ? note.trim() : `Status changed to ${normalizedStatus} by Warden`,
      updatedBy: req.user.userId
    });

    await complaint.save();
    await populateDocumentTimeline(complaint);

    // Create notification for the student and assigned staff strictly inside the same tenant
    try {
      const studentNotifType = normalizedStatus === "resolved" ? "complaint_resolved" : (normalizedStatus === "in_progress" ? "complaint_reopened" : "status_updated");
      const studentTitle = normalizedStatus === "resolved" ? "Complaint Resolved" : (normalizedStatus === "in_progress" ? "Complaint In Progress" : "Complaint Status Updated");
      const studentMsg = normalizedStatus === "resolved"
        ? `Your complaint "${complaint.title}" has been resolved. Note: ${complaint.resolutionNote || "Work verified by Warden."}`
        : `Your complaint "${complaint.title}" is now marked as ${normalizedStatus.replace("_", " ")}.`;

      const existingStudentNotif = await Notification.findOne(
        applyTenantFilter({
          recipient: complaint.student,
          type: studentNotifType,
          complaintId: complaint._id,
          createdAt: { $gte: new Date(Date.now() - 30000) }
        }, complaintTenantId)
      );
      if (!existingStudentNotif) {
        await Notification.create({
          tenantId: complaintTenantId,
          recipient: complaint.student,
          title: studentTitle,
          message: studentMsg,
          type: studentNotifType,
          complaintId: complaint._id
        });
      }

      if (complaint.assignedStaff) {
        const staffNotifType = normalizedStatus === "resolved" ? "complaint_resolved" : (normalizedStatus === "in_progress" ? "complaint_reopened" : "status_updated");
        const staffTitle = normalizedStatus === "resolved" ? "Work Approved & Resolved" : (normalizedStatus === "in_progress" ? "Work Returned by Warden" : "Task Status Updated");
        const staffMsg = normalizedStatus === "resolved"
          ? `Work on ticket ${complaint.ticketId || "task"} has been verified and resolved by Warden.`
          : `Warden updated ticket ${complaint.ticketId || "task"} status to ${normalizedStatus.replace("_", " ")}: ${note || "Please check details."}`;

        const existingStaffNotif = await Notification.findOne(
          applyTenantFilter({
            recipient: complaint.assignedStaff,
            type: staffNotifType,
            complaintId: complaint._id,
            createdAt: { $gte: new Date(Date.now() - 30000) }
          }, complaintTenantId)
        );
        if (!existingStaffNotif) {
          await Notification.create({
            tenantId: complaintTenantId,
            recipient: complaint.assignedStaff,
            title: staffTitle,
            message: staffMsg,
            type: staffNotifType,
            complaintId: complaint._id
          });
        }
      }
    } catch (notifErr) {
      console.warn("Notification creation warning:", notifErr.message);
    }

    res.json({
      success: true,
      message: "Complaint status updated successfully",
      status: complaint.status,
      resolutionNote: complaint.resolutionNote,
      timeline: formatComplaintTimeline(complaint.timeline)
    });
  } catch (error) {
    sendWardenRouteError(res, "Warden update status error", error, "Complaint not found");
  }
});

/**
 * 5. POST /api/warden/complaints/:id/assign
 * Assign complaint to an active scoped staff member within the same tenant
 */
router.post("/complaints/:id/assign", auth, auth.requireWarden, async (req, res) => {
  try {
    const { warden, tenantId } = await getWardenScope(req.user.userId);
    const { staffId, instructions } = req.body;

    if (!staffId) {
      return res.status(400).json({ message: "Staff member selection is required" });
    }

    const complaint = await Complaint.findById(req.params.id);
    if (!complaint) {
      return res.status(404).json({ message: "Complaint not found" });
    }

    if (!isComplaintAuthorized(complaint, warden)) {
      return res.status(403).json({ message: "Access denied. Complaint is outside authorized hostel scope." });
    }

    // Verify staff exists, belongs to same tenant and warden's authorized hostel/block, is staff role, and active
    const staff = await User.findById(staffId);
    if (!staff || staff.role !== "staff") {
      return res.status(400).json({ message: "Invalid staff member selected" });
    }

    if (staff.isActive === false) {
      return res.status(400).json({ message: "Selected staff member is inactive and cannot be assigned tasks" });
    }

    if (!isStaffAuthorizedForWarden(staff, warden)) {
      return res.status(403).json({ message: "Staff member does not belong to your authorized tenant or hostel scope" });
    }

    const complaintTenantId = resolveTenantId(complaint.tenantId || tenantId);
    complaint.assignedStaff = staff._id;
    complaint.assignmentInstructions = instructions ? instructions.trim() : "";
    complaint.status = "assigned";

    complaint.timeline.push({
      status: "assigned",
      note: instructions ? instructions.trim() : `Assigned to ${staff.name} (${staff.department || "Staff"})`,
      updatedBy: warden._id
    });

    await complaint.save();
    await populateDocumentTimeline(complaint);

    // Create notifications for staff and student strictly within tenant with deduplication
    try {
      if (mongoose.Types.ObjectId.isValid(staff._id) && mongoose.Types.ObjectId.isValid(complaint._id)) {
        const existingStaffNotif = await Notification.findOne(
          applyTenantFilter({
            recipient: staff._id,
            type: "complaint_assigned",
            complaintId: complaint._id
          }, complaintTenantId)
        );
        if (!existingStaffNotif) {
          await Notification.create({
            tenantId: complaintTenantId,
            recipient: staff._id,
            title: "Task Assigned",
            message: `You have been assigned to ${complaint.ticketId || "complaint"} (${complaint.title}).`,
            type: "complaint_assigned",
            complaintId: complaint._id
          });
        }
      }

      if (mongoose.Types.ObjectId.isValid(complaint.student) && mongoose.Types.ObjectId.isValid(complaint._id)) {
        const existingStudentNotif = await Notification.findOne(
          applyTenantFilter({
            recipient: complaint.student,
            type: "complaint_assigned",
            complaintId: complaint._id
          }, complaintTenantId)
        );
        if (!existingStudentNotif) {
          await Notification.create({
            tenantId: complaintTenantId,
            recipient: complaint.student,
            title: "Staff Assigned to Your Complaint",
            message: `${staff.name} (${staff.department || "Staff"}) has been assigned to your complaint "${complaint.title}".`,
            type: "complaint_assigned",
            complaintId: complaint._id
          });
        }
      }
    } catch (notifErr) {
      console.warn("Notification creation warning:", notifErr.message);
    }

    res.json({
      success: true,
      message: `Complaint assigned to ${staff.name} successfully`,
      assignedStaff: {
        id: staff._id.toString(),
        name: staff.name,
        department: staff.department || ""
      },
      status: complaint.status,
      timeline: formatComplaintTimeline(complaint.timeline)
    });
  } catch (error) {
    sendWardenRouteError(res, "Warden assign complaint error", error, "Complaint or staff member not found");
  }
});

/**
 * 6. GET /api/warden/staff
 * List staff members scoped to Warden's hostel with assignment metrics
 */
router.get("/staff", auth, auth.requireWarden, async (req, res) => {
  try {
    const { warden, isChiefWarden, cleanHostelName, tenantId } = await getWardenScope(req.user.userId);
    const { filter, search, hostelName } = req.query;

    const baseQuery = { role: "staff" };
    if (!isChiefWarden) {
      if (hostelName && hostelName !== "all" && !isHostelMatch(hostelName, cleanHostelName)) {
        return res.status(403).json({ message: "Access denied. Cannot query staff outside your authorized hostel." });
      }
      baseQuery.hostelName = { $regex: buildHostelRegex(cleanHostelName) };
      if (warden.hostelBlock && warden.hostelBlock.trim() && warden.hostelBlock.trim().toLowerCase() !== "all") {
        const blockRegex = buildBlockFilter(warden.hostelBlock);
        if (blockRegex) {
          baseQuery.hostelBlock = { $regex: blockRegex };
        }
      }
    } else if (hostelName && hostelName !== "all") {
      baseQuery.hostelName = { $regex: buildHostelRegex(hostelName) };
    }

    if (filter === "active") {
      baseQuery.isActive = { $ne: false };
    } else if (filter === "inactive") {
      baseQuery.isActive = false;
    }

    if (search && search.trim()) {
      const searchRegex = new RegExp(escapeRegex(search.trim()), "i");
      baseQuery.$or = [
        { name: searchRegex },
        { department: searchRegex },
        { staffId: searchRegex },
        { hostelName: searchRegex },
        { email: searchRegex }
      ];
    }

    const staffList = await User.find(applyTenantFilter(baseQuery, tenantId))
      .select("-password")
      .sort({ createdAt: -1 });

    // Calculate tenant-scoped assignment statistics for each staff member
    const staffWithMetrics = await Promise.all(
      staffList.map(async (s) => {
        const [totalAssigned, completedCount, inProgressCount, pendingCount] = await Promise.all([
          Complaint.countDocuments(applyTenantFilter({ assignedStaff: s._id }, tenantId)),
          Complaint.countDocuments(applyTenantFilter({ assignedStaff: s._id, status: "resolved" }, tenantId)),
          Complaint.countDocuments(applyTenantFilter({ assignedStaff: s._id, status: "in_progress" }, tenantId)),
          Complaint.countDocuments(applyTenantFilter({ assignedStaff: s._id, status: "assigned" }, tenantId))
        ]);

        return {
          id: s._id.toString(),
          staffId: s.staffId || "",
          name: s.name,
          email: s.email,
          phone: s.phone || "",
          department: s.department || "General Maintenance",
          hostelName: s.hostelName || cleanHostelName,
          hostelBlock: s.hostelBlock || "",
          isActive: s.isActive !== false,
          totalAssigned,
          completedCount,
          inProgressCount,
          pendingCount
        };
      })
    );

    res.json({
      success: true,
      count: staffWithMetrics.length,
      staff: staffWithMetrics
    });
  } catch (error) {
    console.error("Warden staff list error:", error.message);
    res.status(error.status || 500).json({ message: error.message || "Server error" });
  }
});

/**
 * 7. POST /api/warden/staff
 * Warden creates a staff account scoped strictly to their authorized tenant and hostel/block scope
 */
router.post("/staff", auth, auth.requireWarden, async (req, res) => {
  try {
    const { warden, isChiefWarden, cleanHostelName, tenantId } = await getWardenScope(req.user.userId);
    const { name, email, phone, department, hostelBlock, hostelName, password } = req.body;

    if (
      req.body.tenantId !== undefined ||
      req.body.role !== undefined ||
      req.body.isChiefWarden !== undefined
    ) {
      return res.status(403).json({
        message: "Protected tenant, role, or privilege fields cannot be set manually"
      });
    }

    if (!name || !email || !password || !department) {
      return res.status(400).json({
        message: "Name, email, department, and temporary password are required"
      });
    }

    const cleanName = name.trim();
    const cleanEmail = email.trim().toLowerCase();
    const cleanDept = department.trim();
    const cleanPhone = phone ? phone.trim() : "";
    const cleanBlock = hostelBlock ? hostelBlock.trim() : warden.hostelBlock || "";

    let targetHostel = cleanHostelName;
    if (!isChiefWarden) {
      if (hostelName && hostelName.trim() && !isHostelMatch(hostelName.trim(), cleanHostelName)) {
        return res.status(403).json({
          message: "Access denied. Cannot create staff outside your assigned hostel."
        });
      }
      if (
        warden.hostelBlock &&
        warden.hostelBlock.trim() &&
        warden.hostelBlock.trim().toLowerCase() !== "all" &&
        cleanBlock &&
        !checkBlockAuthorized({ hostelBlock: cleanBlock }, warden)
      ) {
        return res.status(403).json({
          message: "Access denied. Cannot create staff outside your assigned hostel block."
        });
      }
    } else if (isChiefWarden) {
      if (hostelName && hostelName.trim()) {
        if (tenantId === TENANT_IDS.PLAY_DEMO) {
          targetHostel = hostelName.trim();
        } else {
          const canonical = getCanonicalHostelName(hostelName.trim());
          if (!ALL_CAMPUS_HOSTELS.includes(canonical)) {
            return res.status(400).json({
              message: `Invalid hostel name. Allowed campus hostels: ${ALL_CAMPUS_HOSTELS.join(", ")}`
            });
          }
          targetHostel = canonical;
        }
      } else {
        targetHostel = tenantId === TENANT_IDS.PLAY_DEMO ? cleanHostelName : "BH-1";
      }
    }

    const emailRegex = /^[^\s@]+@[^\s@]+\.[^\s@]+$/;
    if (!emailRegex.test(cleanEmail)) {
      return res.status(400).json({ message: "Invalid email format" });
    }

    if (password.length < 8) {
      return res.status(400).json({ message: "Temporary password must be at least 8 characters" });
    }

    // Email uniqueness check
    const existingUser = await User.findOne({ email: cleanEmail });
    if (existingUser) {
      return res.status(409).json({ message: "An account with this email already exists" });
    }

    // Generate collision-safe unique staff ID
    const generatedStaffId = await generateUniqueStaffId(User);

    let tempPassword = password ? password.trim() : "";
    if (!tempPassword) {
      tempPassword = generateSecureTemporaryPassword(12);
    } else if (tempPassword.length < 8) {
      return res.status(400).json({ message: "Temporary password must be at least 8 characters" });
    }

    const hashedPassword = await bcrypt.hash(tempPassword, 10);

    const staff = await User.create({
      tenantId,
      name: cleanName,
      email: cleanEmail,
      phone: cleanPhone,
      department: cleanDept,
      staffId: generatedStaffId,
      hostelName: targetHostel,
      hostelBlock: cleanBlock,
      password: hashedPassword,
      role: "staff",
      isChiefWarden: false,
      isActive: true,
      mustChangePassword: true,
      acceptedTerms: true
    });

    res.status(201).json({
      success: true,
      message: "Staff member created successfully",
      staff: {
        id: staff._id.toString(),
        tenantId: resolveTenantId(staff.tenantId),
        staffId: staff.staffId,
        name: staff.name,
        email: staff.email,
        phone: staff.phone,
        department: staff.department,
        hostelName: staff.hostelName,
        hostelBlock: staff.hostelBlock,
        isActive: staff.isActive
      },
      temporaryPassword: tempPassword
    });
  } catch (error) {
    console.error("Warden create staff error:", error.message);
    res.status(error.status || 500).json({ message: error.message || "Server error" });
  }
});

/**
 * 7B. GET /api/warden/wardens (Retired)
 * Retired in Single Chief Warden architecture
 */
router.get("/wardens", auth, auth.requireWarden, async (req, res) => {
  return res.status(410).json({
    success: false,
    message: "Warden listing endpoint has been retired. Single Chief Warden architecture is in effect."
  });
});

/**
 * 7C. POST /api/warden/wardens (Retired)
 * Retired in Single Chief Warden architecture
 */
router.post("/wardens", auth, auth.requireWarden, async (req, res) => {
  return res.status(410).json({
    success: false,
    message: "Multiple warden provisioning has been retired. A single Chief Warden manages the campus."
  });
});

/**
 * 8. GET /api/warden/staff/:id
 * Staff profile with task counts and history (strictly tenant and hostel/block scoped)
 */
router.get("/staff/:id", auth, auth.requireWarden, async (req, res) => {
  try {
    const { warden, cleanHostelName, tenantId } = await getWardenScope(req.user.userId);

    const staff = await User.findById(req.params.id).select("-password");
    if (!staff || staff.role !== "staff") {
      return res.status(404).json({ message: "Staff member not found" });
    }

    if (!isStaffAuthorizedForWarden(staff, warden)) {
      return res.status(403).json({ message: "Access denied. Staff member is outside your authorized tenant or hostel scope." });
    }

    const [totalAssigned, completedCount, inProgressCount, pendingCount, recentTasks] = await Promise.all([
      Complaint.countDocuments(applyTenantFilter({ assignedStaff: staff._id }, tenantId)),
      Complaint.countDocuments(applyTenantFilter({ assignedStaff: staff._id, status: "resolved" }, tenantId)),
      Complaint.countDocuments(applyTenantFilter({ assignedStaff: staff._id, status: "in_progress" }, tenantId)),
      Complaint.countDocuments(applyTenantFilter({ assignedStaff: staff._id, status: "assigned" }, tenantId)),
      Complaint.find(applyTenantFilter({ assignedStaff: staff._id }, tenantId))
        .sort({ updatedAt: -1 })
        .limit(5)
        .select("title ticketId category status priority roomNumber hostelBlock createdAt")
    ]);

    res.json({
      success: true,
      staff: {
        id: staff._id.toString(),
        tenantId: resolveTenantId(staff.tenantId),
        staffId: staff.staffId || "",
        name: staff.name,
        email: staff.email,
        phone: staff.phone || "",
        department: staff.department || "",
        hostelName: staff.hostelName || cleanHostelName,
        hostelBlock: staff.hostelBlock || "",
        isActive: staff.isActive !== false,
        stats: {
          totalAssigned,
          completedCount,
          inProgressCount,
          pendingCount
        },
        recentTasks: recentTasks.map((t) => ({
          id: t._id.toString(),
          ticketId: t.ticketId,
          title: t.title,
          category: t.category,
          status: t.status,
          priority: t.priority,
          roomNumber: t.roomNumber,
          hostelBlock: t.hostelBlock,
          createdAt: t.createdAt
        }))
      }
    });
  } catch (error) {
    sendWardenRouteError(res, "Warden get staff details error", error, "Staff member not found");
  }
});

/**
 * 9. PUT /api/warden/staff/:id
 * Update staff details within authorized tenant/hostel/block scope
 */
router.put("/staff/:id", auth, auth.requireWarden, async (req, res) => {
  try {
    const { warden, isChiefWarden } = await getWardenScope(req.user.userId);
    const { name, phone, department, hostelBlock } = req.body;

    if (
      req.body.tenantId !== undefined ||
      req.body.role !== undefined ||
      req.body.isChiefWarden !== undefined ||
      req.body.hostelName !== undefined
    ) {
      return res.status(403).json({
        message: "Protected tenant, role, privilege, or hostel fields cannot be reassigned via this endpoint"
      });
    }

    const staff = await User.findById(req.params.id);
    if (!staff || staff.role !== "staff") {
      return res.status(404).json({ message: "Staff member not found" });
    }

    if (!isStaffAuthorizedForWarden(staff, warden)) {
      return res.status(403).json({ message: "Access denied. Staff member is outside your authorized tenant or hostel scope." });
    }

    if (
      !isChiefWarden &&
      warden.hostelBlock &&
      warden.hostelBlock.trim() &&
      warden.hostelBlock.trim().toLowerCase() !== "all" &&
      hostelBlock !== undefined &&
      !checkBlockAuthorized({ hostelBlock }, warden)
    ) {
      return res.status(403).json({ message: "Access denied. Cannot move staff member outside your authorized block." });
    }

    if (name) staff.name = name.trim();
    if (phone !== undefined) staff.phone = phone.trim();
    if (department) staff.department = department.trim();
    if (hostelBlock !== undefined) staff.hostelBlock = hostelBlock.trim();

    await staff.save();

    res.json({
      success: true,
      message: "Staff member updated successfully",
      staff: {
        id: staff._id.toString(),
        name: staff.name,
        email: staff.email,
        phone: staff.phone,
        department: staff.department,
        hostelBlock: staff.hostelBlock,
        isActive: staff.isActive
      }
    });
  } catch (error) {
    sendWardenRouteError(res, "Warden update staff error", error, "Staff member not found");
  }
});

/**
 * 10. PATCH /api/warden/staff/:id/status
 * Activate or deactivate staff member within authorized tenant/hostel/block scope
 */
router.patch("/staff/:id/status", auth, auth.requireWarden, async (req, res) => {
  try {
    const { warden } = await getWardenScope(req.user.userId);
    const { isActive } = req.body;

    if (typeof isActive !== "boolean") {
      return res.status(400).json({ message: "isActive boolean is required" });
    }

    const staff = await User.findById(req.params.id);
    if (!staff || staff.role !== "staff") {
      return res.status(404).json({ message: "Staff member not found" });
    }

    if (!isStaffAuthorizedForWarden(staff, warden)) {
      return res.status(403).json({ message: "Access denied. Staff member is outside your authorized tenant or hostel scope." });
    }

    staff.isActive = isActive;
    await staff.save();

    res.json({
      success: true,
      message: `Staff member account ${isActive ? "activated" : "deactivated"} successfully`,
      isActive: staff.isActive
    });
  } catch (error) {
    sendWardenRouteError(res, "Warden toggle staff status error", error, "Staff member not found");
  }
});

/**
 * 11. GET /api/warden/reports
 * Aggregated trends and category analytics for Warden's hostel
 */
router.get("/reports", auth, auth.requireWarden, async (req, res) => {
  try {
    const { complaintQuery } = await getWardenScope(req.user.userId);
    const { timeRange } = req.query; // 7days, 30days, 90days, all

    const query = { ...complaintQuery };

    if (timeRange && timeRange !== "all") {
      const days = timeRange === "7days" ? 7 : timeRange === "90days" ? 90 : 30;
      const sinceDate = new Date();
      sinceDate.setDate(sinceDate.getDate() - days);
      query.createdAt = { $gte: sinceDate };
    }

    const [total, pendingCount, inProgressCount, resolvedCount, allComplaints] = await Promise.all([
      Complaint.countDocuments(query),
      Complaint.countDocuments({ ...query, status: { $in: ["submitted", "under_review"] } }),
      Complaint.countDocuments({ ...query, status: { $in: ["assigned", "in_progress"] } }),
      Complaint.countDocuments({ ...query, status: "resolved" }),
      Complaint.find(query).select("category status createdAt updatedAt timeline")
    ]);

    // Category breakdown
    const categoryCounts = {};
    allComplaints.forEach((c) => {
      const cat = c.category ? c.category.toLowerCase() : "other";
      categoryCounts[cat] = (categoryCounts[cat] || 0) + 1;
    });

    const categoryBreakdown = Object.entries(categoryCounts).map(([category, count]) => ({
      category,
      count
    }));

    // Date trends (last 5 intervals or daily grouped)
    const trendMap = {};
    allComplaints.forEach((c) => {
      const dateKey = new Date(c.createdAt).toLocaleDateString("en-US", { month: "short", day: "numeric" });
      trendMap[dateKey] = (trendMap[dateKey] || 0) + 1;
    });

    const trends = Object.entries(trendMap).map(([date, count]) => ({
      date,
      count
    }));

    // Calculate average resolution time if reliable
    let totalResolutionHours = 0;
    let resolvedWithTimestampsCount = 0;
    allComplaints.forEach((c) => {
      if (c.status === "resolved" && c.createdAt && c.updatedAt) {
        const diffMs = new Date(c.updatedAt).getTime() - new Date(c.createdAt).getTime();
        const diffHours = diffMs / (1000 * 60 * 60);
        if (diffHours >= 0) {
          totalResolutionHours += diffHours;
          resolvedWithTimestampsCount++;
        }
      }
    });

    const avgResolutionHours =
      resolvedWithTimestampsCount > 0 ? Math.round(totalResolutionHours / resolvedWithTimestampsCount) : 0;

    res.json({
      success: true,
      timeRange: timeRange || "30days",
      stats: {
        total,
        pending: pendingCount,
        inProgress: inProgressCount,
        resolved: resolvedCount,
        avgResolutionHours
      },
      categoryBreakdown,
      trends
    });
  } catch (error) {
    console.error("Warden reports error:", error.message);
    res.status(error.status || 500).json({ message: error.message || "Server error" });
  }
});

/**
 * 12. GET & PUT /api/warden/profile
 */
router.get("/profile", auth, auth.requireWarden, async (req, res) => {
  try {
    const warden = await User.findById(req.user.userId).select("-password");
    if (!warden) return res.status(404).json({ message: "Warden not found" });
    if (warden.isActive === false) return res.status(403).json({ message: "Warden account has been deactivated" });
    const isChief = isChiefWardenUser(warden);
    res.json({
      success: true,
      warden: {
        id: warden._id.toString(),
        tenantId: resolveTenantId(warden.tenantId),
        wardenId: warden.wardenId || "",
        name: warden.name,
        email: warden.email,
        gender: warden.gender || "",
        phone: warden.phone || "",
        hostelName: isChief ? "Campus-Wide (BH-1 to BH-10 & GH-1 to GH-10)" : warden.hostelName,
        hostelBlock: isChief ? "All Blocks" : (warden.hostelBlock || ""),
        isChiefWarden: isChief,
        profilePhoto: warden.profilePhoto || "",
        role: warden.role
      }
    });
  } catch (error) {
    res.status(500).json({ message: "Server error" });
  }
});

router.put("/profile", auth, auth.requireWarden, async (req, res) => {
  try {
    const body = req.body || {};
    const protectedWardenFields = ["tenantId", "role", "isChiefWarden", "hostelName", "hostelBlock", "wardenId", "isActive"];
    for (const field of protectedWardenFields) {
      if (Object.prototype.hasOwnProperty.call(body, field) && body[field] !== undefined) {
        return res.status(403).json({
          message: `Protected field "${field}" cannot be modified via profile updates`
        });
      }
    }

    const { name, phone } = body;
    const warden = await User.findById(req.user.userId);
    if (!warden) return res.status(404).json({ message: "Warden not found" });
    if (warden.isActive === false) return res.status(403).json({ message: "Warden account has been deactivated" });

    if (name) warden.name = String(name).trim();
    if (phone !== undefined) warden.phone = String(phone).trim();
    await warden.save();

    res.json({
      success: true,
      message: "Profile updated successfully",
      warden: {
        id: warden._id.toString(),
        tenantId: resolveTenantId(warden.tenantId),
        name: warden.name,
        email: warden.email,
        phone: warden.phone || "",
        hostelName: warden.hostelName,
        hostelBlock: warden.hostelBlock || ""
      }
    });
  } catch (error) {
    res.status(500).json({ message: "Server error" });
  }
});

module.exports = router;
