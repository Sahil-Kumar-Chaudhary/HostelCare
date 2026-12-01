package com.hostelcare.app.data.local.entity

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import com.hostelcare.app.data.model.NotificationType
import java.util.UUID

/**
 * Room entity caching notifications scoped strictly by [ownerUserId] for offline access.
 *
 * Uses [localId] as an immutable local primary key and a composite unique index on
 * `(ownerUserId, remoteId)` so repeated backend refreshes update existing records cleanly
 * without duplicate rows or cross-account leakage. Never stores secrets or JWTs.
 */
@Entity(
    tableName = "notifications",
    indices = [
        Index(value = ["ownerUserId", "remoteId"], unique = true),
        Index(value = ["ownerUserId"]),
        Index(value = ["ownerUserId", "isRead"]),
        Index(value = ["ownerUserId", "createdAt"])
    ]
)
data class NotificationEntity(
    @PrimaryKey
    val localId: String = UUID.randomUUID().toString(),
    val remoteId: String? = null,
    val ownerUserId: String,
    val title: String,
    val message: String,
    val type: NotificationType = NotificationType.SYSTEM,
    val complaintId: String? = null,
    val isRead: Boolean = false,
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = createdAt
)
