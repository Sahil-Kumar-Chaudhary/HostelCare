package com.hostelcare.app.data.local

import androidx.room.TypeConverter
import com.hostelcare.app.data.model.ComplaintCategory
import com.hostelcare.app.data.model.ComplaintPriority
import com.hostelcare.app.data.model.ComplaintStatus
import com.hostelcare.app.data.model.NotificationType
import com.hostelcare.app.data.model.Role
import com.hostelcare.app.data.model.SyncStatus

/**
 * Room TypeConverters serializing HostelCare domain enums as stable uppercase strings
 * with defensive fallbacks for unknown or legacy database values.
 */
class HostelCareTypeConverters {

    @TypeConverter
    fun fromComplaintStatus(status: ComplaintStatus?): String {
        return (status ?: ComplaintStatus.SUBMITTED).name
    }

    @TypeConverter
    fun toComplaintStatus(value: String?): ComplaintStatus {
        if (value.isNullOrBlank()) return ComplaintStatus.SUBMITTED
        return runCatching {
            ComplaintStatus.valueOf(value.trim().uppercase())
        }.getOrDefault(ComplaintStatus.SUBMITTED)
    }

    @TypeConverter
    fun fromComplaintPriority(priority: ComplaintPriority?): String {
        return (priority ?: ComplaintPriority.MEDIUM).name
    }

    @TypeConverter
    fun toComplaintPriority(value: String?): ComplaintPriority {
        if (value.isNullOrBlank()) return ComplaintPriority.MEDIUM
        return runCatching {
            ComplaintPriority.valueOf(value.trim().uppercase())
        }.getOrDefault(ComplaintPriority.MEDIUM)
    }

    @TypeConverter
    fun fromComplaintCategory(category: ComplaintCategory?): String {
        return (category ?: ComplaintCategory.OTHER).name
    }

    @TypeConverter
    fun toComplaintCategory(value: String?): ComplaintCategory {
        if (value.isNullOrBlank()) return ComplaintCategory.OTHER
        return runCatching {
            ComplaintCategory.valueOf(value.trim().uppercase())
        }.getOrDefault(ComplaintCategory.OTHER)
    }

    @TypeConverter
    fun fromSyncStatus(syncStatus: SyncStatus?): String {
        return (syncStatus ?: SyncStatus.PENDING).name
    }

    @TypeConverter
    fun toSyncStatus(value: String?): SyncStatus {
        if (value.isNullOrBlank()) return SyncStatus.PENDING
        return runCatching {
            SyncStatus.valueOf(value.trim().uppercase())
        }.getOrDefault(SyncStatus.PENDING)
    }

    @TypeConverter
    fun fromRole(role: Role?): String {
        return (role ?: Role.STUDENT).name
    }

    @TypeConverter
    fun toRole(value: String?): Role {
        if (value.isNullOrBlank()) return Role.STUDENT
        return when (val normalized = value.trim().uppercase()) {
            "ADMIN" -> Role.STAFF
            else -> runCatching {
                Role.valueOf(normalized)
            }.getOrDefault(Role.STUDENT)
        }
    }

    @TypeConverter
    fun fromNotificationType(type: NotificationType?): String {
        return (type ?: NotificationType.SYSTEM).name
    }

    @TypeConverter
    fun toNotificationType(value: String?): NotificationType {
        return NotificationType.fromBackendType(value)
    }
}
