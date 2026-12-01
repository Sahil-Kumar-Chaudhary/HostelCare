package com.hostelcare.app.data.local.mapper

import com.hostelcare.app.data.local.LocalPhotoStorage
import com.hostelcare.app.data.local.entity.ComplaintEntity
import com.hostelcare.app.data.local.entity.ComplaintWithTimeline
import com.hostelcare.app.data.local.entity.NotificationEntity
import com.hostelcare.app.data.local.entity.TimelineEntity
import com.hostelcare.app.data.local.entity.UserProfileEntity
import com.hostelcare.app.data.model.Complaint
import com.hostelcare.app.data.model.ComplaintCategory
import com.hostelcare.app.data.model.ComplaintPriority
import com.hostelcare.app.data.model.ComplaintStatus
import com.hostelcare.app.data.model.Notification
import com.hostelcare.app.data.model.NotificationType
import com.hostelcare.app.data.model.Role
import com.hostelcare.app.data.model.SyncStatus
import com.hostelcare.app.data.model.TimelineItem
import com.hostelcare.app.data.model.User
import com.hostelcare.app.data.remote.InAppNotificationItem
import com.hostelcare.app.data.remote.NetworkComplaint
import com.hostelcare.app.data.remote.NetworkTimeline
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.UUID

/**
 * Safe mapping functions between Network DTOs, Room entities, and Domain models.
 */
object HostelCareMappers {

    fun ComplaintEntity.toDomain(timeline: List<TimelineEntity> = emptyList()): Complaint {
        val effectiveId = remoteId?.takeIf { it.isNotBlank() } ?: localId
        val preferredPhoto = localPhotoPath?.takeIf { it.isNotBlank() } ?: remotePhotoRef
        return Complaint(
            id = effectiveId,
            ticketId = ticketId,
            title = title,
            description = description,
            category = category,
            priority = priority,
            hostelBlock = hostelBlock,
            roomNumber = roomNumber,
            photoUri = preferredPhoto,
            status = status,
            createdAt = createdAt,
            studentId = studentId,
            assignedStaffId = assignedStaffId,
            resolutionNote = resolutionNote,
            feedbackRating = feedbackRating,
            feedbackNote = feedbackNote,
            aiSummary = aiSummary,
            aiStatus = aiStatus,
            aiProvider = aiProvider,
            hostelName = hostelName,
            updatedAt = updatedAt,
            completionPhotoUri = completionPhotoRef,
            assignmentInstructions = assignmentInstructions,
            workNotes = workNotes,
            timeline = timeline.sortedBy { it.createdAt }.map { it.toDomain() },
            localId = localId,
            clientRequestId = clientRequestId,
            syncStatus = syncStatus,
            syncError = syncError,
            lastSyncedAt = lastSyncedAt
        )
    }

    fun ComplaintWithTimeline.toDomain(): Complaint {
        return complaint.toDomain(timeline)
    }

