package com.hostelcare.app.data.local.entity

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import com.hostelcare.app.data.model.ComplaintCategory
import com.hostelcare.app.data.model.ComplaintPriority
import com.hostelcare.app.data.model.ComplaintStatus
import com.hostelcare.app.data.model.SyncStatus
import java.util.UUID

/**
 * Room entity persisting student complaints locally for offline-first access and background sync.
 *
 * Uses [localId] as an immutable client-generated UUID primary key so navigation routes and
 * child timeline foreign keys remain stable before and after server synchronization assigns
 * [remoteId] and [ticketId]. Large image payloads must be stored as files referenced via
 * [localPhotoPath] rather than inline Base64 blobs.
 */
@Entity(
    tableName = "complaints",
    indices = [
        Index(value = ["remoteId"], unique = true),
        Index(value = ["clientRequestId"], unique = true),
        Index(value = ["ownerUserId"]),
        Index(value = ["syncStatus"])
    ]
)
data class ComplaintEntity(
    @PrimaryKey
    val localId: String = UUID.randomUUID().toString(),
    val remoteId: String? = null,
    val clientRequestId: String = UUID.randomUUID().toString(),
    val ownerUserId: String,
    val studentId: String = "",
    val ticketId: String = "",
    val title: String,
    val description: String,
    val category: ComplaintCategory = ComplaintCategory.OTHER,
    val priority: ComplaintPriority = ComplaintPriority.MEDIUM,
    val hostelName: String = "",
    val hostelBlock: String,
    val roomNumber: String,
    val localPhotoPath: String? = null,
    val remotePhotoRef: String? = null,
    val hasRemotePhoto: Boolean = false,
    val completionPhotoRef: String? = null,
    val aiSummary: String? = null,
    val aiStatus: String? = null,
    val aiProvider: String? = null,
    val status: ComplaintStatus = ComplaintStatus.SUBMITTED,
    val assignedStaffId: String? = null,
    val assignmentInstructions: String? = null,
    val workNotes: String? = null,
    val resolutionNote: String? = null,
    val feedbackRating: Int? = null,
    val feedbackNote: String? = null,
    val syncStatus: SyncStatus = SyncStatus.PENDING,
    val syncError: String? = null,
    val syncAttempts: Int = 0,
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = createdAt,
    val lastSyncedAt: Long? = null
)
