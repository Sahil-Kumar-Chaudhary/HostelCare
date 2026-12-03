/**
 * provisionPlayReviewers.js
 *
 * Operator utility to provision the three isolated Google Play Console reviewer demo accounts
 * in tenantId = "play_demo", plus optional isolated sample demo complaints.
 *
 * SECURITY PROPERTIES:
 * - Never auto-runs on startup and has no HTTP route exposure.
 * - Hardcodes tenantId = "play_demo" and isChiefWarden = false.
 * - Generates cryptographically random >= 20-character passwords via crypto.randomInt
 *   and stores only bcryptjs (salt rounds 10) hashes in MongoDB.
 * - Never resets or overwrites existing accounts.
 * - Requires --confirm-production when targeting production "HostelCareDB".
 */

const crypto = require("crypto");
const fs = require("fs");
const path = require("path");
const bcrypt = require("bcryptjs");
const mongoose = require("mongoose");
require("dotenv").config({ path: path.join(__dirname, "../.env") });

const User = require("../models/User");
const Complaint = require("../models/Complaint");
const { TENANT_IDS } = require("../utils/tenantUtils");

const DEMO_HOSTEL_NAME = "Play-Demo";
const DEMO_HOSTEL_BLOCK = "A";

// Tiny valid synthetic PNG (1x1 transparent pixel) for optional offline/photo UI demo without touching real user photos
const SYNTHETIC_DEMO_PHOTO_DATA_URI =
  "data:image/png;base64,iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mP8z8BQDwAEhQGAhKmMIQAAAABJRU5ErkJggg==";

const REVIEWER_SPECS = Object.freeze({
  student: Object.freeze({
    tenantId: TENANT_IDS.PLAY_DEMO,
    role: "student",
    name: "HostelCare Play Reviewer Student",
    email: "sahilku707+hostelcare.student@gmail.com",
    studentId: "HC-PLAY-STU-001",
    gender: "Male",
    phone: "+91 9000000101",
    collegeName: "HostelCare Demo Institute",
    course: "B.Tech Computer Science",
    currentYear: "3",
    semester: "5",
    hostelName: DEMO_HOSTEL_NAME,
    hostelBlock: DEMO_HOSTEL_BLOCK,
    roomNumber: "101",
    isChiefWarden: false,
    isActive: true,
    acceptedTerms: true
  }),
  warden: Object.freeze({
    tenantId: TENANT_IDS.PLAY_DEMO,
    role: "warden",
    name: "HostelCare Play Reviewer Warden",
    email: "sahilku707+hostelcare.warden@gmail.com",
    wardenId: "HC-PLAY-WRD-001",
    gender: "Male",
    phone: "+91 9000000102",
    hostelName: DEMO_HOSTEL_NAME,
    hostelBlock: "all",
    isChiefWarden: false,
    isActive: true,
    acceptedTerms: true
  }),
  staff: Object.freeze({
    tenantId: TENANT_IDS.PLAY_DEMO,
    role: "staff",
    name: "HostelCare Play Reviewer Staff",
    email: "sahilku707+hostelcare.staff@gmail.com",
    staffId: "HC-PLAY-STF-001",
    department: "Plumbing & General Maintenance",
    phone: "+91 9000000103",
    hostelName: DEMO_HOSTEL_NAME,
    hostelBlock: DEMO_HOSTEL_BLOCK,
    isChiefWarden: false,
    isActive: true,
    mustChangePassword: false,
    acceptedTerms: true
  })
});

function generateStrongReviewerPassword(length = 24) {
  const actualLen = Math.max(20, length);
  const upper = "ABCDEFGHJKLMNPQRSTUVWXYZ";
  const lower = "abcdefghijkmnopqrstuvwxyz";
  const digits = "23456789";
  const special = "!@#$%^&*()-_=+";
  const all = upper + lower + digits + special;

  const chars = [
    upper[crypto.randomInt(upper.length)],
    lower[crypto.randomInt(lower.length)],
    digits[crypto.randomInt(digits.length)],
    special[crypto.randomInt(special.length)]
  ];
  while (chars.length < actualLen) {
    chars.push(all[crypto.randomInt(all.length)]);
  }
  // Fisher-Yates unbiased shuffle with crypto.randomInt
  for (let i = chars.length - 1; i > 0; i--) {
    const j = crypto.randomInt(i + 1);
    const tmp = chars[i];
    chars[i] = chars[j];
    chars[j] = tmp;
  }
  return chars.join("");
}

