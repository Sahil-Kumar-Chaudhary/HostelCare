package com.hostelcare.app.data.local.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Upsert
import com.hostelcare.app.data.local.entity.NotificationEntity
import kotlinx.coroutines.flow.Flow

/**
 * Room DAO providing owner-scoped Flow observations and notification state updates.
 */
@Dao
interface NotificationDao {

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insert(notification: NotificationEntity): Long

    @Upsert
    suspend fun upsert(notification: NotificationEntity)

    @Upsert
    suspend fun upsertAll(notifications: List<NotificationEntity>)

    @Query("SELECT * FROM notifications WHERE ownerUserId = :ownerUserId ORDER BY createdAt DESC, updatedAt DESC")
    fun observeByOwner(ownerUserId: String): Flow<List<NotificationEntity>>

    @Query("SELECT * FROM notifications WHERE ownerUserId = :ownerUserId AND isRead = 0 ORDER BY createdAt DESC, updatedAt DESC")
    fun observeUnreadByOwner(ownerUserId: String): Flow<List<NotificationEntity>>

    @Query("SELECT COUNT(*) FROM notifications WHERE ownerUserId = :ownerUserId AND isRead = 0")
    fun observeUnreadCountByOwner(ownerUserId: String): Flow<Int>

    @Query("SELECT * FROM notifications WHERE ownerUserId = :ownerUserId ORDER BY createdAt DESC, updatedAt DESC")
    suspend fun getAllByOwner(ownerUserId: String): List<NotificationEntity>

    @Query("SELECT COUNT(*) FROM notifications WHERE ownerUserId = :ownerUserId")
    suspend fun getCountByOwner(ownerUserId: String): Int

    @Query("SELECT * FROM notifications WHERE remoteId = :remoteId AND ownerUserId = :ownerUserId LIMIT 1")
    suspend fun findByRemoteIdAndOwner(remoteId: String, ownerUserId: String): NotificationEntity?

    @Query("SELECT * FROM notifications WHERE (localId = :id OR remoteId = :id) AND ownerUserId = :ownerUserId LIMIT 1")
    suspend fun findByIdAndOwner(id: String, ownerUserId: String): NotificationEntity?

    @Query(
        "UPDATE notifications SET isRead = :isRead, updatedAt = :updatedAt " +
            "WHERE (localId = :id OR remoteId = :id) AND ownerUserId = :ownerUserId"
    )
    suspend fun updateReadStatus(
        id: String,
        ownerUserId: String,
        isRead: Boolean,
        updatedAt: Long = System.currentTimeMillis()
    ): Int

    @Query(
        "UPDATE notifications SET isRead = 1, updatedAt = :updatedAt " +
            "WHERE ownerUserId = :ownerUserId AND isRead = 0"
    )
    suspend fun markAllAsRead(
        ownerUserId: String,
        updatedAt: Long = System.currentTimeMillis()
    ): Int

    /**
     * Explicit retention-only cleanup helper for pruning notifications older than [olderThanMillis]
     * for a specific user; not invoked during ordinary API refreshes or failures.
     */
    @Query("DELETE FROM notifications WHERE ownerUserId = :ownerUserId AND createdAt < :olderThanMillis")
    suspend fun deleteOlderThanForOwner(ownerUserId: String, olderThanMillis: Long): Int
}
