/**
 * Comprehensive Multi-Tenant Security, Authorization & Isolation Test Suite
 * Tests all 18+ security requirements using isolated in-memory Mongo-semantics stores,
 * real JWT authentication middleware, and mocked AI providers (never connecting to production MongoDB).
 */

const assert = require("assert");
const bcrypt = require("bcryptjs");
const jwt = require("jsonwebtoken");
const mongoose = require("mongoose");

process.env.JWT_SECRET = process.env.JWT_SECRET || "isolated_test_jwt_secret_key_for_security_suite";

const User = require("../models/User");
const Complaint = require("../models/Complaint");
const Notification = require("../models/Notification");
const authMiddleware = require("../middleware/auth");
const authRouter = require("../routes/auth");
const profileRouter = require("../routes/profile");
const aiRouter = require("../routes/ai");
const aiProviderManager = require("../services/aiProviderManager");
const complaintsRouter = require("../routes/complaints");
const wardenRouter = require("../routes/warden");
const staffRouter = require("../routes/staff");
const notificationsRouter = require("../routes/notifications");
const { TENANT_IDS, resolveTenantId, isSameTenant, buildTenantFilter } = require("../utils/tenantUtils");
const { migrateTenantIds } = require("../scripts/migrateTenantIds");
const { REVIEWER_SPECS, generateStrongReviewerPassword, provisionPlayReviewers } = require("../scripts/provisionPlayReviewers");

// ---------------------------------------------------------------------------
// Real MongoDB query evaluator so route query objects ($or, $and, $regex, $in)
// are executed accurately against isolated in-memory stores.
// ---------------------------------------------------------------------------
function toComparable(val) {
  if (val && typeof val === "object" && val._id && !(val instanceof mongoose.Types.ObjectId)) {
    return val._id.toString();
  }
  if (val instanceof mongoose.Types.ObjectId) {
    return val.toString();
  }
  return val;
}

function getFieldValue(doc, keyPath) {
  const parts = keyPath.split(".");
  let cur = doc;
  for (const part of parts) {
    if (cur == null) return undefined;
    cur = cur[part];
  }
  return cur;
}

function matchesCondition(docValue, cond) {
  if (cond && typeof cond === "object" && !(cond instanceof Date) && !(cond instanceof RegExp) && !(cond instanceof mongoose.Types.ObjectId)) {
    if (Object.prototype.hasOwnProperty.call(cond, "$exists")) {
      const exists = docValue !== undefined;
      if (Boolean(cond.$exists) !== exists) return false;
    }
    if (Object.prototype.hasOwnProperty.call(cond, "$in")) {
      const list = cond.$in.map(toComparable);
      const cmp = toComparable(docValue);
      // In MongoDB, matching against null also matches undefined/missing fields
      if (!list.includes(cmp) && !(docValue === undefined && list.includes(null))) return false;
    }
    if (Object.prototype.hasOwnProperty.call(cond, "$nin")) {
      const list = cond.$nin.map(toComparable);
      const cmp = toComparable(docValue);
      if (list.includes(cmp) || (docValue === undefined && list.includes(null))) return false;
    }
    if (Object.prototype.hasOwnProperty.call(cond, "$ne")) {
      const target = toComparable(cond.$ne);
      const cmp = toComparable(docValue);
      if (cmp === target || (docValue === undefined && target === null)) return false;
    }
    if (Object.prototype.hasOwnProperty.call(cond, "$gte")) {
      if (docValue == null || new Date(docValue).getTime() < new Date(cond.$gte).getTime()) return false;
    }
    if (Object.prototype.hasOwnProperty.call(cond, "$lt")) {
      if (docValue == null || new Date(docValue).getTime() >= new Date(cond.$lt).getTime()) return false;
    }
    if (Object.prototype.hasOwnProperty.call(cond, "$regex")) {
      const rx = cond.$regex instanceof RegExp ? cond.$regex : new RegExp(cond.$regex, cond.$options || "");
      if (typeof docValue !== "string" || !rx.test(docValue)) return false;
    }
    const operators = ["$exists", "$in", "$nin", "$ne", "$gte", "$lt", "$regex", "$options"];
    const hasOp = Object.keys(cond).some((k) => operators.includes(k));
    if (hasOp) return true;
  }

  if (cond instanceof RegExp) {
    return typeof docValue === "string" && cond.test(docValue);
  }
  return toComparable(docValue) === toComparable(cond);
}

function matchesMongoFilter(doc, filter = {}) {
  for (const [k, v] of Object.entries(filter)) {
    if (k === "$and") {
      if (!Array.isArray(v) || !v.every((sub) => matchesMongoFilter(doc, sub))) return false;
    } else if (k === "$or") {
      if (!Array.isArray(v) || !v.some((sub) => matchesMongoFilter(doc, sub))) return false;
    } else {
      const docVal = getFieldValue(doc, k);
      if (!matchesCondition(docVal, v)) return false;
    }
  }
  return true;
}

function makeQueryChain(initialValue, usersStore, onResolveTransform = null) {
  let value = initialValue;
  const populateSpecs = [];

  const chain = {
    _selectExpr: null,
    _sortSpec: null,
    _limitCount: null,
    select(expr) {
      chain._selectExpr = expr;
      return chain;
    },
    lean() {
      return chain;
    },
    sort(spec) {
      chain._sortSpec = spec;
      return chain;
    },
    limit(n) {
      chain._limitCount = n;
      return chain;
    },
    populate(spec) {
      populateSpecs.push(spec);
      return chain;
    },
    async distinct(field) {
      const list = Array.isArray(value) ? value : (value ? [value] : []);
      const seen = new Set();
      const out = [];
      for (const item of list) {
        const raw = item[field];
        const key = toComparable(raw);
        if (raw !== undefined && !seen.has(key)) {
          seen.add(key);
          out.push(raw);
        }
      }
      return out;
    },
    then(resolve, reject) {
      return Promise.resolve().then(() => {
        let out = value;
        if (Array.isArray(out)) {
          out = [...out];
          if (chain._sortSpec) {
            const [[sortField, dir]] = Object.entries(chain._sortSpec);
            out.sort((a, b) => {
              const av = new Date(a[sortField] || 0).getTime();
              const bv = new Date(b[sortField] || 0).getTime();
              return dir >= 0 ? av - bv : bv - av;
            });
          }
          if (typeof chain._limitCount === "number") {
            out = out.slice(0, chain._limitCount);
          }
        }
        if (populateSpecs.length > 0 && out) {
          const targets = Array.isArray(out) ? out : [out];
          out = targets.map((doc) => {
            const copy = wrapDoc(doc, doc._collectionRef);
            for (const spec of populateSpecs) {
              if (spec.path === "student" && doc.student) {
                const u = usersStore.find((usr) => usr._id.toString() === toComparable(doc.student));
                copy.student = u ? { ...u } : doc.student;
              } else if (spec.path === "assignedStaff" && doc.assignedStaff) {
                const u = usersStore.find((usr) => usr._id.toString() === toComparable(doc.assignedStaff));
                copy.assignedStaff = u ? { ...u } : doc.assignedStaff;
              } else if (spec.path === "timeline.updatedBy" && Array.isArray(doc.timeline)) {
                copy.timeline = doc.timeline.map((t) => {
                  const uid = toComparable(t.updatedBy);
                  const u = uid ? usersStore.find((usr) => usr._id.toString() === uid) : null;
                  return { ...t, updatedBy: u ? { _id: u._id, name: u.name, role: u.role } : t.updatedBy };
                });
              }
            }
            return copy;
          });
          if (!Array.isArray(value)) {
            out = out[0];
          }
        }
        if (onResolveTransform) {
          out = onResolveTransform(out);
        }
        return out;
      }).then(resolve, reject);
    },
    catch(reject) {
      return chain.then(undefined, reject);
    }
  };
  return chain;
}