    fun Complaint.toEntity(
        ownerUserId: String,
        existingEntity: ComplaintEntity? = null,
        resolvedLocalPhotoPath: String? = null,
        syncStatusOverride: SyncStatus? = null,
        now: Long = System.currentTimeMillis()
    ): ComplaintEntity {
        val stableLocalId = existingEntity?.localId
            ?: localId.takeIf { it.isNotBlank() }
            ?: id.takeIf { it.isNotBlank() }
            ?: UUID.randomUUID().toString()
        val existingRemoteId = existingEntity?.remoteId
        val resolvedRemoteId = existingRemoteId
            ?: id.takeIf { it.isNotBlank() && it != stableLocalId }

        val nonBase64RemotePhoto = photoUri
            ?.trim()
            ?.takeIf { it.isNotBlank() && !LocalPhotoStorage.isDataUri(it) && !it.startsWith("/") && !it.startsWith("file://") }

        val finalLocalPhotoPath = resolvedLocalPhotoPath
            ?: photoUri?.takeIf { it.startsWith("/") || it.startsWith("file://") }?.removePrefix("file://")
            ?: existingEntity?.localPhotoPath

        val finalRemotePhotoRef = nonBase64RemotePhoto ?: existingEntity?.remotePhotoRef

        val nonBase64CompletionRef = completionPhotoUri
            ?.trim()
            ?.takeIf { it.isNotBlank() && !LocalPhotoStorage.isDataUri(it) }
            ?: existingEntity?.completionPhotoRef

        return ComplaintEntity(
            localId = stableLocalId,
            remoteId = resolvedRemoteId,
            clientRequestId = existingEntity?.clientRequestId ?: clientRequestId,
            ownerUserId = ownerUserId,
            studentId = studentId.ifBlank { existingEntity?.studentId.orEmpty() },
            ticketId = ticketId.ifBlank { existingEntity?.ticketId.orEmpty() },
            title = title,
            description = description,
            category = category,
            priority = priority,
            hostelName = hostelName.ifBlank { existingEntity?.hostelName.orEmpty() },
            hostelBlock = hostelBlock,
            roomNumber = roomNumber,
            localPhotoPath = finalLocalPhotoPath,
            remotePhotoRef = finalRemotePhotoRef,
            hasRemotePhoto = !finalRemotePhotoRef.isNullOrBlank() ||
                LocalPhotoStorage.isDataUri(photoUri) ||
                existingEntity?.hasRemotePhoto == true,
            completionPhotoRef = nonBase64CompletionRef,
            aiSummary = aiSummary,
            aiStatus = aiStatus,
            aiProvider = aiProvider,
            status = status,
            assignedStaffId = assignedStaffId,
            assignmentInstructions = assignmentInstructions ?: existingEntity?.assignmentInstructions,
            workNotes = workNotes ?: existingEntity?.workNotes,
            resolutionNote = resolutionNote ?: existingEntity?.resolutionNote,
            feedbackRating = feedbackRating ?: existingEntity?.feedbackRating,
            feedbackNote = feedbackNote ?: existingEntity?.feedbackNote,
            syncStatus = syncStatusOverride ?: syncStatus,
            syncError = syncError,
            syncAttempts = existingEntity?.syncAttempts ?: 0,
            createdAt = createdAt,
            updatedAt = maxOf(updatedAt, now),
            lastSyncedAt = lastSyncedAt ?: existingEntity?.lastSyncedAt
        )
    }

    fun TimelineEntity.toDomain(): TimelineItem {
        return TimelineItem(
            id = localId,
            remoteId = remoteId,
            status = status,
            note = note,
            updatedByName = updatedByName,
            updatedByRole = updatedByRole,
            createdAt = createdAt
        )
    }

    fun TimelineItem.toEntity(complaintLocalId: String): TimelineEntity {
        return TimelineEntity(
            localId = id.ifBlank { UUID.randomUUID().toString() },
            remoteId = remoteId,
            complaintLocalId = complaintLocalId,
            status = status,
            note = note,
            updatedByName = updatedByName,
            updatedByRole = updatedByRole,
            createdAt = createdAt
        )
    }

    fun NetworkTimeline.toEntity(
        complaintLocalId: String,
        fallbackStatus: ComplaintStatus = ComplaintStatus.SUBMITTED,
        fallbackCreatedAt: Long = System.currentTimeMillis(),
        index: Int = 0
    ): TimelineEntity {
        val (byName, byRole) = NetworkComplaint.extractTimelineActor(this)
        val parsedStatus = parseStatus(status, fallbackStatus)
        val parsedTime = NetworkComplaint.parseIsoUtcMillis(createdAt, fallback = fallbackCreatedAt)
        val cleanRemoteId = id?.takeIf { it.isNotBlank() }
        val deterministicLocalId = if (cleanRemoteId != null) {
            "tl_${complaintLocalId}_$cleanRemoteId"
        } else {
            "tl_${complaintLocalId}_${index}_${parsedStatus.name}_$parsedTime"
        }
        return TimelineEntity(
            localId = deterministicLocalId,
            remoteId = cleanRemoteId,
            complaintLocalId = complaintLocalId,
            status = parsedStatus,
            note = note ?: "",
            updatedByName = byName,
            updatedByRole = byRole,
            createdAt = parsedTime
        )
    }