async function provisionSingleReviewer(UserModel, spec, passwordOverride = null) {
  const cleanEmail = spec.email.trim().toLowerCase();
  const idChecks = [{ email: cleanEmail }];
  if (spec.studentId) idChecks.push({ studentId: spec.studentId });
  if (spec.wardenId) idChecks.push({ wardenId: spec.wardenId });
  if (spec.staffId) idChecks.push({ staffId: spec.staffId });

  const existing = await UserModel.findOne({ $or: idChecks });
  if (existing) {
    return {
      created: false,
      role: spec.role,
      email: existing.email,
      tenantId: existing.tenantId || "",
      id: existing._id ? existing._id.toString() : ""
    };
  }

  const rawPassword = passwordOverride || generateStrongReviewerPassword(24);
  if (rawPassword.length < 20) {
    throw new Error(`Reviewer password for ${spec.role} must be at least 20 characters.`);
  }

  const hashedPassword = await bcrypt.hash(rawPassword, 10);
  const created = await UserModel.create({
    ...spec,
    email: cleanEmail,
    password: hashedPassword,
    acceptedTermsAt: new Date()
  });

  return {
    created: true,
    role: spec.role,
    name: created.name,
    email: created.email,
    tenantId: created.tenantId,
    id: created._id ? created._id.toString() : "",
    code: spec.studentId || spec.wardenId || spec.staffId,
    generatedPassword: rawPassword
  };
}

async function seedDemoComplaintsIfEmpty(ComplaintModel, studentUser, staffUser, wardenUser) {
  const existingCount = await ComplaintModel.countDocuments({
    tenantId: TENANT_IDS.PLAY_DEMO,
    student: studentUser._id
  });
  if (existingCount > 0) {
    return { seeded: false, existingCount };
  }

  const sampleComplaints = [
    {
      tenantId: TENANT_IDS.PLAY_DEMO,
      ticketId: "HC-DEMO-1001",
      student: studentUser._id,
      title: "Washbasin pipe leak in Room 101",
      description: "Steady water drip below the washbasin trap in Play-Demo Block A Room 101.",
      category: "plumbing",
      priority: "high",
      hostelName: DEMO_HOSTEL_NAME,
      hostelBlock: DEMO_HOSTEL_BLOCK,
      roomNumber: "101",
      photoUrl: SYNTHETIC_DEMO_PHOTO_DATA_URI,
      aiSummary: "Leaking washbasin drain trap requiring plumbing inspection and washer replacement.",
      aiStatus: "completed",
      status: "assigned",
      assignedStaff: staffUser._id,
      assignmentInstructions: "Inspect trap joint and replace worn gasket.",
      timeline: [
        { status: "submitted", note: "Demo complaint submitted", updatedBy: studentUser._id },
        { status: "under_review", note: "Reviewed by Demo Warden", updatedBy: wardenUser._id },
        { status: "assigned", note: "Assigned to Play Reviewer Staff", updatedBy: wardenUser._id }
      ]
    },
    {
      tenantId: TENANT_IDS.PLAY_DEMO,
      ticketId: "HC-DEMO-1002",
      student: studentUser._id,
      title: "Loose study desk hinge in Room 101",
      description: "Right cabinet hinge screws on the study desk have loosened.",
      category: "furniture",
      priority: "medium",
      hostelName: DEMO_HOSTEL_NAME,
      hostelBlock: DEMO_HOSTEL_BLOCK,
      roomNumber: "101",
      photoUrl: SYNTHETIC_DEMO_PHOTO_DATA_URI,
      aiSummary: "Loose study desk cabinet hinge needing carpenter fastener tightening.",
      aiStatus: "completed",
      status: "submitted",
      timeline: [
        { status: "submitted", note: "Demo complaint submitted", updatedBy: studentUser._id }
      ]
    }
  ];

  const created = await ComplaintModel.insertMany(sampleComplaints);
  return { seeded: true, count: created.length };
}

