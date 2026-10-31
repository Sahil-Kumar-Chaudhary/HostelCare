package com.hostelcare.app.data.local.entity

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey
import com.hostelcare.app.data.model.ComplaintStatus
import java.util.UUID

/**
 * Room entity storing an individual lifecycle status event for a parent [ComplaintEntity].
 *
 * Linked to [ComplaintEntity.localId] with [ForeignKey.CASCADE] so deleting a local complaint
 * automatically deletes its timeline history without orphaned rows.
 */
@Entity(
    tableName = "complaint_timeline",
    foreignKeys = [
        ForeignKey(
            entity = ComplaintEntity::class,
            parentColumns = ["localId"],
            childColumns = ["complaintLocalId"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [
        Index(value = ["complaintLocalId"]),
        Index(value = ["complaintLocalId", "remoteId"], unique = true)
    ]
)
data class TimelineEntity(
    @PrimaryKey
    val localId: String = UUID.randomUUID().toString(),
    val remoteId: String? = null,
    val complaintLocalId: String,
    val status: ComplaintStatus,
    val note: String = "",
    val updatedByName: String? = null,
    val updatedByRole: String? = null,
    val createdAt: Long = System.currentTimeMillis()
)
