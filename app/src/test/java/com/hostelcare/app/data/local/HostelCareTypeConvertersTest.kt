package com.hostelcare.app.data.local

import com.hostelcare.app.data.local.entity.ComplaintEntity
import com.hostelcare.app.data.local.entity.TimelineEntity
import com.hostelcare.app.data.local.entity.UserProfileEntity
import com.hostelcare.app.data.model.ComplaintCategory
import com.hostelcare.app.data.model.ComplaintPriority
import com.hostelcare.app.data.model.ComplaintStatus
import com.hostelcare.app.data.model.Role
import com.hostelcare.app.data.model.SyncStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HostelCareTypeConvertersTest {

    private val converters = HostelCareTypeConverters()

    @Test
    fun complaintStatus_roundTripsEveryEnumValue() {
        ComplaintStatus.entries.forEach { status ->
            val stored = converters.fromComplaintStatus(status)
            assertEquals(status.name, stored)
            assertEquals(status, converters.toComplaintStatus(stored))
        }
    }

    @Test
    fun complaintStatus_handlesNullAndUnknownSafely() {
        assertEquals(ComplaintStatus.SUBMITTED.name, converters.fromComplaintStatus(null))
        assertEquals(ComplaintStatus.SUBMITTED, converters.toComplaintStatus(null))
        assertEquals(ComplaintStatus.SUBMITTED, converters.toComplaintStatus(""))
        assertEquals(ComplaintStatus.SUBMITTED, converters.toComplaintStatus("UNKNOWN_STATUS"))
        assertEquals(ComplaintStatus.IN_PROGRESS, converters.toComplaintStatus("  in_progress "))
    }

    @Test
    fun complaintPriority_roundTripsAndFallsBackSafely() {
        ComplaintPriority.entries.forEach { priority ->
            val stored = converters.fromComplaintPriority(priority)
            assertEquals(priority.name, stored)
            assertEquals(priority, converters.toComplaintPriority(stored))
        }
        assertEquals(ComplaintPriority.MEDIUM.name, converters.fromComplaintPriority(null))
        assertEquals(ComplaintPriority.MEDIUM, converters.toComplaintPriority(null))
        assertEquals(ComplaintPriority.MEDIUM, converters.toComplaintPriority("CRITICAL_UNKNOWN"))
    }

    @Test
    fun complaintCategory_roundTripsAndFallsBackSafely() {
        ComplaintCategory.entries.forEach { category ->
            val stored = converters.fromComplaintCategory(category)
            assertEquals(category.name, stored)
            assertEquals(category, converters.toComplaintCategory(stored))
        }
        assertEquals(ComplaintCategory.OTHER.name, converters.fromComplaintCategory(null))
        assertEquals(ComplaintCategory.OTHER, converters.toComplaintCategory(null))
        assertEquals(ComplaintCategory.OTHER, converters.toComplaintCategory("HVAC_UNKNOWN"))
    }

    @Test
    fun syncStatus_roundTripsAndFallsBackSafely() {
        SyncStatus.entries.forEach { syncStatus ->
            val stored = converters.fromSyncStatus(syncStatus)
            assertEquals(syncStatus.name, stored)
            assertEquals(syncStatus, converters.toSyncStatus(stored))
        }
        assertEquals(SyncStatus.PENDING.name, converters.fromSyncStatus(null))
        assertEquals(SyncStatus.PENDING, converters.toSyncStatus(null))
        assertEquals(SyncStatus.PENDING, converters.toSyncStatus("CORRUPT_STATE"))
    }

    @Test
    fun role_roundTripsAndMapsLegacyAdmin() {
        Role.entries.forEach { role ->
            val stored = converters.fromRole(role)
            assertEquals(role.name, stored)
            assertEquals(role, converters.toRole(stored))
        }
        assertEquals(Role.STAFF, converters.toRole("ADMIN"))
        assertEquals(Role.STUDENT.name, converters.fromRole(null))
        assertEquals(Role.STUDENT, converters.toRole(null))
        assertEquals(Role.STUDENT, converters.toRole("UNKNOWN_ROLE"))
    }

    @Test
    fun entityDefaults_assignDistinctStableIdsAndSafeDefaults() {
        val first = ComplaintEntity(
            ownerUserId = "user-1",
            title = "Leaking Pipe",
            description = "Water dripping in bathroom",
            hostelBlock = "A",
            roomNumber = "204"
        )
        val second = ComplaintEntity(
            ownerUserId = "user-1",
            title = "Broken Light",
            description = "Tube light flickering",
            hostelBlock = "A",
            roomNumber = "204"
        )

        assertNotEquals(first.localId, second.localId)
        assertNotEquals(first.clientRequestId, second.clientRequestId)
        assertNull(first.remoteId)
        assertEquals(ComplaintCategory.OTHER, first.category)
        assertEquals(ComplaintPriority.MEDIUM, first.priority)
        assertEquals(ComplaintStatus.SUBMITTED, first.status)
        assertEquals(SyncStatus.PENDING, first.syncStatus)
        assertEquals(0, first.syncAttempts)
        assertEquals(first.createdAt, first.updatedAt)

        val timeline = TimelineEntity(
            complaintLocalId = first.localId,
            status = ComplaintStatus.SUBMITTED
        )
        assertEquals(first.localId, timeline.complaintLocalId)
        assertNull(timeline.remoteId)
        assertEquals("", timeline.note)

        val profile = UserProfileEntity(
            userId = "user-1",
            name = "Sahil Chaudhary",
            email = "sahil@example.com"
        )
        assertEquals(Role.STUDENT, profile.role)
        assertTrue(profile.isActiveSession)
        assertFalse(profile.hasProfilePhoto)
    }
}
