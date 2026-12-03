const assert = require("assert");
const mongoose = require("mongoose");
const Complaint = require("../models/Complaint");
const User = require("../models/User");
const Notification = require("../models/Notification");
const { formatComplaintTimeline } = require("../utils/complaintTimeline");
const complaintsRouter = require("../routes/complaints");
const wardenRouter = require("../routes/warden");
const staffRouter = require("../routes/staff");
const notificationsRouter = require("../routes/notifications");

function createMockRes() {
  return {
    statusCode: 200,
    body: null,
    status(code) {
      this.statusCode = code;
      return this;
    },
    json(payload) {
      this.body = payload;
      return this;
    }
  };
}

function findRouteHandler(router, method, routePath) {
  const layer = router.stack.find(
    (l) => l.route && l.route.path === routePath && l.route.methods && l.route.methods[method]
  );
  if (!layer) {
    throw new Error(`Route handler not found: ${method.toUpperCase()} ${routePath}`);
  }
  const stack = layer.route.stack;
  return stack[stack.length - 1].handle;
}

function makeQuery(docOrList, populateFn) {
  let result = docOrList;
  const query = {
    select() {
      return query;
    },
    distinct() {
      return query;
    },
    lean() {
      return query;
    },
    sort() {
      return query;
    },
    limit(n) {
      if (Array.isArray(result)) {
        result = result.slice(0, n);
      }
      return query;
    },
    populate(spec) {
      if (typeof populateFn === "function") {
        result = populateFn(result, spec);
      }
      return query;
    },
    then(resolve, reject) {
      return Promise.resolve(result).then(resolve, reject);
    },
    catch(reject) {
      return Promise.resolve(result).catch(reject);
    }
  };
  return query;
}