function wrapDoc(raw, store) {
  const doc = { ...raw };
  Object.defineProperty(doc, "_collectionRef", { value: store, enumerable: false });
  doc.save = async function () {
    const idx = store.findIndex((item) => item._id.toString() === doc._id.toString());
    const cleanToStore = { ...doc };
    delete cleanToStore.save;
    delete cleanToStore.populate;
    delete cleanToStore.toObject;
    // Normalize populated refs back to ObjectIds if saved
    if (cleanToStore.student && cleanToStore.student._id) {
      cleanToStore.student = cleanToStore.student._id;
    }
    if (cleanToStore.assignedStaff && cleanToStore.assignedStaff._id) {
      cleanToStore.assignedStaff = cleanToStore.assignedStaff._id;
    }
    if (Array.isArray(cleanToStore.timeline)) {
      cleanToStore.timeline = cleanToStore.timeline.map((t) => ({
        _id: t._id || new mongoose.Types.ObjectId(),
        status: t.status,
        note: t.note || "",
        updatedBy: t.updatedBy && t.updatedBy._id ? t.updatedBy._id : t.updatedBy,
        createdAt: t.createdAt || new Date()
      }));
    }
    cleanToStore.updatedAt = new Date();
    Object.assign(raw, cleanToStore);
    Object.assign(doc, raw);
    if (idx === -1) store.push(raw);
    return doc;
  };
  doc.populate = async function (spec) {
    const wrapped = makeQueryChain(doc, [], null);
    if (spec && spec.path === "timeline.updatedBy" && Array.isArray(doc.timeline)) {
      const storeRef = global.__TEST_USERS_STORE || [];
      doc.timeline = doc.timeline.map((t) => {
        const uid = toComparable(t.updatedBy);
        const u = uid ? storeRef.find((usr) => usr._id.toString() === uid) : null;
        return { ...t, updatedBy: u ? { name: u.name, role: u.role } : t.updatedBy };
      });
    }
    return doc;
  };
  doc.toObject = function () {
    const copy = { ...doc };
    delete copy.save;
    delete copy.populate;
    delete copy.toObject;
    return copy;
  };
  return doc;
}

function createSandboxHarness() {
  const usersStore = [];
  const complaintsStore = [];
  const notificationsStore = [];
  global.__TEST_USERS_STORE = usersStore;

  const orig = {
    UserFindById: User.findById,
    UserFindOne: User.findOne,
    UserFind: User.find,
    UserCreate: User.create,
    ComplaintFindById: Complaint.findById,
    ComplaintFindOne: Complaint.findOne,
    ComplaintFind: Complaint.find,
    ComplaintCount: Complaint.countDocuments,
    ComplaintCreate: Complaint.create,
    ComplaintFindOneAndUpdate: Complaint.findOneAndUpdate,
    NotifFind: Notification.find,
    NotifFindOne: Notification.findOne,
    NotifCount: Notification.countDocuments,
    NotifCreate: Notification.create,
    NotifUpdateMany: Notification.updateMany,
    AiAnalyze: aiProviderManager.analyzeComplaint
  };

  let ticketCounter = 1000;

  User.findById = (id) => {
    const found = usersStore.find((u) => u._id.toString() === toComparable(id));
    return makeQueryChain(found ? wrapDoc(found, usersStore) : null, usersStore);
  };
  User.findOne = (filter = {}) => {
    const found = usersStore.find((u) => matchesMongoFilter(u, filter));
    return makeQueryChain(found ? wrapDoc(found, usersStore) : null, usersStore);
  };
  User.find = (filter = {}) => {
    const list = usersStore.filter((u) => matchesMongoFilter(u, filter)).map((u) => wrapDoc(u, usersStore));
    return makeQueryChain(list, usersStore);
  };
  User.create = async (doc) => {
    const stored = { _id: new mongoose.Types.ObjectId(), createdAt: new Date(), updatedAt: new Date(), ...doc };
    usersStore.push(stored);
    return wrapDoc(stored, usersStore);
  };

  Complaint.findById = (id) => {
    const found = complaintsStore.find((c) => c._id.toString() === toComparable(id));
    return makeQueryChain(found ? wrapDoc(found, complaintsStore) : null, usersStore);
  };
  Complaint.findOne = (filter = {}) => {
    const found = complaintsStore.find((c) => matchesMongoFilter(c, filter));
    return makeQueryChain(found ? wrapDoc(found, complaintsStore) : null, usersStore);
  };
  Complaint.find = (filter = {}) => {
    const list = complaintsStore.filter((c) => matchesMongoFilter(c, filter)).map((c) => wrapDoc(c, complaintsStore));
    return makeQueryChain(list, usersStore);
  };
  Complaint.countDocuments = async (filter = {}) => {
    return complaintsStore.filter((c) => matchesMongoFilter(c, filter)).length;
  };
  Complaint.create = async (doc) => {
    if (doc.clientRequestId && complaintsStore.some((c) => c.clientRequestId === doc.clientRequestId)) {
      const err = new Error("E11000 duplicate key error");
      err.code = 11000;
      throw err;
    }
    const stored = {
      _id: new mongoose.Types.ObjectId(),
      ticketId: doc.ticketId || `HC-${++ticketCounter}`,
      aiStatus: "not_started",
      aiSummary: "",
      aiError: "",
      aiProvider: "",
      createdAt: new Date(),
      updatedAt: new Date(),
      timeline: [],
      ...doc
    };
    complaintsStore.push(stored);
    return wrapDoc(stored, complaintsStore);
  };
  Complaint.findOneAndUpdate = async (filter, update) => {
    const found = complaintsStore.find((c) => matchesMongoFilter(c, filter));
    if (!found) return null;
    if (update && update.$set) {
      Object.assign(found, update.$set);
      found.updatedAt = new Date();
    }
    return wrapDoc(found, complaintsStore);
  };

  Notification.find = (filter = {}) => {
    const list = notificationsStore.filter((n) => matchesMongoFilter(n, filter)).map((n) => wrapDoc(n, notificationsStore));
    return makeQueryChain(list, usersStore);
  };
  Notification.findOne = (filter = {}) => {
    const found = notificationsStore.find((n) => matchesMongoFilter(n, filter));
    return makeQueryChain(found ? wrapDoc(found, notificationsStore) : null, usersStore);
  };
  Notification.countDocuments = async (filter = {}) => {
    return notificationsStore.filter((n) => matchesMongoFilter(n, filter)).length;
  };
  Notification.create = async (doc) => {
    const stored = { _id: new mongoose.Types.ObjectId(), isRead: false, createdAt: new Date(), updatedAt: new Date(), ...doc };
    notificationsStore.push(stored);
    return wrapDoc(stored, notificationsStore);
  };
  Notification.updateMany = async (filter = {}, update = {}) => {
    let modifiedCount = 0;
    for (const n of notificationsStore) {
      if (matchesMongoFilter(n, filter)) {
        if (update.$set) Object.assign(n, update.$set);
        modifiedCount++;
      }
    }
    return { modifiedCount };
  };

  aiProviderManager.analyzeComplaint = async () => ({
    success: true,
    provider: "gemini",
    failedOver: false,
    analysis: {
      category: "plumbing",
      priority: "high",
      summary: "Mocked AI summary for isolated security suite"
    }
  });

  function restore() {
    User.findById = orig.UserFindById;
    User.findOne = orig.UserFindOne;
    User.find = orig.UserFind;
    User.create = orig.UserCreate;
    Complaint.findById = orig.ComplaintFindById;
    Complaint.findOne = orig.ComplaintFindOne;
    Complaint.find = orig.ComplaintFind;
    Complaint.countDocuments = orig.ComplaintCount;
    Complaint.create = orig.ComplaintCreate;
    Complaint.findOneAndUpdate = orig.ComplaintFindOneAndUpdate;
    Notification.find = orig.NotifFind;
    Notification.findOne = orig.NotifFindOne;
    Notification.countDocuments = orig.NotifCount;
    Notification.create = orig.NotifCreate;
    Notification.updateMany = orig.NotifUpdateMany;
    aiProviderManager.analyzeComplaint = orig.AiAnalyze;
    delete global.__TEST_USERS_STORE;
  }

  return { usersStore, complaintsStore, notificationsStore, restore };
}

