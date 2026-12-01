package com.hostelcare.app.data.local.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Upsert
import com.hostelcare.app.data.local.entity.TimelineEntity
import kotlinx.coroutines.flow.Flow

/**
 * Room DAO managing [TimelineEntity] lifecycle records attached to complaints.
 */
@Dao
interface TimelineDao {

    @Upsert
    suspend fun upsertEntries(entries: List<TimelineEntity>)

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertIgnoreDuplicates(entries: List<TimelineEntity>)

    @Query(
        """
        SELECT complaint_timeline.* FROM complaint_timeline
        INNER JOIN complaints ON complaint_timeline.complaintLocalId = complaints.localId
        WHERE complaints.ownerUserId = :ownerUserId
          AND (complaints.localId = :complaintId OR complaints.remoteId = :complaintId)
        ORDER BY complaint_timeline.createdAt ASC
        """
    )
    fun observeTimelineForComplaint(complaintId: String, ownerUserId: String): Flow<List<TimelineEntity>>

    @Query(
        """
        SELECT complaint_timeline.* FROM complaint_timeline
        INNER JOIN complaints ON complaint_timeline.complaintLocalId = complaints.localId
        WHERE complaints.ownerUserId = :ownerUserId
          AND (complaints.localId = :complaintId OR complaints.remoteId = :complaintId)
        ORDER BY complaint_timeline.createdAt ASC
        """
    )
    suspend fun getTimelineForComplaint(complaintId: String, ownerUserId: String): List<TimelineEntity>

    @Query("DELETE FROM complaint_timeline WHERE complaintLocalId = :complaintLocalId")
    suspend fun deleteForComplaint(complaintLocalId: String)

    /**
     * Atomically replaces all timeline rows for [complaintLocalId] while deduplicating
     * entries sharing a remote subdocument ID or local ID.
     */
    @Transaction
    suspend fun replaceTimelineSafely(complaintLocalId: String, entries: List<TimelineEntity>) {
        deleteForComplaint(complaintLocalId)
        val deduplicated = entries
            .map { if (it.complaintLocalId == complaintLocalId) it else it.copy(complaintLocalId = complaintLocalId) }
            .distinctBy { entry ->
                val remote = entry.remoteId?.takeIf { it.isNotBlank() }
                remote ?: "${entry.localId}:${entry.status.name}:${entry.createdAt}"
            }
        if (deduplicated.isNotEmpty()) {
            upsertEntries(deduplicated)
        }
    }
}
