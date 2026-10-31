package com.hostelcare.app.data.local

import com.google.gson.JsonObject
import com.google.gson.JsonPrimitive
import com.hostelcare.app.data.local.entity.ComplaintEntity
import com.hostelcare.app.data.local.entity.ComplaintWithTimeline
import com.hostelcare.app.data.local.entity.TimelineEntity
import com.hostelcare.app.data.local.entity.UserProfileEntity
import com.hostelcare.app.data.local.mapper.HostelCareMappers.toDomain
import com.hostelcare.app.data.local.mapper.HostelCareMappers.toEntity
import com.hostelcare.app.data.model.Complaint
import com.hostelcare.app.data.model.ComplaintCategory
import com.hostelcare.app.data.model.ComplaintPriority
import com.hostelcare.app.data.model.ComplaintStatus
import com.hostelcare.app.data.model.Role
import com.hostelcare.app.data.model.SyncStatus
import com.hostelcare.app.data.model.TimelineItem
import com.hostelcare.app.data.model.User
import com.hostelcare.app.data.remote.NetworkComplaint
import com.hostelcare.app.data.remote.NetworkTimeline
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HostelCareMappersTest {

    @Test
    fun domainToEntityAndBack_preservesAllComplaintAndTimelineFields() {
        val timeline = listOf(
            TimelineItem(
                id = "tl-2",
                remoteId = "rtl-2",
                status = ComplaintStatus.ASSIGNED,
                note = "Assigned plumber",
                updatedByName = "Warden",
                updatedByRole = "WARDEN",
                createdAt = 2000L
            ),
            TimelineItem(
                id = "tl-1",
                remoteId = "rtl-1",
                status = ComplaintStatus.SUBMITTED,
                note = "Submitted",
                updatedByName = "Sahil",
                updatedByRole = "STUDENT",
                createdAt = 1000L
            )
        )
        val domain = Complaint(
            id = "srv-cmp-9",
            ticketId = "HC-9001",
            title = "Sink Leak",
            description = "Pipe dripping under basin",
            category = ComplaintCategory.PLUMBING,
            priority = ComplaintPriority.HIGH,
            hostelBlock = "B",
            roomNumber = "305",
            photoUri = "https://cdn.example.com/sink.jpg",
            status = ComplaintStatus.ASSIGNED,
            createdAt = 1000L,
            studentId = "12305507",
            assignedStaffId = "staff-1",
            resolutionNote = null,
            feedbackRating = 5,
            feedbackNote = "Fast check",
            aiSummary = "Basin P-trap leak requiring seal.",
            aiStatus = "completed",
            aiProvider = "gemini",
            hostelName = "BH-2",
            updatedAt = 2500L,
            completionPhotoUri = "https://cdn.example.com/done.jpg",
            assignmentInstructions = "Replace O-ring",
            workNotes = "Inspected trap",
            timeline = timeline,
            localId = "loc-cmp-9",
            clientRequestId = "req-uuid-9",
            syncStatus = SyncStatus.SYNCED,
            lastSyncedAt = 3000L
        )

        val entity = domain.toEntity(
            ownerUserId = "owner-1",
            resolvedLocalPhotoPath = "/data/user/0/app/files/hostelcare_media/complaints/complaint_loc-cmp-9.jpg",
            now = 2500L
        )
        assertEquals("loc-cmp-9", entity.localId)
        assertEquals("srv-cmp-9", entity.remoteId)
        assertEquals("req-uuid-9", entity.clientRequestId)
        assertEquals("owner-1", entity.ownerUserId)
        assertEquals("BH-2", entity.hostelName)
        assertEquals("/data/user/0/app/files/hostelcare_media/complaints/complaint_loc-cmp-9.jpg", entity.localPhotoPath)
        assertEquals("https://cdn.example.com/sink.jpg", entity.remotePhotoRef)
        assertTrue(entity.hasRemotePhoto)

        val joined = ComplaintWithTimeline(
            complaint = entity,
            timeline = timeline.map { it.toEntity(entity.localId) }
        )
        val roundTripped = joined.toDomain()
        assertEquals("srv-cmp-9", roundTripped.id)
        assertEquals("loc-cmp-9", roundTripped.localId)
        // Prefers local cached file path over remote URL when available
        assertEquals("/data/user/0/app/files/hostelcare_media/complaints/complaint_loc-cmp-9.jpg", roundTripped.photoUri)
        assertEquals("BH-2", roundTripped.hostelName)
        assertEquals("Replace O-ring", roundTripped.assignmentInstructions)
        assertEquals("Inspected trap", roundTripped.workNotes)
        assertEquals("completed", roundTripped.aiStatus)
        assertEquals("gemini", roundTripped.aiProvider)
        // Timeline sorted chronologically ascending
        assertEquals(listOf("Submitted", "Assigned plumber"), roundTripped.timeline.map { it.note })
    }

    @Test
    fun entityToDomain_fallsBackToLocalIdAndRemotePhotoWhenNotSynced() {
        val entity = ComplaintEntity(
            localId = "loc-only-1",
            remoteId = null,
            ownerUserId = "owner-1",
            title = "Fan Noise",
            description = "Ceiling fan squeaking",
            hostelBlock = "A",
            roomNumber = "102",
            localPhotoPath = null,
            remotePhotoRef = "https://example.com/fan.jpg",
            syncStatus = SyncStatus.PENDING
        )

        val mapped = entity.toDomain()
        assertEquals("loc-only-1", mapped.id)
        assertEquals("loc-only-1", mapped.localId)
        assertEquals("https://example.com/fan.jpg", mapped.photoUri)
        assertEquals(SyncStatus.PENDING, mapped.syncStatus)
    }

    @Test
    fun networkComplaintAndTimelineToEntity_preservesFieldsAndStripsInlineBase64() {
        val updatedByObj = JsonObject().apply {
            addProperty("name", "Chief Warden")
            addProperty("role", "warden")
        }
        val netTimeline = listOf(
            NetworkTimeline(
                id = "tl-net-1",
                status = "assigned",
                note = "Dispatched technician",
                updatedBy = updatedByObj,
                createdAt = "2026-10-20T09:15:30.000Z"
            ),
            NetworkTimeline(
                id = "tl-net-2",
                status = "submitted",
                note = "Logged issue",
                updatedBy = JsonPrimitive("64f1234567890"),
                createdAt = "2026-10-20T08:00:00Z"
            )
        )
        val network = NetworkComplaint(
            id = "srv-123",
            ticketId = "HC-555",
            student = "user-student-1",
            title = "Switchboard Spark",
            description = "Spark when turning on heater",
            category = "electrical",
            priority = "emergency",
            hostelBlock = "C",
            roomNumber = "401",
            photoUrl = "data:image/jpeg;base64,/9j/4AAQSkZJRg==",
            aiSummary = "Electrical arcing hazard.",
            aiStatus = "completed",
            aiProvider = "gemini",
            status = "assigned",
            assignedStaff = "staff-9",
            resolutionNote = null,
            createdAt = "2026-10-20T08:00:00.000Z",
            updatedAt = "2026-10-20T09:15:30.000Z",
            hostelName = "BH-3",
            completionPhotoUrl = null,
            assignmentInstructions = "Isolate MCB first",
            workNotes = "Checked board",
            timeline = netTimeline
        )

        val existing = ComplaintEntity(
            localId = "stable-local-uuid",
            remoteId = "srv-123",
            clientRequestId = "original-client-uuid",
            ownerUserId = "user-student-1",
            title = "Old",
            description = "Old",
            hostelBlock = "C",
            roomNumber = "401"
        )

        val entity = network.toEntity(
            ownerUserId = "user-student-1",
            existingEntity = existing,
            resolvedLocalPhotoPath = "/files/hostelcare_media/complaints/complaint_stable-local-uuid.jpg",
            resolvedRemotePhotoRef = null,
            syncedAt = 999_999L
        )

        assertEquals("stable-local-uuid", entity.localId)
        assertEquals("original-client-uuid", entity.clientRequestId)
        assertEquals("srv-123", entity.remoteId)
        assertEquals(ComplaintCategory.ELECTRICAL, entity.category)
        assertEquals(ComplaintPriority.EMERGENCY, entity.priority)
        assertEquals(ComplaintStatus.ASSIGNED, entity.status)
        assertEquals("BH-3", entity.hostelName)
        assertEquals("Isolate MCB first", entity.assignmentInstructions)
        assertEquals("Checked board", entity.workNotes)
        assertEquals(SyncStatus.SYNCED, entity.syncStatus)
        assertEquals(999_999L, entity.lastSyncedAt)
        assertEquals("/files/hostelcare_media/complaints/complaint_stable-local-uuid.jpg", entity.localPhotoPath)
        // Must NEVER store raw Base64 data URI in Room
        assertNull(entity.remotePhotoRef)
        assertTrue(entity.hasRemotePhoto)

        val tl0 = netTimeline[0].toEntity(entity.localId, index = 0)
        assertEquals("Chief Warden", tl0.updatedByName)
        assertEquals("warden", tl0.updatedByRole)
        assertEquals(ComplaintStatus.ASSIGNED, tl0.status)

        val tl1 = netTimeline[1].toEntity(entity.localId, index = 1)
        assertNull(tl1.updatedByName)
        assertEquals(ComplaintStatus.SUBMITTED, tl1.status)
        assertTrue(tl1.createdAt > 0L)
    }

    @Test
    fun userAndProfileEntity_mapBidirectionallyWithoutBase64InRoom() {
        val user = User(
            id = "u-100",
            name = "Sahil Chaudhary",
            email = "sahil@hostelcare.edu",
            studentId = "12305507",
            phone = "+919999999999",
            collegeName = "NIT Campus",
            course = "B.Tech CSE",
            currentYear = "3",
            semester = "6",
            hostelName = "BH-1",
            hostelBlock = "A",
            roomNumber = "204",
            profilePhotoUri = "data:image/png;base64,iVBORw0KGgo=",
            role = Role.STUDENT,
            isChiefWarden = false
        )

        val entity = user.toEntity(
            isActiveSession = true,
            resolvedPhotoRef = "/files/hostelcare_media/profiles/profile_u-100.png"
        )
        assertEquals("/files/hostelcare_media/profiles/profile_u-100.png", entity.profilePhotoRef)
        assertTrue(entity.hasProfilePhoto)

        // Ensure default mapping never leaks inline Base64 either
        val entityDefault = user.toEntity()
        assertNull(entityDefault.profilePhotoRef)
        assertTrue(entityDefault.hasProfilePhoto)

        val roundTripped = entity.toDomain()
        assertEquals("u-100", roundTripped.id)
        assertEquals("Sahil Chaudhary", roundTripped.name)
        assertEquals("12305507", roundTripped.studentId)
        assertEquals("BH-1", roundTripped.hostelName)
        assertEquals("/files/hostelcare_media/profiles/profile_u-100.png", roundTripped.profilePhotoUri)
        assertEquals(Role.STUDENT, roundTripped.role)
        assertFalse(roundTripped.isChiefWarden)

        val wardenEntity = UserProfileEntity(
            userId = "w-1",
            name = "Dr. Rao",
            email = "warden@hostelcare.edu",
            role = Role.WARDEN,
            isChiefWarden = true
        )
        val warden = wardenEntity.toDomain()
        assertNotNull(warden)
        assertEquals(Role.WARDEN, warden.role)
        assertTrue(warden.isChiefWarden)
    }
}
