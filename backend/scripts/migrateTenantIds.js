/**
 * migrateTenantIds.js
 *
 * Safe, idempotent, operator-triggered legacy migration that backfills
 * tenantId = "production" on existing documents in users, complaints, and notifications
 * where tenantId is missing, null, or empty.
 *
 * - Never auto-runs at server startup.
 * - Defaults to DRY-RUN mode unless --execute is explicitly passed.
 * - Requires --confirm-production when targeting production database "HostelCareDB".
 * - Preserves _id, passwords, timestamps, roles, statuses, and timelines.
 */

const path = require("path");
const mongoose = require("mongoose");
require("dotenv").config({ path: path.join(__dirname, "../.env") });

const { TENANT_IDS } = require("../utils/tenantUtils");

const TARGET_COLLECTIONS = ["users", "complaints", "notifications"];

const LEGACY_TENANT_QUERY = {
  $or: [
    { tenantId: { $exists: false } },
    { tenantId: null },
    { tenantId: "" }
  ]
};

async function summarizeCollectionCounts(collection) {
  const [total, production, playDemo, missingTenant, invalidTenant] = await Promise.all([
    collection.countDocuments({}),
    collection.countDocuments({ tenantId: TENANT_IDS.PRODUCTION }),
    collection.countDocuments({ tenantId: TENANT_IDS.PLAY_DEMO }),
    collection.countDocuments(LEGACY_TENANT_QUERY),
    collection.countDocuments({
      tenantId: { $exists: true, $nin: [null, "", TENANT_IDS.PRODUCTION, TENANT_IDS.PLAY_DEMO] }
    })
  ]);
  return { total, production, playDemo, missingTenant, invalidTenant };
}

async function migrateCollectionTenantIds(collection, name, dryRun = true) {
  const before = await summarizeCollectionCounts(collection);
  let matchedCount = before.missingTenant;
  let modifiedCount = 0;

  if (!dryRun && before.missingTenant > 0) {
    const res = await collection.updateMany(
      LEGACY_TENANT_QUERY,
      { $set: { tenantId: TENANT_IDS.PRODUCTION } }
    );
    matchedCount = typeof res.matchedCount === "number" ? res.matchedCount : before.missingTenant;
    modifiedCount = typeof res.modifiedCount === "number" ? res.modifiedCount : 0;
  }

  const after = await summarizeCollectionCounts(collection);
  return {
    collection: name,
    dryRun,
    before,
    matchedCount,
    modifiedCount,
    after
  };
}

async function migrateTenantIds(options = {}) {
  const dryRun = options.dryRun !== false;
  const dbName = options.dbName || process.env.MONGODB_DB_NAME || process.env.DB_NAME || "HostelCareDB";
  const isProductionTarget = dbName === "HostelCareDB" || process.env.NODE_ENV === "production";

  if (!dryRun && isProductionTarget && !options.confirmProduction) {
    throw new Error(
      `[Safety Guard] Executing migration against "${dbName}" requires explicit --confirm-production (options.confirmProduction = true).`
    );
  }

  let ownedConn = null;
  let db = options.db || null;

  if (!db && options.connection) {
    db = options.connection.useDb(dbName).db;
  }

  if (!db) {
    const mongoUri = options.mongoUri || process.env.MONGO_URI;
    if (!mongoUri) {
      throw new Error("MONGO_URI is required when no database handle is supplied.");
    }
    ownedConn = await mongoose.createConnection(mongoUri, { dbName }).asPromise();
    db = ownedConn.db;
  }

  try {
    const results = [];
    for (const colName of TARGET_COLLECTIONS) {
      const col = db.collection(colName);
      const colResult = await migrateCollectionTenantIds(col, colName, dryRun);
      results.push(colResult);
    }

    return {
      dbName,
      dryRun,
      results
    };
  } finally {
    if (ownedConn) {
      await ownedConn.close();
    }
  }
}

if (require.main === module) {
  const args = process.argv.slice(2);
  const execute = args.includes("--execute");
  const dryRun = !execute || args.includes("--dry-run");
  const confirmProduction = args.includes("--confirm-production");
  const dbArg = args.find((a) => a.startsWith("--db=") || a.startsWith("--dbName="));
  const dbName = dbArg ? dbArg.split("=")[1] : undefined;

  console.log("==================================================");
  console.log(`HostelCare Tenant Backfill Migration (${dryRun ? "DRY-RUN" : "EXECUTE"})`);
  console.log("==================================================");

  migrateTenantIds({ dryRun, confirmProduction, dbName })
    .then((summary) => {
      console.log(`Target database: ${summary.dbName}`);
      for (const r of summary.results) {
        console.log(
          `\n[${r.collection}] before=${JSON.stringify(r.before)} matched=${r.matchedCount} modified=${r.modifiedCount} after=${JSON.stringify(r.after)}`
        );
      }
      console.log(`\nCompleted (${summary.dryRun ? "no documents modified" : "migration applied"}).`);
      process.exit(0);
    })
    .catch((err) => {
      console.error("[Migration Error]:", err.message);
      process.exit(1);
    });
}

module.exports = {
  TARGET_COLLECTIONS,
  LEGACY_TENANT_QUERY,
  summarizeCollectionCounts,
  migrateCollectionTenantIds,
  migrateTenantIds
};
