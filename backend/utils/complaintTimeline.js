const POPULATE_TIMELINE_SPEC = {
  path: "timeline.updatedBy",
  select: "name role"
};

function normalizeTimelineActor(updatedBy) {
  if (!updatedBy || typeof updatedBy !== "object") {
    return null;
  }
  const hasName = typeof updatedBy.name === "string" && updatedBy.name.trim().length > 0;
  const hasRole = typeof updatedBy.role === "string" && updatedBy.role.trim().length > 0;
  if (!hasName && !hasRole) {
    return null;
  }
  return {
    name: hasName ? updatedBy.name.trim() : null,
    role: hasRole ? updatedBy.role.trim() : null
  };
}

function parseTimestampMillis(value) {
  if (value instanceof Date) {
    const ms = value.getTime();
    return Number.isNaN(ms) ? null : ms;
  }
  if (typeof value === "number" && Number.isFinite(value)) {
    return value;
  }
  if (typeof value === "string" && value.trim().length > 0) {
    const ms = Date.parse(value);
    return Number.isNaN(ms) ? null : ms;
  }
  return null;
}

/**
 * Formats complaint timeline events cleanly in ascending chronological order
 * while preserving original order on ties and never fabricating missing events.
 */
function formatComplaintTimeline(timeline, options = {}) {
  const { includeId = false } = options;
  if (!Array.isArray(timeline) || timeline.length === 0) {
    return [];
  }

  return timeline
    .map((entry, index) => {
      const plain = entry && typeof entry.toObject === "function" ? entry.toObject() : entry;
      return { plain, index, ts: parseTimestampMillis(plain && plain.createdAt) };
    })
    .filter(({ plain }) => Boolean(plain && typeof plain.status === "string" && plain.status.trim().length > 0))
    .sort((a, b) => {
      if (a.ts !== null && b.ts !== null && a.ts !== b.ts) {
        return a.ts - b.ts;
      }
      if (a.ts !== null && b.ts === null) return -1;
      if (a.ts === null && b.ts !== null) return 1;
      return a.index - b.index;
    })
    .map(({ plain }) => {
      const actor = normalizeTimelineActor(plain.updatedBy);
      const formatted = {
        status: plain.status,
        note: typeof plain.note === "string" ? plain.note : "",
        createdAt: plain.createdAt || null,
        updatedBy: actor
      };
      if (includeId && (plain._id !== undefined || plain.id !== undefined)) {
        formatted._id = plain._id !== undefined ? plain._id : plain.id;
      }
      return formatted;
    });
}

async function execQueryWithTimelinePopulate(queryOrPromise) {
  if (queryOrPromise && typeof queryOrPromise.populate === "function") {
    return await queryOrPromise.populate(POPULATE_TIMELINE_SPEC);
  }
  return await queryOrPromise;
}

async function populateDocumentTimeline(doc) {
  if (doc && typeof doc.populate === "function") {
    await doc.populate(POPULATE_TIMELINE_SPEC);
  }
  return doc;
}

function serializeStudentComplaint(complaint) {
  if (!complaint) return complaint;
  const plain = typeof complaint.toObject === "function" ? complaint.toObject() : { ...complaint };
  plain.timeline = formatComplaintTimeline(plain.timeline, { includeId: true });
  return plain;
}

module.exports = {
  POPULATE_TIMELINE_SPEC,
  normalizeTimelineActor,
  formatComplaintTimeline,
  execQueryWithTimelinePopulate,
  populateDocumentTimeline,
  serializeStudentComplaint
};
