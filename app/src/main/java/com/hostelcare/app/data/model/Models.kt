package com.hostelcare.app.data.model

import java.util.UUID

enum class Role {
    STUDENT,
    WARDEN,
    STAFF;

    companion object {
        @Deprecated("Use STAFF instead", ReplaceWith("Role.STAFF"))
        val ADMIN = STAFF
    }
}

data class User(
    val id: String = UUID.randomUUID().toString(),
    val name: String,
    val email: String,
    val studentId: String = "",
    val staffId: String = "",
    val wardenId: String = "",
    val gender: String = "",
    val phone: String = "",
    val collegeName: String = "",
    val course: String = "",
    val currentYear: String = "",
    val semester: String = "",
    val hostelName: String = "",
    val hostelBlock: String = "",
    val roomNumber: String = "",
    val profilePhotoUri: String? = null,
    val role: Role = Role.STUDENT,
    val isChiefWarden: Boolean = false
)

enum class ComplaintCategory {
    PLUMBING, ELECTRICAL, INTERNET, CLEANING, FURNITURE, CARPENTRY, INFRASTRUCTURE, OTHER
}

enum class ComplaintPriority {
    LOW, MEDIUM, HIGH, EMERGENCY
}

enum class ComplaintStatus {
    SUBMITTED, UNDER_REVIEW, ASSIGNED, IN_PROGRESS, RESOLVED, WITHDRAWN
}

enum class SyncStatus {
    PENDING, SYNCING, SYNCED, FAILED
}

data class TimelineItem(
    val id: String = UUID.randomUUID().toString(),
    val remoteId: String? = null,
    val status: ComplaintStatus,
    val note: String = "",
    val updatedByName: String? = null,
    val updatedByRole: String? = null,
    val createdAt: Long = System.currentTimeMillis()
)

data class Complaint(
    val id: String = UUID.randomUUID().toString(),
    val ticketId: String = "",
    val title: String,
    val description: String,
    val category: ComplaintCategory,
    val priority: ComplaintPriority = ComplaintPriority.LOW,
    val hostelBlock: String,
    val roomNumber: String,
    val photoUri: String? = null,
    val status: ComplaintStatus = ComplaintStatus.SUBMITTED,
    val createdAt: Long = System.currentTimeMillis(),
    val studentId: String,
    val assignedStaffId: String? = null,
    val resolutionNote: String? = null,
    val feedbackRating: Int? = null,
    val feedbackNote: String? = null,
    val aiSummary: String? = null,
    val aiStatus: String? = null,
    val aiProvider: String? = null,
    val hostelName: String = "",
    val updatedAt: Long = createdAt,
    val completionPhotoUri: String? = null,
    val assignmentInstructions: String? = null,
    val workNotes: String? = null,
    val timeline: List<TimelineItem> = emptyList(),
    val localId: String = id,
    val clientRequestId: String = UUID.randomUUID().toString(),
    val syncStatus: SyncStatus = SyncStatus.SYNCED,
    val syncError: String? = null,
    val lastSyncedAt: Long? = null
)

data class Staff(
    val id: String = UUID.randomUUID().toString(),
    val name: String,
    val roleTitle: String,
    val isAvailable: Boolean = true
)

enum class NotificationType {
    SUBMITTED, AI_ANALYSIS_COMPLETED, ASSIGNED, STATUS_UPDATED, IN_PROGRESS, RESOLVED, ADVISORY, WITHDRAWN
}

data class Notification(
    val id: String = UUID.randomUUID().toString(),
    val userId: String,
    val complaintId: String?,
    val type: NotificationType,
    val title: String,
    val message: String,
    val createdAt: Long = System.currentTimeMillis(),
    val isRead: Boolean = false
)

data class AiAnalysisResult(
    val category: ComplaintCategory,
    val priority: ComplaintPriority,
    val summary: String
)