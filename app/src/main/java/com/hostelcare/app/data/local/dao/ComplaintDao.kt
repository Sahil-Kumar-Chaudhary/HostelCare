package com.hostelcare.app.data.local.dao

import androidx.room.Dao
import androidx.room.Delete
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Update
import androidx.room.Upsert
import com.hostelcare.app.data.local.entity.ComplaintEntity
import com.hostelcare.app.data.local.entity.ComplaintWithTimeline
import com.hostelcare.app.data.model.SyncStatus
import kotlinx.coroutines.flow.Flow

/**
 * Room DAO providing reactive Flow queries and transactional CRUD operations for [ComplaintEntity].
 */
@Dao
interface ComplaintDao {

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insert(complaint: ComplaintEntity): Long

    @Update
    suspend fun update(complaint: ComplaintEntity): Int

    /**
     * Uses Room's @Upsert instead of OnConflictStrategy.REPLACE so updating an existing parent
     * complaint row does not trigger SQLite DELETE+INSERT cascade deletion on child timeline rows.
     */
    @Upsert
    suspend fun upsert(complaint: ComplaintEntity)

    @Upsert
    suspend fun upsertAll(complaints: List<ComplaintEntity>)

    @Delete
    suspend fun delete(complaint: ComplaintEntity): Int

    @Query("DELETE FROM complaints WHERE localId = :localId")
    suspend fun deleteByLocalId(localId: String): Int

    @Query("SELECT * FROM complaints WHERE ownerUserId = :ownerUserId ORDER BY createdAt DESC")
    fun observeByOwner(ownerUserId: String): Flow<List<ComplaintEntity>>

    @Query("SELECT * FROM complaints WHERE localId = :localId LIMIT 1")
    fun observeByLocalId(localId: String): Flow<ComplaintEntity?>

    @Query("SELECT * FROM complaints WHERE remoteId = :remoteId LIMIT 1")
    fun observeByRemoteId(remoteId: String): Flow<ComplaintEntity?>

    @Transaction
    @Query("SELECT * FROM complaints WHERE ownerUserId = :ownerUserId ORDER BY createdAt DESC")
    fun observeWithTimelineByOwner(ownerUserId: String): Flow<List<ComplaintWithTimeline>>

    @Transaction
    @Query("SELECT * FROM complaints WHERE localId = :localId LIMIT 1")
    fun observeWithTimelineByLocalId(localId: String): Flow<ComplaintWithTimeline?>

    @Transaction
    @Query("SELECT * FROM complaints WHERE remoteId = :remoteId LIMIT 1")
    fun observeWithTimelineByRemoteId(remoteId: String): Flow<ComplaintWithTimeline?>

    @Transaction
    @Query("SELECT * FROM complaints WHERE localId = :id OR remoteId = :id LIMIT 1")
    fun observeWithTimelineById(id: String): Flow<ComplaintWithTimeline?>

    @Query("SELECT * FROM complaints WHERE localId = :localId LIMIT 1")
    suspend fun getByLocalId(localId: String): ComplaintEntity?

    @Query("SELECT * FROM complaints WHERE remoteId = :remoteId LIMIT 1")
    suspend fun getByRemoteId(remoteId: String): ComplaintEntity?

    @Query("SELECT * FROM complaints WHERE localId = :id OR remoteId = :id LIMIT 1")
    suspend fun getById(id: String): ComplaintEntity?

    @Transaction
    @Query("SELECT * FROM complaints WHERE localId = :id OR remoteId = :id LIMIT 1")
    suspend fun getWithTimelineById(id: String): ComplaintWithTimeline?

    @Query("SELECT * FROM complaints WHERE ownerUserId = :ownerUserId ORDER BY createdAt DESC")
    suspend fun getAllByOwner(ownerUserId: String): List<ComplaintEntity>

    @Query("SELECT COUNT(*) FROM complaints WHERE ownerUserId = :ownerUserId AND syncStatus IN ('PENDING', 'FAILED')")
    fun observePendingSyncCount(ownerUserId: String): Flow<Int>

    @Query("SELECT COUNT(*) FROM complaints WHERE ownerUserId = :ownerUserId AND syncStatus IN ('PENDING', 'FAILED')")
    suspend fun getPendingSyncCount(ownerUserId: String): Int

    @Query("SELECT * FROM complaints WHERE ownerUserId = :ownerUserId AND syncStatus IN ('PENDING', 'FAILED') ORDER BY createdAt ASC")
    suspend fun getPendingSyncComplaints(ownerUserId: String): List<ComplaintEntity>

    @Query("UPDATE complaints SET syncStatus = :syncStatus, syncError = :syncError, syncAttempts = :attempts, updatedAt = :updatedAt WHERE localId = :localId")
    suspend fun updateSyncState(
        localId: String,
        syncStatus: SyncStatus,
        syncError: String?,
        attempts: Int,
        updatedAt: Long
    )

    @Query("DELETE FROM complaints WHERE ownerUserId = :ownerUserId AND syncStatus = 'SYNCED'")
    suspend fun deleteSyncedByOwner(ownerUserId: String)

    @Query("DELETE FROM complaints WHERE ownerUserId = :ownerUserId AND syncStatus = 'SYNCED' AND (remoteId IS NULL OR remoteId NOT IN (:activeRemoteIds))")
    suspend fun deleteSyncedNotInRemoteIds(ownerUserId: String, activeRemoteIds: List<String>)
}
