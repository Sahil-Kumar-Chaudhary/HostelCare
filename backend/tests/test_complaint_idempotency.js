const assert = require("assert");
const mongoose = require("mongoose");
const Complaint = require("../models/Complaint");
const User = require("../models/User");
const Notification = require("../models/Notification");
const complaintsRouter = require("../routes/complaints");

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

function makeStudent(id, block = "A") {
  return {
    _id: new mongoose.Types.ObjectId(id),
    role: "student",
    hostelName: "BH-1",
    hostelBlock: block,
    roomNumber: "204"
  };
}

async function runIdempotencyTests() {
  console.log("==================================================");
  console.log("   HostelCare Backend Idempotency Test Suite      ");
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

  await test("1. Complaint schema defines optional clientRequestId and unique sparse index", () => {
    const pathSpec = Complaint.schema.path("clientRequestId");
    assert(pathSpec, "clientRequestId path must exist on Complaint schema");
    assert.strictEqual(pathSpec.options.default, undefined, "clientRequestId must default to undefined");

    const indexes = Complaint.schema.indexes();
    const idempIndex = indexes.find(([fields]) => fields.clientRequestId === 1);
    assert(idempIndex, "Unique sparse index for clientRequestId must exist");
    assert.strictEqual(idempIndex[1].unique, true);
    assert.strictEqual(idempIndex[1].sparse, true);

    const legacy = new Complaint({
      student: new mongoose.Types.ObjectId(),
      title: "Legacy complaint",
      description: "Created without idempotency key",
      category: "plumbing",
      hostelBlock: "A",
      roomNumber: "101"
    });
    const validationErr = legacy.validateSync();
    assert(!validationErr, "Complaint without clientRequestId must remain valid");
    assert.strictEqual(legacy.clientRequestId, undefined);
  });

  await test("2. Key extractor validates Idempotency-Key header, multipart clientRequestId, and rejects invalid/conflicting keys", () => {
    const headerOnly = complaintsRouter.extractIdempotencyKey({
      get: (h) => (h === "Idempotency-Key" ? "550e8400-e29b-41d4-a716-446655440000" : undefined),
      body: {}
    });
    assert.strictEqual(headerOnly.key, "550e8400-e29b-41d4-a716-446655440000");

    const bodyOnly = complaintsRouter.extractIdempotencyKey({
      get: () => undefined,
      body: { clientRequestId: "req-offline-123456" }
    });
    assert.strictEqual(bodyOnly.key, "req-offline-123456");

    const matchingBoth = complaintsRouter.extractIdempotencyKey({
      get: () => "req-offline-123456",
      body: { clientRequestId: "req-offline-123456" }
    });
    assert.strictEqual(matchingBoth.key, "req-offline-123456");

    const conflicting = complaintsRouter.extractIdempotencyKey({
      get: () => "req-header-11111111",
      body: { clientRequestId: "req-body-22222222" }
    });
    assert(conflicting.error);

    const blankHeader = complaintsRouter.extractIdempotencyKey({
      get: () => "   ",
      body: {}
    });
    assert(blankHeader.error);

    const badFormat = complaintsRouter.extractIdempotencyKey({
      get: () => "bad key with $ spaces!",
      body: {}
    });
    assert(badFormat.error);
  });

  await test("3. Same student retrying same Idempotency-Key / clientRequestId receives existing complaint without duplicate creation", async () => {
    const studentId = "60d5ecb8b392d725643e2a9b";
    const store = [];
    const origUserFind = User.findById;
    const origFindOne = Complaint.findOne;
    const origCreate = Complaint.create;
    const origNotifFindOne = Notification.findOne;
    const origNotifCreate = Notification.create;
    const origUserFindMany = User.find;

    try {
      User.findById = async (id) => makeStudent(id);
      User.find = async () => [];
      Notification.findOne = async () => null;
      Notification.create = async () => ({});
      Complaint.findOne = async (query) => store.find((c) => c.clientRequestId === query.clientRequestId) || null;
      Complaint.create = async (doc) => {
        const created = {
          _id: new mongoose.Types.ObjectId(),
          ticketId: `HC-${100000 + store.length}`,
          ...doc
        };
        store.push(created);
        return created;
      };

      const req1 = {
        user: { userId: studentId },
        get: (h) => (h === "Idempotency-Key" ? "uuid-retry-12345678" : undefined),
        body: {
          title: "Broken Door",
          description: "Latch broken",
          category: "furniture",
          hostelBlock: "A",
          roomNumber: "204",
          clientRequestId: "uuid-retry-12345678"
        },
        file: {
          mimetype: "image/png",
          buffer: Buffer.from("fake-png-bytes")
        }
      };
      const res1 = createMockRes();
      await complaintsRouter.createComplaintHandler(req1, res1);
      assert.strictEqual(res1.statusCode, 201);
      assert.strictEqual(store.length, 1);
      assert(res1.body.complaint.photoUrl.startsWith("data:image/png;base64,"));

      // Second identical attempt (e.g. WorkManager retry after network timeout)
      const res2 = createMockRes();
      await complaintsRouter.createComplaintHandler(req1, res2);
      assert.strictEqual(res2.statusCode, 200);
      assert.strictEqual(res2.body.idempotentReplay, true);
      assert.strictEqual(store.length, 1, "Must not create duplicate complaint");
      assert.strictEqual(res2.body.complaint._id.toString(), res1.body.complaint._id.toString());
    } finally {
      User.findById = origUserFind;
      User.find = origUserFindMany;
      Complaint.findOne = origFindOne;
      Complaint.create = origCreate;
      Notification.findOne = origNotifFindOne;
      Notification.create = origNotifCreate;
    }
  });

  await test("4. Cross-user idempotency key conflict returns 409 and never leaks another user's complaint", async () => {
    const studentA = "60d5ecb8b392d725643e2a9b";
    const studentB = "60d5ecb8b392d725643e2a9c";
    const store = [{
      _id: new mongoose.Types.ObjectId(),
      student: new mongoose.Types.ObjectId(studentA),
      clientRequestId: "shared-key-12345678",
      title: "Private Student A Complaint"
    }];

    const origUserFind = User.findById;
    const origFindOne = Complaint.findOne;
    const origCreate = Complaint.create;
    try {
      User.findById = async (id) => makeStudent(id);
      Complaint.findOne = async (query) => store.find((c) => c.clientRequestId === query.clientRequestId) || null;
      Complaint.create = async () => {
        throw new Error("Should not create when key conflicts");
      };

      const reqB = {
        user: { userId: studentB },
        get: () => "shared-key-12345678",
        body: {
          title: "Attempt",
          description: "Should conflict",
          category: "other",
          hostelBlock: "A",
          roomNumber: "204"
        }
      };
      const resB = createMockRes();
      await complaintsRouter.createComplaintHandler(reqB, resB);

      assert.strictEqual(resB.statusCode, 409);
      assert.strictEqual(resB.body.complaint, undefined);
    } finally {
      User.findById = origUserFind;
      Complaint.findOne = origFindOne;
      Complaint.create = origCreate;
    }
  });

  await test("5. Concurrent E11000 duplicate key race recovers gracefully for owner and rejects cross-user", async () => {
    const studentA = "60d5ecb8b392d725643e2a9b";
    const studentB = "60d5ecb8b392d725643e2a9c";
    const winnerDoc = {
      _id: new mongoose.Types.ObjectId(),
      student: new mongoose.Types.ObjectId(studentA),
      clientRequestId: "race-key-99999999",
      title: "Winning request"
    };

    const origUserFind = User.findById;
    const origFindOne = Complaint.findOne;
    const origCreate = Complaint.create;
    try {
      User.findById = async (id) => makeStudent(id);
      let calls = 0;
      Complaint.findOne = async () => {
        calls++;
        // First check misses before race; post-E11000 lookup finds winner
        return calls % 2 === 1 ? null : winnerDoc;
      };
      Complaint.create = async () => {
        const err = new Error("E11000 duplicate key error collection");
        err.code = 11000;
        throw err;
      };

      const reqA = {
        user: { userId: studentA },
        get: () => "race-key-99999999",
        body: {
          title: "Racing complaint",
          description: "Concurrent retry",
          category: "plumbing",
          hostelBlock: "A",
          roomNumber: "204"
        }
      };
      const resA = createMockRes();
      await complaintsRouter.createComplaintHandler(reqA, resA);
      assert.strictEqual(resA.statusCode, 200);
      assert.strictEqual(resA.body.complaint._id.toString(), winnerDoc._id.toString());

      // Cross-user race -> 409
      const reqB = {
        user: { userId: studentB },
        get: () => "race-key-99999999",
        body: {
          title: "Racing conflict",
          description: "Different user",
          category: "plumbing",
          hostelBlock: "A",
          roomNumber: "204"
        }
      };
      const resB = createMockRes();
      await complaintsRouter.createComplaintHandler(reqB, resB);
      assert.strictEqual(resB.statusCode, 409);
      assert.strictEqual(resB.body.complaint, undefined);
    } finally {
      User.findById = origUserFind;
      Complaint.findOne = origFindOne;
      Complaint.create = origCreate;
    }
  });

  console.log(`\nIdempotency Results: ${passed} PASSED, ${failed} FAILED`);
  if (failed > 0) process.exit(1);
}

runIdempotencyTests();
