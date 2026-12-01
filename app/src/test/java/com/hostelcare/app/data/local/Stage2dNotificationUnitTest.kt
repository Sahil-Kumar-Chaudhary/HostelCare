package com.hostelcare.app.data.local

import com.hostelcare.app.data.local.entity.NotificationEntity
import com.hostelcare.app.data.local.mapper.HostelCareMappers.toDomain
import com.hostelcare.app.data.local.mapper.HostelCareMappers.toEntity
import com.hostelcare.app.data.local.mapper.HostelCareMappers.toInAppNotificationItem
import com.hostelcare.app.data.model.NotificationType
import com.hostelcare.app.data.remote.InAppNotificationItem
import com.hostelcare.app.data.remote.NetworkComplaint
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class Stage2dNotificationUnitTest {

    private val converters = HostelCareTypeConverters()

    @Test
    fun notificationTypeConverter_roundTripsAllEnumValuesAndBackendStrings() {
        NotificationType.entries.forEach { enumVal ->
            val stored = converters.fromNotificationType(enumVal)
            assertEquals(enumVal.name, stored)
            assertEquals(enumVal, converters.toNotificationType(stored))
        }

        val backendTypes = listOf(
            "complaint_created",
            "complaint_priority",
            "complaint_assigned",
            "work_started",
            "work_submitted",
            "completion_requested",
            "complaint_resolved",
            "complaint_reopened",
            "status_updated",
            "complaint_withdrawn",
            "system"
        )
        backendTypes.forEach { raw ->
            val parsed = converters.toNotificationType(raw)
            assertEquals(raw, parsed.toBackendType())
        }

        assertEquals(NotificationType.SYSTEM, converters.toNotificationType(null))
        assertEquals(NotificationType.SYSTEM, converters.toNotificationType("UNKNOWN_EVENT"))
        assertEquals(NotificationType.SYSTEM.name, converters.fromNotificationType(null))
    }

    @Test
    fun notificationMappers_preserveExistingLocalIdTimestampsAndFields() {
        val existing = NotificationEntity(
            localId = "stable-local-notif-1",
            remoteId = "srv-notif-100",
            ownerUserId = "student-1",
            title = "Old Title",
            message = "Old Body",
            type = NotificationType.COMPLAINT_CREATED,
            complaintId = "cmp-55",
            isRead = false,
            createdAt = 1_700_000_000_000L,
            updatedAt = 1_700_000_000_000L
        )

        val remote = InAppNotificationItem(
            id = "srv-notif-100",
            title = "Complaint Assigned",
            message = "Staff assigned to your issue",
            type = "complaint_assigned",
            complaintId = "cmp-55",
            isRead = true,
            createdAt = "2026-11-20T14:30:00.000Z"
        )

        val updated = with(com.hostelcare.app.data.local.mapper.HostelCareMappers) {
            remote.toEntity(
                ownerUserId = "student-1",
                existingEntity = existing,
                syncedAt = 1_800_000_000_000L
            )
        }

        assertEquals("stable-local-notif-1", updated.localId)
        assertEquals("srv-notif-100", updated.remoteId)
        assertEquals("student-1", updated.ownerUserId)
        assertEquals(NotificationType.COMPLAINT_ASSIGNED, updated.type)
        assertTrue(updated.isRead)
        assertEquals("cmp-55", updated.complaintId)
        assertEquals(NetworkComplaint.parseIsoUtcMillis("2026-11-20T14:30:00.000Z"), updated.createdAt)
        assertEquals(1_800_000_000_000L, updated.updatedAt)

        val itemOut = with(com.hostelcare.app.data.local.mapper.HostelCareMappers) {
            updated.toInAppNotificationItem()
        }
        assertEquals("srv-notif-100", itemOut.id)
        assertEquals("complaint_assigned", itemOut.type)
        assertTrue(itemOut.isRead)
        assertNotNull(itemOut.createdAt)
        assertEquals(
            updated.createdAt,
            NetworkComplaint.parseIsoUtcMillis(itemOut.createdAt)
        )

        val domainOut = with(com.hostelcare.app.data.local.mapper.HostelCareMappers) {
            existing.toDomain()
        }
        assertEquals("srv-notif-100", domainOut.id)
        assertEquals("student-1", domainOut.userId)
        assertFalse(domainOut.isRead)

        // Blank complaintId normalizes cleanly to null
        val noComplaintItem = InAppNotificationItem(
            id = "srv-notif-101",
            title = "System Notice",
            message = "Maintenance window tonight",
            type = "system",
            complaintId = "",
            isRead = false,
            createdAt = null
        )
        val noComplaintEntity = with(com.hostelcare.app.data.local.mapper.HostelCareMappers) {
            noComplaintItem.toEntity(ownerUserId = "student-1", syncedAt = 5000L)
        }
        assertNull(noComplaintEntity.complaintId)
        assertEquals(NotificationType.SYSTEM, noComplaintEntity.type)
        assertEquals(5000L, noComplaintEntity.createdAt)
    }
}
