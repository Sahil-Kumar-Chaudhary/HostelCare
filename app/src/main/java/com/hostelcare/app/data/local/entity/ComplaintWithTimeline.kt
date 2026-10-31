package com.hostelcare.app.data.local.entity

import androidx.room.Embedded
import androidx.room.Relation

/**
 * Relational Room projection joining one [ComplaintEntity] with all of its [TimelineEntity] rows.
 */
data class ComplaintWithTimeline(
    @Embedded
    val complaint: ComplaintEntity,
    @Relation(
        parentColumn = "localId",
        entityColumn = "complaintLocalId"
    )
    val timeline: List<TimelineEntity>
)
