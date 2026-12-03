const mongoose = require("mongoose");
const { TENANT_IDS, VALID_TENANTS } = require("../utils/tenantUtils");

const timelineSchema = new mongoose.Schema(
  {
    status: {
      type: String,
      enum: [
        "submitted",
        "under_review",
        "assigned",
        "in_progress",
        "resolved",
        "withdrawn"
      ],
      required: true
    },
    note: {
      type: String,
      default: ""
    },
    updatedBy: {
      type: mongoose.Schema.Types.ObjectId,
      ref: "User",
      default: null
    }
  },
  {
    timestamps: true
  }
);

const complaintSchema = new mongoose.Schema(
  {
    tenantId: {
      type: String,
      enum: VALID_TENANTS,
      default: TENANT_IDS.PRODUCTION,
      required: true,
      trim: true,
      index: true
    },
    ticketId: {
      type: String,
      unique: true,
      default: () =>
        `HC-${Date.now().toString().slice(-6)}`
    },

    clientRequestId: {
      type: String,
      trim: true,
      maxlength: 128
    },

    student: {
      type: mongoose.Schema.Types.ObjectId,
      ref: "User",
      required: true
    },

    title: {
      type: String,
      required: true,
      trim: true,
      maxlength: 150
    },

    description: {
      type: String,
      required: true,
      trim: true,
      maxlength: 1000
    },

    category: {
      type: String,
      enum: [
        "plumbing",
        "electrical",
        "internet",
        "cleaning",
        "furniture",
        "other"
      ],
      required: true
    },

    priority: {
      type: String,
      enum: [
        "low",
        "medium",
        "high",
        "emergency"
      ],
      default: "medium"
    },

    hostelName: {
      type: String,
      default: "",
      trim: true
    },

    hostelBlock: {
      type: String,
      required: true,
      trim: true
    },

    roomNumber: {
      type: String,
      required: true,
      trim: true
    },

    photoUrl: {
      type: String,
      default: ""
    },

    aiSummary: {
      type: String,
      default: "",
      trim: true
    },

    aiStatus: {
      type: String,
      enum: ["not_started", "processing", "completed", "failed"],
      default: "not_started"
    },

    aiProvider: {
      type: String,
      default: "",
      trim: true
    },

    aiAssessedAt: {
      type: Date,
      default: null
    },

    aiError: {
      type: String,
      default: "",
      trim: true
    },

    status: {
      type: String,
      enum: [
        "submitted",
        "under_review",
        "assigned",
        "in_progress",
        "resolved",
        "withdrawn"
      ],
      default: "submitted"
    },

    assignedStaff: {
      type: mongoose.Schema.Types.ObjectId,
      ref: "User",
      default: null
    },

    assignmentInstructions: {
      type: String,
      default: "",
      trim: true
    },

    completionPhotoUrl: {
      type: String,
      default: ""
    },

    workNotes: {
      type: String,
      default: "",
      trim: true
    },

    resolutionNote: {
      type: String,
      default: "",
      trim: true
    },

    timeline: {
      type: [timelineSchema],
      default: []
    }
  },
  {
    timestamps: true
  }
);

complaintSchema.index(
  { clientRequestId: 1 },
  { unique: true, sparse: true }
);

module.exports = mongoose.model("Complaint", complaintSchema);