async function runTimelineAndNotificationTests() {
  console.log("==================================================");
  console.log("   HostelCare Timeline & Notifications Test Suite ");
  console.log("==================================================\n");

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

  await test("1. formatComplaintTimeline sorts chronologically and preserves unpopulated safety without fabricating steps", () => {
    const rawId = new mongoose.Types.ObjectId();
    const formatted = formatComplaintTimeline(
      [
        {
          _id: new mongoose.Types.ObjectId(),
          status: "assigned",
          note: "Assigned to plumber",
          createdAt: new Date("2026-11-28T10:30:00.000Z"),
          updatedBy: { name: "Chief Warden", role: "warden" }
        },
        {
          _id: new mongoose.Types.ObjectId(),
          status: "submitted",
          note: "Submitted",
          createdAt: new Date("2026-11-28T10:00:00.000Z"),
          updatedBy: rawId // unpopulated ObjectId
        }
      ],
      { includeId: true }
    );

    assert.strictEqual(formatted.length, 2, "Must not fabricate intermediate under_review entry");
    assert.strictEqual(formatted[0].status, "submitted");
    assert.strictEqual(formatted[0].updatedBy, null);
    assert.strictEqual(formatted[1].status, "assigned");
    assert.deepStrictEqual(formatted[1].updatedBy, { name: "Chief Warden", role: "warden" });
  });

  await test("2. Student, Warden, and Staff routes synchronize timeline actors across under_review -> assigned -> in_progress -> complete", async () => {
    const studentId = new mongoose.Types.ObjectId("60d5ecb8b392d725643e2a9b");
    const wardenId = new mongoose.Types.ObjectId("60d5ecb8b392d725643e2a9c");
    const staffId = new mongoose.Types.ObjectId("60d5ecb8b392d725643e2a9d");

    const users = new Map([
      [studentId.toString(), { _id: studentId, name: "Sahil Student", studentId: "STU-1", email: "sahil@gmail.com", role: "student", hostelName: "BH-1", hostelBlock: "A", roomNumber: "204" }],
      [wardenId.toString(), { _id: wardenId, name: "Dr. Sharma", email: "bh1.warden@hostelcare.com", role: "warden", hostelName: "BH-1", isChiefWarden: false }],
      [staffId.toString(), { _id: staffId, name: "Ramesh Tech", email: "ramesh@hostelcare.com", role: "staff", hostelName: "BH-1", hostelBlock: "A", department: "Plumbing", isActive: true }]
    ]);

    const orig = {
      UserFindById: User.findById,
      UserFind: User.find,
      ComplaintCreate: Complaint.create,
      ComplaintFind: Complaint.find,
      ComplaintFindById: Complaint.findById,
      ComplaintFindOne: Complaint.findOne,
      NotifFindOne: Notification.findOne,
      NotifCreate: Notification.create
    };

    const complaintsStore = [];
    const notificationsStore = [];

    function hydratePopulate(target, spec) {
      if (!target) return target;
      const list = Array.isArray(target) ? target : [target];
      for (const doc of list) {
        if (spec && spec.path === "timeline.updatedBy" && Array.isArray(doc.timeline)) {
          doc.timeline = doc.timeline.map((e) => {
            const rawUid = e._updatedById || (e.updatedBy && e.updatedBy._id ? e.updatedBy._id.toString() : (typeof e.updatedBy === "string" || e.updatedBy instanceof mongoose.Types.ObjectId ? e.updatedBy.toString() : null));
            const actor = rawUid ? users.get(rawUid) : null;
            return {
              ...e,
              _updatedById: rawUid || e._updatedById,
              updatedBy: actor ? { name: actor.name, role: actor.role } : e.updatedBy
            };
          });
        }
        if (spec && spec.path === "student") {
          const u = users.get(doc.student.toString());
          doc._populatedStudent = u;
        }
        if (spec && spec.path === "assignedStaff" && doc.assignedStaff) {
          const u = users.get(doc.assignedStaff.toString());
          doc._populatedStaff = u;
        }
      }
      return target;
    }

    function cloneForResponse(doc) {
      return {
        ...doc,
        student: doc._populatedStudent || doc.student,
        assignedStaff: doc._populatedStaff || doc.assignedStaff,
        timeline: doc.timeline
      };
    }

    try {
      User.findById = (id) => makeQuery(users.get(id.toString()) || null);
      User.find = () => makeQuery([studentId]);
      Notification.findOne = async () => null;
      Notification.create = async (n) => {
        notificationsStore.push(n);
        return n;
      };
      Complaint.findOne = async () => null;
      Complaint.create = async (payload) => {
        const doc = {
          _id: new mongoose.Types.ObjectId(),
          ticketId: "HC-716099",
          ...payload,
          timeline: (payload.timeline || []).map((t, i) => ({
            _id: new mongoose.Types.ObjectId(),
            ...t,
            _updatedById: t.updatedBy ? t.updatedBy.toString() : null,
            createdAt: new Date(1700000000000 + i * 1000)
          })),
          createdAt: new Date(1700000000000),
          updatedAt: new Date(1700000000000),
          async populate(spec) {
            hydratePopulate(this, spec);
            return this;
          },
          async save() {
            this.timeline = this.timeline.map((t, idx) => ({
              _id: t._id || new mongoose.Types.ObjectId(),
              ...t,
              _updatedById: t._updatedById || (t.updatedBy && typeof t.updatedBy !== "object" ? t.updatedBy.toString() : null) || (t.updatedBy && t.updatedBy._id ? t.updatedBy._id.toString() : null),
              createdAt: t.createdAt || new Date(1700000000000 + idx * 10000)
            }));
            this.updatedAt = new Date();
            return this;
          },
          toObject() {
            return {
              _id: this._id,
              ticketId: this.ticketId,
              student: this.student.toString(),
              assignedStaff: this.assignedStaff ? this.assignedStaff.toString() : null,
              title: this.title,
              description: this.description,
              category: this.category,
              priority: this.priority,
              hostelName: this.hostelName,
              hostelBlock: this.hostelBlock,
              roomNumber: this.roomNumber,
              photoUrl: this.photoUrl,
              status: this.status,
              resolutionNote: this.resolutionNote,
              timeline: this.timeline,
              createdAt: this.createdAt,
              updatedAt: this.updatedAt
            };
          }
        };
        complaintsStore.push(doc);
        return doc;
      };
      Complaint.find = (q) => {
        const list = complaintsStore.filter((c) => !q.student || c.student.toString() === q.student.toString());
        return makeQuery(list, (resList, spec) => {
          hydratePopulate(resList, spec);
          return resList;
        });
      };
      Complaint.findById = (id) => {
        const found = complaintsStore.find((c) => c._id.toString() === id.toString()) || null;
        if (found) {
          delete found._populatedStudent;
          delete found._populatedStaff;
          delete found._populatedTimeline;
        }
        return makeQuery(found, (resDoc, spec) => {
          if (!resDoc) return null;
          hydratePopulate(resDoc, spec);
          return cloneForResponse(resDoc);
        });
      };

      // Step 1: Student submits complaint
      const createRes = createMockRes();
      await complaintsRouter.createComplaintHandler(
        {
          user: { userId: studentId.toString() },
          get: () => undefined,
          body: {
            title: "Pipe leak",
            description: "Water leaking",
            category: "plumbing",
            hostelBlock: "A",
            roomNumber: "204"
          }
        },
        createRes
      );
      assert.strictEqual(createRes.statusCode, 201);
      const complaintId = createRes.body.complaint._id.toString();

      // Step 2: Warden moves status to under_review
      const wardenStatusHandler = findRouteHandler(wardenRouter, "patch", "/complaints/:id/status");
      const reviewRes = createMockRes();
      await wardenStatusHandler(
        {
          user: { userId: wardenId.toString(), role: "warden" },
          params: { id: complaintId },
          body: { status: "under_review", note: "Checking availability" }
        },
        reviewRes
      );
      assert.strictEqual(reviewRes.statusCode, 200);
      assert.strictEqual(reviewRes.body.status, "under_review");
      assert.strictEqual(reviewRes.body.timeline.length, 2);
      assert.strictEqual(reviewRes.body.timeline[1].updatedBy.name, "Dr. Sharma");

      // Step 3: Student GET list + GET by ID BOTH return [submitted, under_review] with populated actors
      const listRes = createMockRes();
      await complaintsRouter.getComplaintsHandler({ user: { userId: studentId.toString() } }, listRes);
      assert.strictEqual(listRes.statusCode, 200);
      assert.strictEqual(listRes.body.complaints.length, 1);
      assert.strictEqual(listRes.body.complaints[0].status, "under_review");
      assert.deepStrictEqual(
        listRes.body.complaints[0].timeline.map((t) => t.status),
        ["submitted", "under_review"]
      );
      assert.strictEqual(listRes.body.complaints[0].timeline[1].updatedBy.name, "Dr. Sharma");

      const detailRes = createMockRes();
      await complaintsRouter.getComplaintByIdHandler(
        { user: { userId: studentId.toString() }, params: { id: complaintId } },
        detailRes
      );
      assert.strictEqual(detailRes.statusCode, 200);
      assert.strictEqual(detailRes.body.complaint.status, "under_review");
      assert.deepStrictEqual(
        detailRes.body.complaint.timeline.map((t) => t.status),
        ["submitted", "under_review"]
      );

      // Step 4: Warden assigns staff, Staff updates work & completes, GET /tasks/:id matches
      const wardenAssignHandler = findRouteHandler(wardenRouter, "post", "/complaints/:id/assign");
      const assignRes = createMockRes();
      await wardenAssignHandler(
        {
          user: { userId: wardenId.toString(), role: "warden" },
          params: { id: complaintId },
          body: { staffId: staffId.toString(), instructions: "Fix elbow joint" }
        },
        assignRes
      );
      assert.strictEqual(assignRes.statusCode, 200);
      assert.strictEqual(assignRes.body.status, "assigned");
      assert.strictEqual(assignRes.body.timeline.length, 3);

      const staffDetailHandler = findRouteHandler(staffRouter, "get", "/tasks/:id");
      const taskRes = createMockRes();
      await staffDetailHandler(
        { user: { userId: staffId.toString(), role: "staff" }, params: { id: complaintId } },
        taskRes
      );
      assert.strictEqual(taskRes.statusCode, 200);
      assert.deepStrictEqual(
        taskRes.body.task.timeline.map((t) => t.status),
        ["submitted", "under_review", "assigned"]
      );
      assert.strictEqual(taskRes.body.task.timeline[1].updatedBy.role, "warden");

      const staffStatusHandler = findRouteHandler(staffRouter, "patch", "/tasks/:id/status");
      const inProgRes = createMockRes();
      await staffStatusHandler(
        {
          user: { userId: staffId.toString(), role: "staff" },
          params: { id: complaintId },
          body: { status: "in_progress", workNotes: "Replacing elbow joint" }
        },
        inProgRes
      );
      assert.strictEqual(inProgRes.statusCode, 200);
      assert.strictEqual(inProgRes.body.timeline.length, 4);
      assert.strictEqual(inProgRes.body.timeline[3].updatedBy.name, "Ramesh Tech");

      const staffCompleteHandler = findRouteHandler(staffRouter, "post", "/tasks/:id/complete");
      const completeRes = createMockRes();
      await staffCompleteHandler(
        {
          user: { userId: staffId.toString(), role: "staff" },
          params: { id: complaintId },
          body: { completionNotes: "Fixed and tested" }
        },
        completeRes
      );
      assert.strictEqual(completeRes.statusCode, 200);
      assert.strictEqual(completeRes.body.status, "under_review");
      assert.strictEqual(completeRes.body.timeline.length, 5);
      assert.strictEqual(completeRes.body.timeline[4].status, "under_review");
      assert.strictEqual(completeRes.body.timeline[4].updatedBy.role, "staff");

      // Other student rejected cleanly (403)
      const unauthorizedRes = createMockRes();
      await complaintsRouter.getComplaintByIdHandler(
        { user: { userId: new mongoose.Types.ObjectId().toString() }, params: { id: complaintId } },
        unauthorizedRes
      );
      assert.strictEqual(unauthorizedRes.statusCode, 403);
    } finally {
      User.findById = orig.UserFindById;
      User.find = orig.UserFind;
      Complaint.create = orig.ComplaintCreate;
      Complaint.find = orig.ComplaintFind;
      Complaint.findById = orig.ComplaintFindById;
      Complaint.findOne = orig.ComplaintFindOne;
      Notification.findOne = orig.NotifFindOne;
      Notification.create = orig.NotifCreate;
    }
  });

  await test("3. Notification routes isolate single mark-read vs mark-all-read, enforce ownership, and reject invalid IDs cleanly", async () => {
    const userA = new mongoose.Types.ObjectId("60d5ecb8b392d725643e2a11");
    const userB = new mongoose.Types.ObjectId("60d5ecb8b392d725643e2a12");
    const n1Id = new mongoose.Types.ObjectId("60d5ecb8b392d725643e2b01");
    const n2Id = new mongoose.Types.ObjectId("60d5ecb8b392d725643e2b02");
    const nBId = new mongoose.Types.ObjectId("60d5ecb8b392d725643e2b03");

    const store = [
      {
        _id: n1Id,
        recipient: userA,
        title: "N1",
        message: "First",
        type: "status_updated",
        isRead: false,
        createdAt: new Date(1700000001000),
        async save() { return this; }
      },
      {
        _id: n2Id,
        recipient: userA,
        title: "N2",
        message: "Second",
        type: "work_started",
        isRead: false,
        createdAt: new Date(1700000002000),
        async save() { return this; }
      },
      {
        _id: nBId,
        recipient: userB,
        title: "NB",
        message: "Other User",
        type: "system",
        isRead: false,
        createdAt: new Date(1700000003000),
        async save() { return this; }
      }
    ];

    const origFind = Notification.find;
    const origFindOne = Notification.findOne;
    const origCount = Notification.countDocuments;
    const origUpdateMany = Notification.updateMany;

    try {
      Notification.find = (q) => {
        const list = store.filter((n) => n.recipient.toString() === q.recipient.toString());
        return makeQuery(list);
      };
      Notification.findOne = async (q) =>
        store.find(
          (n) => n._id.toString() === q._id.toString() && n.recipient.toString() === q.recipient.toString()
        ) || null;
      Notification.countDocuments = async (q) =>
        store.filter(
          (n) =>
            n.recipient.toString() === q.recipient.toString() &&
            (q.isRead === undefined || n.isRead === q.isRead)
        ).length;
      Notification.updateMany = async (q, update) => {
        let modified = 0;
        for (const n of store) {
          if (
            n.recipient.toString() === q.recipient.toString() &&
            (q.isRead === undefined || n.isRead === q.isRead)
          ) {
            n.isRead = update.$set.isRead;
            modified++;
          }
        }
        return { modifiedCount: modified };
      };

      // Invalid ObjectId -> 400 (not 500)
      const invalidRes = createMockRes();
      await notificationsRouter.markNotificationReadHandler(
        { user: { userId: userA.toString() }, params: { id: "local_only_not_object_id" } },
        invalidRes
      );
      assert.strictEqual(invalidRes.statusCode, 400);

      // Cross-user isolation -> userB cannot mark userA's notification read
      const crossUserRes = createMockRes();
      await notificationsRouter.markNotificationReadHandler(
        { user: { userId: userB.toString() }, params: { id: n1Id.toString() } },
        crossUserRes
      );
      assert.strictEqual(crossUserRes.statusCode, 404);
      assert.strictEqual(store[0].isRead, false);

      // Single mark-read -> marks ONLY n1 read, leaves n2 unread, returns unreadCount=1
      const singleRes = createMockRes();
      await notificationsRouter.markNotificationReadHandler(
        { user: { userId: userA.toString() }, params: { id: n1Id.toString() } },
        singleRes
      );
      assert.strictEqual(singleRes.statusCode, 200);
      assert.strictEqual(singleRes.body.unreadCount, 1);
      assert.strictEqual(store[0].isRead, true);
      assert.strictEqual(store[1].isRead, false);

      // Subsequent GET reflects persisted state
      const getAfterSingle = createMockRes();
      await notificationsRouter.getNotificationsHandler({ user: { userId: userA.toString() } }, getAfterSingle);
      assert.strictEqual(getAfterSingle.statusCode, 200);
      assert.strictEqual(getAfterSingle.body.unreadCount, 1);
      assert.strictEqual(getAfterSingle.body.notifications.find((n) => n.id === n1Id.toString()).isRead, true);
      assert.strictEqual(getAfterSingle.body.notifications.find((n) => n.id === n2Id.toString()).isRead, false);

      // Mark-all-read marks userA's remaining unread notifications without touching userB
      const allRes = createMockRes();
      await notificationsRouter.markAllNotificationsReadHandler({ user: { userId: userA.toString() } }, allRes);
      assert.strictEqual(allRes.statusCode, 200);
      assert.strictEqual(allRes.body.unreadCount, 0);
      assert.strictEqual(store[1].isRead, true);
      assert.strictEqual(store[2].isRead, false);
    } finally {
      Notification.find = origFind;
      Notification.findOne = origFindOne;
      Notification.countDocuments = origCount;
      Notification.updateMany = origUpdateMany;
    }
  });

  console.log(`\nTimeline & Notification Results: ${passed} PASSED, ${failed} FAILED`);
  if (failed > 0) process.exit(1);
}

runTimelineAndNotificationTests();