    fun NetworkComplaint.toEntity(
        ownerUserId: String,
        existingEntity: ComplaintEntity? = null,
        resolvedLocalPhotoPath: String? = existingEntity?.localPhotoPath,
        resolvedRemotePhotoRef: String? = photoUrl?.trim()?.takeIf {
            it.isNotBlank() && !LocalPhotoStorage.isDataUri(it)
        },
        syncedAt: Long = System.currentTimeMillis()
    ): ComplaintEntity {
        val stableLocalId = existingEntity?.localId ?: id.ifBlank { UUID.randomUUID().toString() }
        val createdMillis = NetworkComplaint.parseIsoUtcMillis(createdAt)
        val updatedMillis = NetworkComplaint.parseIsoUtcMillis(updatedAt, fallback = createdMillis)

        return ComplaintEntity(
            localId = stableLocalId,
            remoteId = id,
            clientRequestId = this.clientRequestId?.takeIf { it.isNotBlank() } ?: existingEntity?.clientRequestId ?: id,
            ownerUserId = ownerUserId.ifBlank { student },
            studentId = student.ifBlank { existingEntity?.studentId.orEmpty() },
            ticketId = ticketId ?: existingEntity?.ticketId.orEmpty(),
            title = title,
            description = description,
            category = parseCategory(category),
            priority = parsePriority(priority),
            hostelName = hostelName ?: existingEntity?.hostelName.orEmpty(),
            hostelBlock = hostelBlock,
            roomNumber = roomNumber,
            localPhotoPath = resolvedLocalPhotoPath ?: existingEntity?.localPhotoPath,
            remotePhotoRef = resolvedRemotePhotoRef,
            hasRemotePhoto = !photoUrl.isNullOrBlank() || !resolvedLocalPhotoPath.isNullOrBlank(),
            completionPhotoRef = completionPhotoUrl?.takeUnless { LocalPhotoStorage.isDataUri(it) }
                ?: existingEntity?.completionPhotoRef,
            aiSummary = aiSummary,
            aiStatus = aiStatus,
            aiProvider = aiProvider,
            status = parseStatus(status),
            assignedStaffId = assignedStaff,
            assignmentInstructions = assignmentInstructions ?: existingEntity?.assignmentInstructions,
            workNotes = workNotes ?: existingEntity?.workNotes,
            resolutionNote = resolutionNote ?: existingEntity?.resolutionNote,
            feedbackRating = feedbackRating ?: existingEntity?.feedbackRating,
            feedbackNote = feedbackNote ?: existingEntity?.feedbackNote,
            syncStatus = SyncStatus.SYNCED,
            syncError = null,
            syncAttempts = existingEntity?.syncAttempts ?: 0,
            createdAt = createdMillis,
            updatedAt = updatedMillis,
            lastSyncedAt = syncedAt
        )
    }

    fun UserProfileEntity.toDomain(): User {
        return User(
            id = userId,
            name = name,
            email = email,
            studentId = studentId,
            staffId = staffId,
            wardenId = wardenId,
            gender = gender,
            phone = phone,
            collegeName = collegeName,
            course = course,
            currentYear = currentYear,
            semester = semester,
            hostelName = hostelName,
            hostelBlock = hostelBlock,
            roomNumber = roomNumber,
            profilePhotoUri = profilePhotoRef,
            role = role,
            isChiefWarden = isChiefWarden
        )
    }