async function provisionPlayReviewers(options = {}) {
  const dbName = options.dbName || process.env.MONGODB_DB_NAME || process.env.DB_NAME || "HostelCareDB";
  const isProductionTarget = dbName === "HostelCareDB" || process.env.NODE_ENV === "production";

  if (isProductionTarget && !options.confirmProduction) {
    throw new Error(
      `[Safety Guard] Provisioning against "${dbName}" requires explicit --confirm-production (options.confirmProduction = true).`
    );
  }

  const UserModel = options.UserModel || User;
  const ComplaintModel = options.ComplaintModel || Complaint;

  let shouldClose = false;
  if (!options.skipConnect && mongoose.connection.readyState === 0) {
    const mongoUri = options.mongoUri || process.env.MONGO_URI;
    if (!mongoUri) {
      throw new Error("MONGO_URI is required to connect to MongoDB.");
    }
    await mongoose.connect(mongoUri, { dbName });
    shouldClose = true;
  }

  try {
    const passwords = options.passwords || {};
    const studentResult = await provisionSingleReviewer(UserModel, REVIEWER_SPECS.student, passwords.student || null);
    const wardenResult = await provisionSingleReviewer(UserModel, REVIEWER_SPECS.warden, passwords.warden || null);
    const staffResult = await provisionSingleReviewer(UserModel, REVIEWER_SPECS.staff, passwords.staff || null);

    let demoDataResult = { seeded: false, skipped: !options.seedDemoData };
    if (options.seedDemoData) {
      const studentDoc = await UserModel.findOne({ email: REVIEWER_SPECS.student.email, tenantId: TENANT_IDS.PLAY_DEMO });
      const wardenDoc = await UserModel.findOne({ email: REVIEWER_SPECS.warden.email, tenantId: TENANT_IDS.PLAY_DEMO });
      const staffDoc = await UserModel.findOne({ email: REVIEWER_SPECS.staff.email, tenantId: TENANT_IDS.PLAY_DEMO });
      if (studentDoc && wardenDoc && staffDoc) {
        demoDataResult = await seedDemoComplaintsIfEmpty(ComplaintModel, studentDoc, staffDoc, wardenDoc);
      }
    }

    return {
      dbName,
      tenantId: TENANT_IDS.PLAY_DEMO,
      accounts: {
        student: studentResult,
        warden: wardenResult,
        staff: staffResult
      },
      demoData: demoDataResult
    };
  } finally {
    if (shouldClose) {
      await mongoose.connection.close();
    }
  }
}

if (require.main === module) {
  const args = process.argv.slice(2);
  const confirmProduction = args.includes("--confirm-production");
  const seedDemoData = args.includes("--with-demo-data");
  const dbArg = args.find((a) => a.startsWith("--db=") || a.startsWith("--dbName="));
  const dbName = dbArg ? dbArg.split("=")[1] : undefined;
  const credOutArg = args.find((a) => a.startsWith("--credentials-out="));
  const credentialsOutPath = credOutArg ? credOutArg.split("=").slice(1).join("=").trim() : "";

  if (!credentialsOutPath) {
    console.error(
      "[Provision Error]: --credentials-out=<secure-local-file-path> is required so generated passwords are NEVER printed to stdout/logs."
    );
    process.exit(1);
  }

  provisionPlayReviewers({ confirmProduction, seedDemoData, dbName })
    .then((res) => {
      console.log(`Tenant: ${res.tenantId}, DB: ${res.dbName}`);
      const createdCredentials = {};
      for (const role of ["student", "warden", "staff"]) {
        const acc = res.accounts[role];
        console.log(`- ${role}: created=${acc.created}, email=${acc.email}, tenantId=${acc.tenantId}`);
        if (acc.created && acc.generatedPassword) {
          createdCredentials[role] = {
            email: acc.email,
            tenantId: acc.tenantId,
            password: acc.generatedPassword
          };
        }
      }
      if (Object.keys(createdCredentials).length > 0) {
        const resolvedOut = path.resolve(credentialsOutPath);
        fs.mkdirSync(path.dirname(resolvedOut), { recursive: true });
        fs.writeFileSync(resolvedOut, JSON.stringify(createdCredentials, null, 2) + "\n", { mode: 0o600 });
        console.log(`One-time reviewer credentials written privately to ${resolvedOut} (omitted from console logs).`);
      } else {
        console.log("All reviewer accounts already existed; no new passwords generated or written.");
      }
      console.log("Demo data:", JSON.stringify(res.demoData));
      process.exit(0);
    })
    .catch((err) => {
      console.error("[Provision Error]:", err.message);
      process.exit(1);
    });
}

module.exports = {
  DEMO_HOSTEL_NAME,
  DEMO_HOSTEL_BLOCK,
  SYNTHETIC_DEMO_PHOTO_DATA_URI,
  REVIEWER_SPECS,
  generateStrongReviewerPassword,
  provisionPlayReviewers
};