function createMockRes() {
  const res = {
    statusCode: 200,
    body: null,
    status(code) {
      res.statusCode = code;
      return res;
    },
    json(payload) {
      res.body = payload;
      return res;
    }
  };
  return res;
}

/**
 * Executes the full Express middleware chain registered on a router route (including auth + requireRole + handler).
 */
async function invokeRouterEndpoint(router, method, routePath, { token = null, body = {}, params = {}, query = {} } = {}) {
  const layer = router.stack.find(
    (s) => s.route && s.route.path === routePath && s.route.methods && s.route.methods[method.toLowerCase()]
  );
  if (!layer) {
    throw new Error(`Route not found: ${method.toUpperCase()} ${routePath}`);
  }

  const req = {
    method: method.toUpperCase(),
    headers: token ? { authorization: `Bearer ${token}` } : {},
    body,
    params,
    query,
    get(headerName) {
      return req.headers[String(headerName).toLowerCase()];
    }
  };
  const res = createMockRes();

  const handlers = layer.route.stack.map((s) => s.handle);
  let idx = 0;
  let stopped = false;

  // Intercept res.json so we know response completed even if handler returns synchronously
  const origJson = res.json.bind(res);
  res.json = (payload) => {
    stopped = true;
    return origJson(payload);
  };

  while (idx < handlers.length && !stopped) {
    const fn = handlers[idx++];
    let nextCalled = false;
    await fn(req, res, () => {
      nextCalled = true;
    });
    if (!nextCalled || stopped) {
      break;
    }
  }

  return { status: res.statusCode, body: res.body, req };
}

async function loginAs(email, password, portal) {
  const r = await invokeRouterEndpoint(authRouter, "post", "/login", {
    body: { email, password, portal }
  });
  return r;
}