    fun User.toEntity(
        isActiveSession: Boolean = true,
        resolvedPhotoRef: String? = profilePhotoUri?.takeUnless { LocalPhotoStorage.isDataUri(it) },
        cachedAt: Long = System.currentTimeMillis()
    ): UserProfileEntity {
        return UserProfileEntity(
            userId = id,
            name = name,
            email = email,
            studentId = studentId,
            staffId = staffId,
            wardenId = wardenId,
            gender = gender,
            phone = phone,
            collegeName = collegeName,
            course = course,
            currentYear = currentYear,
            semester = semester,
            hostelName = hostelName,
            hostelBlock = hostelBlock,
            roomNumber = roomNumber,
            profilePhotoRef = resolvedPhotoRef,
            hasProfilePhoto = !profilePhotoUri.isNullOrBlank() || !resolvedPhotoRef.isNullOrBlank(),
            role = role,
            isChiefWarden = isChiefWarden,
            isActiveSession = isActiveSession,
            cachedAt = cachedAt
        )
    }

    fun parseCategory(raw: String?): ComplaintCategory {
        if (raw.isNullOrBlank()) return ComplaintCategory.OTHER
        val normalized = raw.trim().uppercase()
        return runCatching { ComplaintCategory.valueOf(normalized) }
            .getOrDefault(ComplaintCategory.OTHER)
    }

    fun parsePriority(raw: String?): ComplaintPriority {
        if (raw.isNullOrBlank()) return ComplaintPriority.MEDIUM
        val normalized = raw.trim().uppercase()
        return runCatching { ComplaintPriority.valueOf(normalized) }
            .getOrDefault(ComplaintPriority.MEDIUM)
    }

    fun parseStatus(
        raw: String?,
        fallback: ComplaintStatus = ComplaintStatus.SUBMITTED
    ): ComplaintStatus {
        if (raw.isNullOrBlank()) return fallback
        val normalized = raw.trim().uppercase()
        return runCatching { ComplaintStatus.valueOf(normalized) }
            .getOrDefault(fallback)
    }

    fun parseRole(raw: String?): Role {
        if (raw.isNullOrBlank()) return Role.STUDENT
        return when (val normalized = raw.trim().uppercase()) {
            "ADMIN" -> Role.STAFF
            else -> runCatching { Role.valueOf(normalized) }.getOrDefault(Role.STUDENT)
        }
    }

    fun NotificationEntity.toDomain(): Notification {
        return Notification(
            id = remoteId?.takeIf { it.isNotBlank() } ?: localId,
            userId = ownerUserId,
            complaintId = complaintId,
            type = type,
            title = title,
            message = message,
            createdAt = createdAt,
            isRead = isRead
        )
    }

    fun NotificationEntity.toInAppNotificationItem(): InAppNotificationItem {
        return InAppNotificationItem(
            id = remoteId?.takeIf { it.isNotBlank() } ?: localId,
            title = title,
            message = message,
            type = type.toBackendType(),
            complaintId = complaintId,
            isRead = isRead,
            createdAt = formatIsoUtcMillis(createdAt)
        )
    }

    fun InAppNotificationItem.toEntity(
        ownerUserId: String,
        existingEntity: NotificationEntity? = null,
        syncedAt: Long = System.currentTimeMillis()
    ): NotificationEntity {
        val cleanRemoteId = id.trim()
        val stableLocalId = existingEntity?.localId
            ?: cleanRemoteId.takeIf { it.isNotBlank() }
            ?: UUID.randomUUID().toString()
        val createdMillis = if (createdAt.isNullOrBlank()) {
            existingEntity?.createdAt ?: syncedAt
        } else {
            NetworkComplaint.parseIsoUtcMillis(
                createdAt,
                fallback = existingEntity?.createdAt ?: syncedAt
            )
        }
        return NotificationEntity(
            localId = stableLocalId,
            remoteId = cleanRemoteId.takeIf { it.isNotBlank() } ?: existingEntity?.remoteId,
            ownerUserId = ownerUserId,
            title = title,
            message = message,
            type = NotificationType.fromBackendType(type),
            complaintId = complaintId?.takeIf { it.isNotBlank() },
            isRead = isRead,
            createdAt = createdMillis,
            updatedAt = syncedAt
        )
    }

    internal fun formatIsoUtcMillis(millis: Long): String {
        val formatter = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", Locale.US).apply {
            timeZone = TimeZone.getTimeZone("UTC")
        }
        return formatter.format(Date(millis))
    }
}