async function runSecuritySuite() {
  console.log("==================================================");
  console.log("   HostelCare Multi-Tenant Security Test Suite    ");
  console.log("==================================================\n");

  const harness = createSandboxHarness();
  let passed = 0;
  let failed = 0;

  async function test(name, fn) {
    try {
      await fn();
      console.log(`PASS: ${name}`);
      passed++;
    } catch (err) {
      console.error(`FAIL: ${name}`);
      console.error(`   -> ${err.stack || err.message}`);
      failed++;
    }
  }

  try {
    const pwdHash = await bcrypt.hash("StrongTestPass!2026", 10);

    // Seed isolated PRODUCTION users (including legacy missing-tenantId production user + Chief Warden)
    const prodStudent = await User.create({
      // Deliberately omit tenantId to verify legacy "production" compatibility!
      name: "Prod Student BH1",
      studentId: "PROD-STU-001",
      email: "prod.student@gmail.com",
      password: pwdHash,
      role: "student",
      hostelName: "BH-1",
      hostelBlock: "A",
      roomNumber: "203",
      isActive: true
    });
    delete harness.usersStore[0].tenantId; // Simulate pre-migration legacy production user

    const prodChiefWarden = await User.create({
      tenantId: TENANT_IDS.PRODUCTION,
      name: "Chief Warden",
      wardenId: "WRD-0001",
      email: "warden@hostelcare.com",
      password: pwdHash,
      role: "warden",
      hostelName: "BH1",
      hostelBlock: "B",
      isChiefWarden: true,
      isActive: true
    });

    const prodBh1Warden = await User.create({
      tenantId: TENANT_IDS.PRODUCTION,
      name: "BH1 Block A Warden",
      wardenId: "WRD-0002",
      email: "warden.bh1a@hostelcare.com",
      password: pwdHash,
      role: "warden",
      hostelName: "BH-1",
      hostelBlock: "A",
      isChiefWarden: false,
      isActive: true
    });

    const prodStaffBh1A = await User.create({
      tenantId: TENANT_IDS.PRODUCTION,
      name: "Prod Staff BH1-A",
      staffId: "STF-1001",
      department: "Plumbing",
      email: "prod.staff@hostelcare.com",
      phone: "9999999991",
      password: pwdHash,
      role: "staff",
      hostelName: "BH-1",
      hostelBlock: "A",
      isActive: true
    });

    const prodStaffNoHostel = await User.create({
      tenantId: TENANT_IDS.PRODUCTION,
      name: "Staff Missing Hostel",
      staffId: "STF-1099",
      department: "Electrical",
      email: "nohostel.staff@hostelcare.com",
      password: pwdHash,
      role: "staff",
      hostelName: "",
      hostelBlock: "",
      isActive: true
    });

    const prodOtherStaff = await User.create({
      tenantId: TENANT_IDS.PRODUCTION,
      name: "Other Prod Staff",
      staffId: "STF-1002",
      department: "Electrical",
      email: "prod.staff2@hostelcare.com",
      password: pwdHash,
      role: "staff",
      hostelName: "BH-2",
      hostelBlock: "A",
      isActive: true
    });

    // Seed isolated PLAY_DEMO users (using same specs as reviewer script)
    const demoStudent = await User.create({
      ...REVIEWER_SPECS.student,
      password: pwdHash
    });
    const demoWarden = await User.create({
      ...REVIEWER_SPECS.warden,
      password: pwdHash
    });
    const demoStaff = await User.create({
      ...REVIEWER_SPECS.staff,
      password: pwdHash
    });

    // Seed isolated complaints: legacy missing-tenant prod complaint, GH-1 prod complaint, and play_demo complaint
    const prodComplaintBh1 = await Complaint.create({
      student: prodStudent._id,
      title: "Prod BH1 Burst Pipe",
      description: "Production private complaint with phone/room details",
      category: "plumbing",
      priority: "high",
      hostelName: "BH-1",
      hostelBlock: "A",
      roomNumber: "203",
      photoUrl: "data:image/png;base64,PRODDATA",
      aiSummary: "Existing prod AI summary",
      aiStatus: "completed",
      status: "assigned",
      assignedStaff: prodStaffBh1A._id,
      timeline: [{ status: "submitted", note: "Prod submitted", updatedBy: prodStudent._id }]
    });
    delete harness.complaintsStore[0].tenantId; // Pre-migration legacy complaint

    const prodComplaintGh1 = await Complaint.create({
      tenantId: TENANT_IDS.PRODUCTION,
      student: prodStudent._id,
      title: "Prod GH1 Unassigned",
      description: "Foreign hostel production complaint",
      category: "electrical",
      priority: "medium",
      hostelName: "GH-1",
      hostelBlock: "C",
      roomNumber: "305",
      status: "submitted",
      timeline: [{ status: "submitted", note: "Submitted", updatedBy: prodStudent._id }]
    });

    const demoComplaint = await Complaint.create({
      tenantId: TENANT_IDS.PLAY_DEMO,
      student: demoStudent._id,
      title: "Demo Pipe Leak",
      description: "Synthetic demo complaint in Play-Demo",
      category: "plumbing",
      priority: "medium",
      hostelName: "Play-Demo",
      hostelBlock: "A",
      roomNumber: "101",
      status: "submitted",
      timeline: [{ status: "submitted", note: "Demo submitted", updatedBy: demoStudent._id }]
    });

    // Authenticate all actors via real login endpoint (JWT contains tenantId)
    const prodStuLogin = await loginAs(prodStudent.email, "StrongTestPass!2026", "student");
    const prodChiefLogin = await loginAs(prodChiefWarden.email, "StrongTestPass!2026", "warden");
    const prodBh1WardenLogin = await loginAs(prodBh1Warden.email, "StrongTestPass!2026", "warden");
    const prodStaffLogin = await loginAs(prodStaffBh1A.email, "StrongTestPass!2026", "staff");
    const prodOtherStaffLogin = await loginAs(prodOtherStaff.email, "StrongTestPass!2026", "staff");
    const demoStuLogin = await loginAs(demoStudent.email, "StrongTestPass!2026", "student");
    const demoWrdLogin = await loginAs(demoWarden.email, "StrongTestPass!2026", "warden");
    const demoStfLogin = await loginAs(demoStaff.email, "StrongTestPass!2026", "staff");

    // 18. Existing JWT authentication & tenant claim binding
    await test("18. JWT login returns tenantId, verifies Bearer token via DB, and blocks inactive/forged tokens", async () => {
      assert.strictEqual(prodStuLogin.status, 200);
      assert.strictEqual(prodStuLogin.body.user.tenantId, "production");
      assert.strictEqual(demoStuLogin.status, 200);
      assert.strictEqual(demoStuLogin.body.user.tenantId, "play_demo");

      const decodedDemo = jwt.verify(demoStuLogin.body.token, process.env.JWT_SECRET);
      assert.strictEqual(decodedDemo.tenantId, "play_demo");
      assert.strictEqual(decodedDemo.role, "student");

      // Forged JWT claiming production tenantId for a play_demo user must be rejected 401
      const forgedToken = jwt.sign(
        { userId: demoWarden._id.toString(), role: "warden", tenantId: "production" },
        process.env.JWT_SECRET,
        { expiresIn: "1h" }
      );
      const forgedRes = await invokeRouterEndpoint(wardenRouter, "get", "/dashboard", { token: forgedToken });
      assert.strictEqual(forgedRes.status, 401);

      // Deactivated user's existing JWT is rejected cleanly (403)
      const inactiveUser = await User.create({
        tenantId: TENANT_IDS.PLAY_DEMO,
        name: "Disabled Demo User",
        email: "disabled.demo@gmail.com",
        studentId: "HC-DISABLED",
        hostelName: "Play-Demo",
        hostelBlock: "A",
        roomNumber: "999",
        password: pwdHash,
        role: "student",
        isActive: false
      });
      const staleJwt = jwt.sign({ userId: inactiveUser._id.toString(), role: "student", tenantId: "play_demo" }, process.env.JWT_SECRET);
      const inactiveRes = await invokeRouterEndpoint(complaintsRouter, "get", "/", { token: staleJwt });
      assert.strictEqual(inactiveRes.status, 403);
    });

    // 1. Production Student cannot access demo complaints
    await test("1. Production Student cannot access or withdraw Play Demo complaints", async () => {
      const listRes = await invokeRouterEndpoint(complaintsRouter, "get", "/", { token: prodStuLogin.body.token });
      assert.strictEqual(listRes.status, 200);
      assert(listRes.body.complaints.every((c) => c._id.toString() !== demoComplaint._id.toString()));

      const detailRes = await invokeRouterEndpoint(complaintsRouter, "get", "/:id", {
        token: prodStuLogin.body.token,
        params: { id: demoComplaint._id.toString() }
      });
      assert.strictEqual(detailRes.status, 403);

      const withdrawRes = await invokeRouterEndpoint(complaintsRouter, "patch", "/:id/withdraw", {
        token: prodStuLogin.body.token,
        params: { id: demoComplaint._id.toString() },
        body: { reason: "malicious" }
      });
      assert.strictEqual(withdrawRes.status, 403);
    });

    // 2. Demo Student cannot access production complaints
    await test("2. Demo Student cannot access or withdraw Production complaints", async () => {
      const listRes = await invokeRouterEndpoint(complaintsRouter, "get", "/", { token: demoStuLogin.body.token });
      assert.strictEqual(listRes.status, 200);
      assert.strictEqual(listRes.body.complaints.length, 1);
      assert.strictEqual(listRes.body.complaints[0]._id.toString(), demoComplaint._id.toString());

      const detailRes = await invokeRouterEndpoint(complaintsRouter, "get", "/:id", {
        token: demoStuLogin.body.token,
        params: { id: prodComplaintBh1._id.toString() }
      });
      assert.strictEqual(detailRes.status, 403);
    });

    // 3. Demo Warden cannot access production complaints (and Prod Chief Warden cannot access demo complaints)
    await test("3. Demo Warden cannot access production complaints; Prod Chief Warden stays confined to production tenant", async () => {
      const demoDash = await invokeRouterEndpoint(wardenRouter, "get", "/dashboard", { token: demoWrdLogin.body.token });
      assert.strictEqual(demoDash.status, 200);
      assert.strictEqual(demoDash.body.stats.total, 1);
      assert.strictEqual(demoDash.body.recentComplaints[0].id, demoComplaint._id.toString());

      const filterEscape = await invokeRouterEndpoint(wardenRouter, "get", "/complaints", {
        token: demoWrdLogin.body.token,
        query: { hostelName: "BH-1" }
      });
      assert.strictEqual(filterEscape.status, 403);

      const prodDetailAttempt = await invokeRouterEndpoint(wardenRouter, "get", "/complaints/:id", {
        token: demoWrdLogin.body.token,
        params: { id: prodComplaintBh1._id.toString() }
      });
      assert.strictEqual(prodDetailAttempt.status, 403);

      const prodStatusAttempt = await invokeRouterEndpoint(wardenRouter, "patch", "/complaints/:id/status", {
        token: demoWrdLogin.body.token,
        params: { id: prodComplaintBh1._id.toString() },
        body: { status: "resolved" }
      });
      assert.strictEqual(prodStatusAttempt.status, 403);

      // Even Chief Warden of production cannot access play_demo complaint!
      const chiefCrossTenant = await invokeRouterEndpoint(wardenRouter, "get", "/complaints/:id", {
        token: prodChiefLogin.body.token,
        params: { id: demoComplaint._id.toString() }
      });
      assert.strictEqual(chiefCrossTenant.status, 403);

      const chiefDash = await invokeRouterEndpoint(wardenRouter, "get", "/dashboard", { token: prodChiefLogin.body.token });
      assert.strictEqual(chiefDash.status, 200);
      assert(chiefDash.body.recentComplaints.every((c) => c.id !== demoComplaint._id.toString()));
    });

    // 4. Demo Warden cannot list production Staff (and missing-hostel bypass is fixed)
    await test("4. Demo Warden cannot list or inspect production Staff; scoped Warden cannot bypass missing hostelName", async () => {
      const staffList = await invokeRouterEndpoint(wardenRouter, "get", "/staff", { token: demoWrdLogin.body.token });
      assert.strictEqual(staffList.status, 200);
      assert.strictEqual(staffList.body.staff.length, 1);
      assert.strictEqual(staffList.body.staff[0].id, demoStaff._id.toString());

      const crossHostelQuery = await invokeRouterEndpoint(wardenRouter, "get", "/staff", {
        token: demoWrdLogin.body.token,
        query: { hostelName: "BH-1" }
      });
      assert.strictEqual(crossHostelQuery.status, 403);

      const getProdStaffDetail = await invokeRouterEndpoint(wardenRouter, "get", "/staff/:id", {
        token: demoWrdLogin.body.token,
        params: { id: prodStaffBh1A._id.toString() }
      });
      assert.strictEqual(getProdStaffDetail.status, 403);

      // Prod BH1 Block A Warden also must NOT see or edit staff with blank hostelName (falsy bypass closed!)
      const noHostelBypass = await invokeRouterEndpoint(wardenRouter, "get", "/staff/:id", {
        token: prodBh1WardenLogin.body.token,
        params: { id: prodStaffNoHostel._id.toString() }
      });
      assert.strictEqual(noHostelBypass.status, 403);
    });

    // 5. Demo Warden cannot assign, edit, or deactivate production Staff
    await test("5. Demo Warden cannot assign, edit, or toggle status of production Staff", async () => {
      const assignProdStaff = await invokeRouterEndpoint(wardenRouter, "post", "/complaints/:id/assign", {
        token: demoWrdLogin.body.token,
        params: { id: demoComplaint._id.toString() },
        body: { staffId: prodStaffBh1A._id.toString(), instructions: "Cross-tenant" }
      });
      assert.strictEqual(assignProdStaff.status, 403);

      const editProdStaff = await invokeRouterEndpoint(wardenRouter, "put", "/staff/:id", {
        token: demoWrdLogin.body.token,
        params: { id: prodStaffBh1A._id.toString() },
        body: { name: "Hijacked" }
      });
      assert.strictEqual(editProdStaff.status, 403);

      const toggleProdStaff = await invokeRouterEndpoint(wardenRouter, "patch", "/staff/:id/status", {
        token: demoWrdLogin.body.token,
        params: { id: prodStaffBh1A._id.toString() },
        body: { isActive: false }
      });
      assert.strictEqual(toggleProdStaff.status, 403);

      // Cannot assign missing-hostel staff either as non-chief warden
      const assignBlankHostel = await invokeRouterEndpoint(wardenRouter, "post", "/complaints/:id/assign", {
        token: prodBh1WardenLogin.body.token,
        params: { id: prodComplaintBh1._id.toString() },
        body: { staffId: prodStaffNoHostel._id.toString() }
      });
      assert.strictEqual(assignBlankHostel.status, 403);
    });

    // 6. Demo Warden cannot change their own hostel scope
    await test("6. Demo Warden cannot change hostelName/hostelBlock via PUT /api/profile or PUT /api/warden/profile", async () => {
      const res1 = await invokeRouterEndpoint(profileRouter, "put", "/", {
        token: demoWrdLogin.body.token,
        body: { name: demoWarden.name, email: demoWarden.email, hostelName: "BH-1", hostelBlock: "all" }
      });
      assert.strictEqual(res1.status, 403);

      const res2 = await invokeRouterEndpoint(wardenRouter, "put", "/profile", {
        token: demoWrdLogin.body.token,
        body: { name: "Demo Warden", hostelName: "BH-1" }
      });
      assert.strictEqual(res2.status, 403);

      assert.strictEqual(demoWarden.hostelName, "Play-Demo");
      assert.strictEqual(demoWarden.tenantId, "play_demo");
    });

    // 7 & 8. Staff cannot access unassigned complaints or another tenant's complaints
    await test("7 & 8. Staff cannot access/modify unassigned tasks or tasks belonging to another tenant", async () => {
      // Other prod staff (unassigned to prodComplaintBh1) rejected
      const unassignedDetail = await invokeRouterEndpoint(staffRouter, "get", "/tasks/:id", {
        token: prodOtherStaffLogin.body.token,
        params: { id: prodComplaintBh1._id.toString() }
      });
      assert.strictEqual(unassignedDetail.status, 403);

      // Demo staff on prod complaint rejected
      const crossTenantDetail = await invokeRouterEndpoint(staffRouter, "get", "/tasks/:id", {
        token: demoStfLogin.body.token,
        params: { id: prodComplaintBh1._id.toString() }
      });
      assert.strictEqual(crossTenantDetail.status, 403);

      const crossTenantPatch = await invokeRouterEndpoint(staffRouter, "patch", "/tasks/:id/status", {
        token: demoStfLogin.body.token,
        params: { id: prodComplaintBh1._id.toString() },
        body: { status: "in_progress" }
      });
      assert.strictEqual(crossTenantPatch.status, 403);

      const crossTenantComplete = await invokeRouterEndpoint(staffRouter, "post", "/tasks/:id/complete", {
        token: demoStfLogin.body.token,
        params: { id: prodComplaintBh1._id.toString() },
        body: { completionNotes: "Tamper" }
      });
      assert.strictEqual(crossTenantComplete.status, 403);

      const listDemoTasks = await invokeRouterEndpoint(staffRouter, "get", "/tasks", { token: demoStfLogin.body.token });
      assert.strictEqual(listDemoTasks.status, 200);
      assert.strictEqual(listDemoTasks.body.tasks.length, 0);
    });

    // 9 & 10. AI authorization for Staff & Warden (same-tenant & cross-tenant)
    await test("9 & 10. AI complaint analysis rejects unauthorized Staff/Warden and permits authorized owner/warden/assigned staff", async () => {
      // Unassigned prod staff on prod complaint -> 403
      const r1 = await invokeRouterEndpoint(aiRouter, "post", "/analyze-complaint", {
        token: prodOtherStaffLogin.body.token,
        body: { complaintId: prodComplaintBh1._id.toString() }
      });
      assert.strictEqual(r1.status, 403);
      assert.strictEqual(r1.body.complaint, undefined);

      // Demo staff on prod complaint -> 403
      const r2 = await invokeRouterEndpoint(aiRouter, "post", "/analyze-complaint", {
        token: demoStfLogin.body.token,
        body: { complaintId: prodComplaintBh1._id.toString() }
      });
      assert.strictEqual(r2.status, 403);

      // Demo warden on prod complaint -> 403
      const r3 = await invokeRouterEndpoint(aiRouter, "post", "/analyze-complaint", {
        token: demoWrdLogin.body.token,
        body: { complaintId: prodComplaintBh1._id.toString() }
      });
      assert.strictEqual(r3.status, 403);

      // Prod BH-1 Warden on GH-1 prod complaint -> 403
      const r4 = await invokeRouterEndpoint(aiRouter, "post", "/analyze-complaint", {
        token: prodBh1WardenLogin.body.token,
        body: { complaintId: prodComplaintGh1._id.toString() }
      });
      assert.strictEqual(r4.status, 403);

      // Prod Chief Warden attempting AI on demo complaint -> 403
      const r5 = await invokeRouterEndpoint(aiRouter, "post", "/analyze-complaint", {
        token: prodChiefLogin.body.token,
        body: { complaintId: demoComplaint._id.toString() }
      });
      assert.strictEqual(r5.status, 403);

      // Authorized assigned staff on prod complaint -> 200 (cached)
      const r6 = await invokeRouterEndpoint(aiRouter, "post", "/analyze-complaint", {
        token: prodStaffLogin.body.token,
        body: { complaintId: prodComplaintBh1._id.toString() }
      });
      assert.strictEqual(r6.status, 200);
      assert.strictEqual(r6.body.cached, true);

      // Authorized Demo Warden analyzing demoComplaint -> 200 and updates AI summary
      const r7 = await invokeRouterEndpoint(aiRouter, "post", "/analyze-complaint", {
        token: demoWrdLogin.body.token,
        body: { complaintId: demoComplaint._id.toString() }
      });
      assert.strictEqual(r7.status, 200);
      assert.strictEqual(r7.body.complaint.aiSummary, "Mocked AI summary for isolated security suite");
    });

    // 11, 12 & 17. Tenant-scoped notifications & full complaint timeline flow
    await test("11, 12 & 17. Demo notifications never reach Production Chief Warden; timeline & prod notifications preserve behavior", async () => {
      const notifCountBefore = harness.notificationsStore.length;

      // Demo student creates a new complaint in Play-Demo
      const demoCreate = await invokeRouterEndpoint(complaintsRouter, "post", "/", {
        token: demoStuLogin.body.token,
        body: {
          title: "Broken Chair",
          description: "Chair leg fractured",
          category: "furniture",
          hostelBlock: "A",
          roomNumber: "101"
        }
      });
      assert.strictEqual(demoCreate.status, 201);
      assert.strictEqual(demoCreate.body.complaint.tenantId, "play_demo");
      const newDemoCompId = demoCreate.body.complaint._id.toString();

      // Verify notifications created ONLY for demoStudent + demoWarden (NEVER prodChiefWarden!)
      const newNotifs = harness.notificationsStore.slice(notifCountBefore);
      assert(newNotifs.length >= 2);
      assert(newNotifs.every((n) => n.tenantId === "play_demo"));
      assert(newNotifs.every((n) => n.recipient.toString() !== prodChiefWarden._id.toString()));
      assert(newNotifs.some((n) => n.recipient.toString() === demoWarden._id.toString()));

      // Demo Warden assigns Demo Staff -> Staff updates in_progress -> completes
      const assignDemo = await invokeRouterEndpoint(wardenRouter, "post", "/complaints/:id/assign", {
        token: demoWrdLogin.body.token,
        params: { id: newDemoCompId },
        body: { staffId: demoStaff._id.toString(), instructions: "Repair leg" }
      });
      assert.strictEqual(assignDemo.status, 200);
      assert.strictEqual(assignDemo.body.status, "assigned");

      const startDemo = await invokeRouterEndpoint(staffRouter, "patch", "/tasks/:id/status", {
        token: demoStfLogin.body.token,
        params: { id: newDemoCompId },
        body: { status: "in_progress", workNotes: "Tightening frame" }
      });
      assert.strictEqual(startDemo.status, 200);

      const completeDemo = await invokeRouterEndpoint(staffRouter, "post", "/tasks/:id/complete", {
        token: demoStfLogin.body.token,
        params: { id: newDemoCompId },
        body: { completionNotes: "Fixed" }
      });
      assert.strictEqual(completeDemo.status, 200);
      assert.strictEqual(completeDemo.body.status, "under_review");
      assert.strictEqual(completeDemo.body.timeline.length, 4);
      assert.deepStrictEqual(
        completeDemo.body.timeline.map((t) => t.status),
        ["submitted", "assigned", "in_progress", "under_review"]
      );

      // Demo Student withdraws another unassigned demo complaint -> still never notifies prod Chief Warden
      const withdrawDemo = await invokeRouterEndpoint(complaintsRouter, "patch", "/:id/withdraw", {
        token: demoStuLogin.body.token,
        params: { id: demoComplaint._id.toString() },
        body: { reason: "Fixed" }
      });
      assert.strictEqual(withdrawDemo.status, 200);

      // Production Chief Warden notifications remain ZERO demo contamination!
      const chiefNotifs = await invokeRouterEndpoint(notificationsRouter, "get", "/", {
        token: prodChiefLogin.body.token
      });
      assert.strictEqual(chiefNotifs.status, 200);
      assert.strictEqual(chiefNotifs.body.notifications.length, 0);

      // Production complaint creation STILL notifies production Chief Warden + BH-1 Block A Warden!
      const prodCreate = await invokeRouterEndpoint(complaintsRouter, "post", "/", {
        token: prodStuLogin.body.token,
        body: {
          title: "Prod Room Fan Noise",
          description: "Ceiling fan bearings noisy",
          category: "electrical",
          hostelBlock: "A",
          roomNumber: "203"
        }
      });
      assert.strictEqual(prodCreate.status, 201);
      assert.strictEqual(prodCreate.body.complaint.tenantId, "production");

      const chiefNotifsAfterProd = await invokeRouterEndpoint(notificationsRouter, "get", "/", {
        token: prodChiefLogin.body.token
      });
      assert.strictEqual(chiefNotifsAfterProd.body.notifications.length, 1);
      assert(chiefNotifsAfterProd.body.notifications[0].title.includes("Prod Room Fan Noise"));
    });

    // 13, 14 & 15. Profile updates cannot elevate role, change tenantId, change isChiefWarden, or change hostel scope
    await test("13, 14 & 15. PUT /api/profile blocks role, tenantId, isChiefWarden, and scope escalation across all roles", async () => {
      const attempts = [
        { token: demoStuLogin.body.token, body: { name: "X", email: demoStudent.email, roomNumber: "101", role: "warden" } },
        { token: demoStuLogin.body.token, body: { name: "X", email: demoStudent.email, roomNumber: "101", tenantId: "production" } },
        { token: demoWrdLogin.body.token, body: { name: "X", email: demoWarden.email, isChiefWarden: true } },
        { token: demoWrdLogin.body.token, body: { name: "X", email: demoWarden.email, tenantId: "production" } },
        { token: demoStfLogin.body.token, body: { name: "X", email: demoStaff.email, role: "warden", hostelName: "BH-1" } },
        { token: prodStuLogin.body.token, body: { name: "X", email: prodStudent.email, roomNumber: "203", hostelBlock: "B" } },
        { token: prodStuLogin.body.token, body: { name: "X", email: prodStudent.email, roomNumber: "203", studentId: "ADMIN-ID" } }
      ];

      for (const a of attempts) {
        const res = await invokeRouterEndpoint(profileRouter, "put", "/", a);
        assert.strictEqual(res.status, 403, `Expected 403 for protected field payload ${JSON.stringify(a.body)}`);
      }

      // Public registration trying to override tenantId or isChiefWarden is also rejected 403
      const regOverride = await invokeRouterEndpoint(authRouter, "post", "/register", {
        body: {
          name: "Sneaky",
          studentId: "SNK-1",
          gender: "Male",
          email: "sneaky@gmail.com",
          phone: "9876543210",
          collegeName: "Univ",
          course: "CS",
          admissionYear: "2",
          hostelName: "BH-1",
          hostelBlock: "A",
          roomNumber: "101",
          password: "StrongPassword123!",
          confirmPassword: "StrongPassword123!",
          acceptedTerms: true,
          tenantId: "play_demo"
        }
      });
      assert.strictEqual(regOverride.status, 403);

      // Legitimate Student EditProfile preserving existing hostelName/hostelBlock still succeeds (Android compatible!)
      const legitUpdate = await invokeRouterEndpoint(profileRouter, "put", "/", {
        token: demoStuLogin.body.token,
        body: {
          name: "Demo Student Updated",
          email: demoStudent.email,
          hostelName: "Play-Demo",
          hostelBlock: "A",
          roomNumber: "102",
          phone: "+91 9000000199"
        }
      });
      assert.strictEqual(legitUpdate.status, 200);
      assert.strictEqual(legitUpdate.body.user.name, "Demo Student Updated");
      assert.strictEqual(legitUpdate.body.user.tenantId, "play_demo");
      assert.strictEqual(legitUpdate.body.user.hostelName, "Play-Demo");
    });

    // 16. Complaint idempotency within tenant and cross-tenant collision
    await test("16. Complaint idempotency replays cleanly within tenant and conflicts 409 across tenants", async () => {
      const idempKey = "play-demo-idemp-key-0001";
      const r1 = await invokeRouterEndpoint(complaintsRouter, "post", "/", {
        token: demoStuLogin.body.token,
        body: {
          title: "Idempotent Sink",
          description: "Leaking tap",
          category: "plumbing",
          hostelBlock: "A",
          roomNumber: "101",
          clientRequestId: idempKey
        }
      });
      assert.strictEqual(r1.status, 201);

      const r2 = await invokeRouterEndpoint(complaintsRouter, "post", "/", {
        token: demoStuLogin.body.token,
        body: {
          title: "Idempotent Sink",
          description: "Leaking tap",
          category: "plumbing",
          hostelBlock: "A",
          roomNumber: "101",
          clientRequestId: idempKey
        }
      });
      assert.strictEqual(r2.status, 200);
      assert.strictEqual(r2.body.idempotentReplay, true);
      assert.strictEqual(r2.body.complaint._id.toString(), r1.body.complaint._id.toString());

      // Cross-tenant collision on same key -> 409
      const rCross = await invokeRouterEndpoint(complaintsRouter, "post", "/", {
        token: prodStuLogin.body.token,
        body: {
          title: "Collision Attempt",
          description: "Should fail",
          category: "plumbing",
          hostelBlock: "A",
          roomNumber: "203",
          clientRequestId: idempKey
        }
      });
      assert.strictEqual(rCross.status, 409);
    });

    // 19. Part 1 Readiness Audit: All 7 Legacy & New JWT Compatibility Scenarios
    await test("19. JWT Compatibility: Legacy production JWT without tenantId works; forged/expired/demo-omitted/mismatched rejected", async () => {
      // (1) Legacy production JWT without tenantId: { userId, role }
      const legacyProdJwt = jwt.sign(
        { userId: prodStudent._id.toString(), role: "student" },
        process.env.JWT_SECRET,
        { expiresIn: "1h" }
      );
      const legacyProfRes = await invokeRouterEndpoint(profileRouter, "get", "/", { token: legacyProdJwt });
      assert.strictEqual(legacyProfRes.status, 200);
      assert.strictEqual(legacyProfRes.body.user.tenantId, "production");

      const legacyCompRes = await invokeRouterEndpoint(complaintsRouter, "get", "/", { token: legacyProdJwt });
      assert.strictEqual(legacyCompRes.status, 200);

      // Legacy-style JWT omitting tenantId for a play_demo user must be REJECTED (401)
      const legacyDemoOmittedJwt = jwt.sign(
        { userId: demoStudent._id.toString(), role: "student" },
        process.env.JWT_SECRET,
        { expiresIn: "1h" }
      );
      const legacyDemoRes = await invokeRouterEndpoint(complaintsRouter, "get", "/", { token: legacyDemoOmittedJwt });
      assert.strictEqual(legacyDemoRes.status, 401);

      // (4) JWT with mismatched role
      const mismatchedRoleJwt = jwt.sign(
        { userId: prodStudent._id.toString(), role: "warden", tenantId: "production" },
        process.env.JWT_SECRET,
        { expiresIn: "1h" }
      );
      const mismatchRoleRes = await invokeRouterEndpoint(wardenRouter, "get", "/dashboard", { token: mismatchedRoleJwt });
      assert.strictEqual(mismatchRoleRes.status, 401);

      // (5) JWT with mismatched or invalid tenantId
      for (const badTenant of ["play_demo", "staging", "", null]) {
        const badTenantJwt = jwt.sign(
          { userId: prodStudent._id.toString(), role: "student", tenantId: badTenant },
          process.env.JWT_SECRET,
          { expiresIn: "1h" }
        );
        const badTenantRes = await invokeRouterEndpoint(profileRouter, "get", "/", { token: badTenantJwt });
        assert.strictEqual(badTenantRes.status, 401, `Expected 401 for bad JWT tenantId=${String(badTenant)}`);
      }

      // (6) Expired JWT
      const expiredJwt = jwt.sign(
        { userId: prodStudent._id.toString(), role: "student", tenantId: "production" },
        process.env.JWT_SECRET,
        { expiresIn: -10 }
      );
      const expiredRes = await invokeRouterEndpoint(profileRouter, "get", "/", { token: expiredJwt });
      assert.strictEqual(expiredRes.status, 401);

      // (7) Deactivated account blocked on login AND AI draft flow
      const disabledStuLogin = await loginAs("disabled.demo@gmail.com", "StrongTestPass!2026", "student");
      assert.strictEqual(disabledStuLogin.status, 403);
      const disabledAiRes = await invokeRouterEndpoint(aiRouter, "post", "/analyze-complaint", {
        token: jwt.sign({ userId: harness.usersStore.find((u) => u.email === "disabled.demo@gmail.com")._id.toString(), role: "student", tenantId: "play_demo" }, process.env.JWT_SECRET),
        body: { title: "Tap Leak", description: "Water dripping constantly", category: "plumbing" }
      });
      assert.strictEqual(disabledAiRes.status, 403);
    });

    // 20. Part 3 Readiness Audit: Missing, Null, Empty, Invalid, Prod, and Demo tenantId Records
    await test("20. Record Compatibility: Missing/null/empty match production only; invalid tenantId is isolated from all roles", async () => {
      assert.strictEqual(resolveTenantId(undefined), "production");
      assert.strictEqual(resolveTenantId(null), "production");
      assert.strictEqual(resolveTenantId(""), "production");
      assert.strictEqual(resolveTenantId("   "), "production");
      assert.strictEqual(resolveTenantId("staging"), null);
      assert.strictEqual(resolveTenantId(123), null);
      assert.strictEqual(isSameTenant("staging", "production"), false);
      assert.strictEqual(isSameTenant("staging", "staging"), false);
      assert.strictEqual(isSameTenant("play_demo", undefined), false);
      assert.deepStrictEqual(buildTenantFilter("staging"), { tenantId: "__invalid_unmatchable_tenant__" });

      const compNull = await Complaint.create({
        student: prodStudent._id,
        title: "Legacy Null Tenant",
        description: "Legacy complaint with explicit null tenantId",
        category: "electrical",
        priority: "medium",
        hostelName: "BH-1",
        hostelBlock: "A",
        roomNumber: "203",
        status: "submitted",
        tenantId: null
      });
      const compEmpty = await Complaint.create({
        student: prodStudent._id,
        title: "Legacy Empty Tenant",
        description: "Legacy complaint with empty string tenantId",
        category: "cleaning",
        priority: "low",
        hostelName: "BH-1",
        hostelBlock: "A",
        roomNumber: "203",
        status: "submitted",
        tenantId: ""
      });
      const compInvalid = await Complaint.create({
        student: prodStudent._id,
        title: "Corrupt Invalid Tenant",
        description: "Record with invalid tenantId must be unreachable",
        category: "plumbing",
        priority: "high",
        hostelName: "BH-1",
        hostelBlock: "A",
        roomNumber: "203",
        status: "submitted",
        tenantId: "staging"
      });

      // Production Chief Warden & Student see null & empty legacy records, NEVER invalid or play_demo
      const prodList = await invokeRouterEndpoint(complaintsRouter, "get", "/", { token: prodStuLogin.body.token });
      const prodIds = prodList.body.complaints.map((c) => c._id.toString());
      assert(prodIds.includes(compNull._id.toString()));
      assert(prodIds.includes(compEmpty._id.toString()));
      assert(!prodIds.includes(compInvalid._id.toString()));

      const chiefList = await invokeRouterEndpoint(wardenRouter, "get", "/complaints", { token: prodChiefLogin.body.token });
      const chiefIds = chiefList.body.complaints.map((c) => c.id);
      assert(chiefIds.includes(compNull._id.toString()));
      assert(chiefIds.includes(compEmpty._id.toString()));
      assert(!chiefIds.includes(compInvalid._id.toString()));

      // Even Chief Warden & Student receive 403 on corrupt/invalid-tenant complaint ID lookup
      const chiefInvalidDetail = await invokeRouterEndpoint(wardenRouter, "get", "/complaints/:id", {
        token: prodChiefLogin.body.token,
        params: { id: compInvalid._id.toString() }
      });
      assert.strictEqual(chiefInvalidDetail.status, 403);

      const demoInvalidDetail = await invokeRouterEndpoint(wardenRouter, "get", "/complaints/:id", {
        token: demoWrdLogin.body.token,
        params: { id: compInvalid._id.toString() }
      });
      assert.strictEqual(demoInvalidDetail.status, 403);

      // Demo student/warden NEVER see legacy null or empty records
      const demoList = await invokeRouterEndpoint(complaintsRouter, "get", "/", { token: demoStuLogin.body.token });
      const demoIds = demoList.body.complaints.map((c) => c._id.toString());
      assert(!demoIds.includes(compNull._id.toString()));
      assert(!demoIds.includes(compEmpty._id.toString()));
      assert(!demoIds.includes(compInvalid._id.toString()));

      const demoNullDetail = await invokeRouterEndpoint(wardenRouter, "get", "/complaints/:id", {
        token: demoWrdLogin.body.token,
        params: { id: compNull._id.toString() }
      });
      assert.strictEqual(demoNullDetail.status, 403);

      // DB user with invalid tenantId cannot log in or use tokens
      const invalidTenantUser = await User.create({
        tenantId: "staging",
        name: "Invalid Tenant User",
        email: "invalid.tenant@hostelcare.com",
        password: pwdHash,
        role: "student",
        studentId: "ST-INV-1",
        hostelName: "BH-1",
        hostelBlock: "A",
        roomNumber: "101",
        isActive: true
      });
      const invalidUserLogin = await loginAs(invalidTenantUser.email, "StrongTestPass!2026", "student");
      assert.strictEqual(invalidUserLogin.status, 403);
      const invalidUserTokenRes = await invokeRouterEndpoint(profileRouter, "get", "/", {
        token: jwt.sign({ userId: invalidTenantUser._id.toString(), role: "student", tenantId: "production" }, process.env.JWT_SECRET)
      });
      assert.strictEqual(invalidUserTokenRes.status, 401);

      // Clean up temporary complaints created for this test so subsequent counts remain predictable
      const removeIds = new Set([compNull._id.toString(), compEmpty._id.toString(), compInvalid._id.toString()]);
      for (let i = harness.complaintsStore.length - 1; i >= 0; i--) {
        if (removeIds.has(harness.complaintsStore[i]._id.toString())) {
          harness.complaintsStore.splice(i, 1);
        }
      }
      // Restore invalid-tenant test user out of store before migration count check
      const invIdx = harness.usersStore.findIndex((u) => u.email === "invalid.tenant@hostelcare.com");
      if (invIdx >= 0) harness.usersStore.splice(invIdx, 1);
    });

    // Migration & Provisioning verification in isolated mock DB
    await test("Migration Script: Dry-run writes 0 docs, execute backfills only legacy docs to production idempotently", async () => {
      function makeMockCollection(store) {
        return {
          async countDocuments(q = {}) {
            return store.filter((d) => matchesMongoFilter(d, q)).length;
          },
          async updateMany(q, update) {
            let modifiedCount = 0;
            let matchedCount = 0;
            for (const d of store) {
              if (matchesMongoFilter(d, q)) {
                matchedCount++;
                Object.assign(d, update.$set);
                modifiedCount++;
              }
            }
            return { matchedCount, modifiedCount };
          }
        };
      }

      // Include explicit null, empty string, and invalid tenantId sample docs in mock collections
      const extraNullComp = { _id: new mongoose.Types.ObjectId(), student: prodStudent._id, tenantId: null };
      const extraEmptyNotif = { _id: new mongoose.Types.ObjectId(), recipient: prodStudent._id, tenantId: "" };
      const extraInvalidNotif = { _id: new mongoose.Types.ObjectId(), recipient: prodStudent._id, tenantId: "staging" };
      harness.complaintsStore.push(extraNullComp);
      harness.notificationsStore.push(extraEmptyNotif, extraInvalidNotif);

      const mockDb = {
        collection(name) {
          if (name === "users") return makeMockCollection(harness.usersStore);
          if (name === "complaints") return makeMockCollection(harness.complaintsStore);
          return makeMockCollection(harness.notificationsStore);
        }
      };

      const pwdBefore = prodStudent.password;
      const drySummary = await migrateTenantIds({ db: mockDb, dbName: "HostelCareTestDB", dryRun: true });
      assert.strictEqual(drySummary.dryRun, true);
      assert.strictEqual(drySummary.results[0].before.missingTenant, 1);
      assert.strictEqual(drySummary.results[0].modifiedCount, 0);
      assert.strictEqual(drySummary.results[1].before.missingTenant, 2); // prodComplaintBh1 + extraNullComp
      assert.strictEqual(drySummary.results[1].modifiedCount, 0);
      assert.strictEqual(drySummary.results[2].before.invalidTenant, 1);

      // Execute migration once
      const exec1 = await migrateTenantIds({ db: mockDb, dbName: "HostelCareTestDB", dryRun: false });
      assert.strictEqual(exec1.results[0].modifiedCount, 1);
      assert.strictEqual(exec1.results[0].after.missingTenant, 0);
      assert.strictEqual(exec1.results[1].modifiedCount, 2);
      assert.strictEqual(exec1.results[1].after.missingTenant, 0);
      assert.strictEqual(extraInvalidNotif.tenantId, "staging", "Invalid non-empty tenantId must never be silently overwritten");
      assert.strictEqual(harness.usersStore[0].password, pwdBefore, "Password hash untouched");
      // Ensure play_demo records remained play_demo
      assert.strictEqual(demoWarden.tenantId, "play_demo");

      // Idempotent second run modifies 0 records
      const exec2 = await migrateTenantIds({ db: mockDb, dbName: "HostelCareTestDB", dryRun: false });
      assert.strictEqual(exec2.results[0].modifiedCount, 0);
      assert.strictEqual(exec2.results[1].modifiedCount, 0);
    });

    await test("Reviewer Provisioning Script: Strong >=20-char random passwords, no stdout leaks, safety guard, and non-overwrite", async () => {
      const p1 = generateStrongReviewerPassword(24);
      const p2 = generateStrongReviewerPassword(24);
      assert(p1.length >= 24 && p2.length >= 24);
      assert.notStrictEqual(p1, p2);
      assert(/[A-Z]/.test(p1) && /[a-z]/.test(p1) && /[0-9]/.test(p1) && /[^A-Za-z0-9]/.test(p1));

      // Guard blocks HostelCareDB without confirmProduction=true
      let guardThrown = false;
      try {
        await provisionPlayReviewers({ dbName: "HostelCareDB", skipConnect: true });
      } catch (e) {
        guardThrown = e.message.includes("Safety Guard");
      }
      assert(guardThrown, "Production safety guard must refuse without confirmProduction");

      // Existing users are never overwritten or reset
      const existingCheck = await provisionPlayReviewers({
        dbName: "IsolatedTestDB",
        skipConnect: true,
        confirmProduction: false
      });
      assert.strictEqual(existingCheck.accounts.student.created, false);
      assert.strictEqual(existingCheck.accounts.warden.created, false);
      assert.strictEqual(existingCheck.accounts.staff.created, false);

      // Fresh isolated mock provisioning: verifies play_demo assignment, non-chief warden, bcrypt hashes, no stdout password logging
      const freshUsers = [];
      const freshComplaints = [];
      const mockFreshUserModel = {
        async findOne(q) {
          return freshUsers.find((u) => matchesMongoFilter(u, q)) || null;
        },
        async create(doc) {
          const rec = { _id: new mongoose.Types.ObjectId(), ...doc };
          freshUsers.push(rec);
          return rec;
        }
      };
      const mockFreshComplaintModel = {
        async countDocuments(q) {
          return freshComplaints.filter((c) => matchesMongoFilter(c, q)).length;
        },
        async insertMany(docs) {
          const inserted = docs.map((d) => ({ _id: new mongoose.Types.ObjectId(), ...d }));
          freshComplaints.push(...inserted);
          return inserted;
        }
      };

      const loggedChunks = [];
      const origConsoleLog = console.log;
      let freshProv;
      try {
        console.log = (...args) => loggedChunks.push(args.join(" "));
        freshProv = await provisionPlayReviewers({
          dbName: "IsolatedTestDB",
          skipConnect: true,
          UserModel: mockFreshUserModel,
          ComplaintModel: mockFreshComplaintModel,
          seedDemoData: true
        });
      } finally {
        console.log = origConsoleLog;
      }

      const logOutput = loggedChunks.join("\n");
      for (const role of ["student", "warden", "staff"]) {
        const acc = freshProv.accounts[role];
        assert.strictEqual(acc.created, true);
        assert.strictEqual(acc.tenantId, "play_demo");
        assert(acc.generatedPassword.length >= 20);
        assert(!logOutput.includes(acc.generatedPassword), `Password for ${role} must NEVER be logged to console`);
      }
      const provisionedWarden = freshUsers.find((u) => u.role === "warden");
      assert.strictEqual(provisionedWarden.isChiefWarden, false);
      assert.strictEqual(freshUsers.every((u) => u.tenantId === "play_demo"), true);
      assert.strictEqual(await bcrypt.compare(freshProv.accounts.student.generatedPassword, freshUsers[0].password), true);
      assert.strictEqual(freshComplaints.length, 2);
      assert.strictEqual(freshComplaints.every((c) => c.tenantId === "play_demo"), true);
    });
  } finally {
    harness.restore();
  }

  console.log(`\nTenant Isolation Security Suite: ${passed} PASSED, ${failed} FAILED`);
  if (failed > 0) process.exit(1);
}

runSecuritySuite().catch((err) => {
  console.error("Security suite fatal error:", err);
  process.exit(1);
});
