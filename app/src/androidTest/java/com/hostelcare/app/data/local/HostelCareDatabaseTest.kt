package com.hostelcare.app.data.local

import android.content.Context
import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.hostelcare.app.data.local.dao.ComplaintDao
import com.hostelcare.app.data.local.dao.TimelineDao
import com.hostelcare.app.data.local.dao.UserProfileDao
import com.hostelcare.app.data.local.entity.ComplaintEntity
import com.hostelcare.app.data.local.entity.TimelineEntity
import com.hostelcare.app.data.local.entity.UserProfileEntity
import com.hostelcare.app.data.model.ComplaintCategory
import com.hostelcare.app.data.model.ComplaintPriority
import com.hostelcare.app.data.model.ComplaintStatus
import com.hostelcare.app.data.model.Role
import com.hostelcare.app.data.model.SyncStatus
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class HostelCareDatabaseTest {

    private lateinit var context: Context
    private lateinit var database: HostelCareDatabase
    private lateinit var complaintDao: ComplaintDao
    private lateinit var timelineDao: TimelineDao
    private lateinit var userProfileDao: UserProfileDao

    @Before
    fun setUp() {
        context = InstrumentationRegistry.getInstrumentation().targetContext
        database = Room.inMemoryDatabaseBuilder(
            context,
            HostelCareDatabase::class.java
        )
            .allowMainThreadQueries()
            .build()
        complaintDao = database.complaintDao()
        timelineDao = database.timelineDao()
        userProfileDao = database.userProfileDao()
    }

    @After
    fun tearDown() {
        database.close()
    }

    @Test
    fun databaseInitializationAndSingleton_workCorrectly() {
        assertTrue(database.openHelper.writableDatabase.isOpen)
        val firstInstance = HostelCareDatabase.getInstance(context)
        val secondInstance = HostelCareDatabase.getInstance(context)
        assertSame(firstInstance, secondInstance)
        assertEquals(HostelCareDatabase.DATABASE_NAME, firstInstance.openHelper.databaseName)
    }

    @Test
    fun insertAndRetrieveComplaint_byLocalIdAndRemoteId() = runBlocking {
        val complaint = createComplaint(
            localId = "local-cmp-1",
            remoteId = "remote-cmp-101",
            clientRequestId = "req-101",
            ownerUserId = "student-1",
            ticketId = "HC-1001",
            title = "Water Leakage",
            category = ComplaintCategory.PLUMBING,
            priority = ComplaintPriority.HIGH,
            status = ComplaintStatus.UNDER_REVIEW,
            syncStatus = SyncStatus.SYNCED
        )

        val rowId = complaintDao.insert(complaint)
        assertTrue(rowId > 0L)

        val byLocal = complaintDao.getByLocalId("local-cmp-1", "student-1")
        val byRemote = complaintDao.getByRemoteId("remote-cmp-101", "student-1")
        val missing = complaintDao.getByLocalId("does-not-exist", "student-1")

        assertNotNull(byLocal)
        assertNotNull(byRemote)
        assertNull(missing)
        assertEquals(complaint, byLocal)
        assertEquals(complaint, byRemote)
    }

    @Test
    fun updateAndUpsertComplaint_preservesChildTimelineEntries() = runBlocking {
        val complaint = createComplaint(
            localId = "local-cmp-update",
            remoteId = "remote-cmp-update",
            clientRequestId = "req-update",
            ownerUserId = "student-1",
            status = ComplaintStatus.SUBMITTED,
            syncStatus = SyncStatus.PENDING
        )
        complaintDao.insert(complaint)

        val entries = listOf(
            TimelineEntity(
                localId = "tl-1",
                remoteId = "rtl-1",
                complaintLocalId = complaint.localId,
                status = ComplaintStatus.SUBMITTED,
                note = "Complaint submitted",
                updatedByName = "Sahil",
                updatedByRole = "STUDENT",
                createdAt = 1000L
            ),
            TimelineEntity(
                localId = "tl-2",
                remoteId = "rtl-2",
                complaintLocalId = complaint.localId,
                status = ComplaintStatus.ASSIGNED,
                note = "Assigned to plumber",
                updatedByName = "Chief Warden",
                updatedByRole = "WARDEN",
                createdAt = 2000L
            )
        )
        timelineDao.upsertEntries(entries)

        val updatedViaUpdate = complaint.copy(
            status = ComplaintStatus.ASSIGNED,
            assignedStaffId = "staff-9",
            assignmentInstructions = "Check main valve",
            updatedAt = 2500L
        )
        val rowsUpdated = complaintDao.update(updatedViaUpdate)
        assertEquals(1, rowsUpdated)
        assertEquals(2, timelineDao.getTimelineForComplaint(complaint.localId, complaint.ownerUserId).size)

        val updatedViaUpsert = updatedViaUpdate.copy(
            status = ComplaintStatus.RESOLVED,
            workNotes = "Replaced washer",
            resolutionNote = "Leak fixed",
            syncStatus = SyncStatus.SYNCED,
            updatedAt = 3000L
        )
        complaintDao.upsert(updatedViaUpsert)

        val loaded = complaintDao.observeWithTimelineByLocalId(complaint.localId, complaint.ownerUserId).first()
        assertNotNull(loaded)
        assertEquals(ComplaintStatus.RESOLVED, loaded!!.complaint.status)
        assertEquals("Leak fixed", loaded.complaint.resolutionNote)
        assertEquals(2, loaded.timeline.size)
    }

    @Test
    fun complaintWithTimelineRelationship_andSafeTimelineReplacement() = runBlocking {
        val complaint = createComplaint(
            localId = "local-cmp-rel",
            remoteId = "remote-cmp-rel",
            clientRequestId = "req-rel",
            ownerUserId = "student-1"
        )
        complaintDao.upsert(complaint)

        val initialTimeline = listOf(
            TimelineEntity(
                localId = "tl-a",
                remoteId = "rtl-a",
                complaintLocalId = complaint.localId,
                status = ComplaintStatus.SUBMITTED,
                note = "Created",
                createdAt = 100L
            )
        )
        timelineDao.insertIgnoreDuplicates(initialTimeline)
        // Duplicate composite key (complaintLocalId, remoteId) should be ignored gracefully.
        timelineDao.insertIgnoreDuplicates(
            listOf(
                TimelineEntity(
                    localId = "tl-a-dup",
                    remoteId = "rtl-a",
                    complaintLocalId = complaint.localId,
                    status = ComplaintStatus.SUBMITTED,
                    note = "Duplicate",
                    createdAt = 150L
                )
            )
        )

        val beforeReplace = complaintDao.observeWithTimelineById(complaint.remoteId!!, complaint.ownerUserId).first()
        assertNotNull(beforeReplace)
        assertEquals(1, beforeReplace!!.timeline.size)
        assertEquals("Created", beforeReplace.timeline.first().note)

        val refreshedTimeline = listOf(
            TimelineEntity(
                localId = "tl-a",
                remoteId = "rtl-a",
                complaintLocalId = complaint.localId,
                status = ComplaintStatus.SUBMITTED,
                note = "Created",
                createdAt = 100L
            ),
            TimelineEntity(
                localId = "tl-b",
                remoteId = "rtl-b",
                complaintLocalId = complaint.localId,
                status = ComplaintStatus.IN_PROGRESS,
                note = "Technician en route",
                createdAt = 200L
            ),
            TimelineEntity(
                localId = "tl-b-dup",
                remoteId = "rtl-b",
                complaintLocalId = complaint.localId,
                status = ComplaintStatus.IN_PROGRESS,
                note = "Duplicate remoteId",
                createdAt = 250L
            )
        )
        timelineDao.replaceTimelineSafely(complaint.localId, refreshedTimeline)

        val afterReplace = complaintDao.observeWithTimelineById(complaint.localId, complaint.ownerUserId).first()
        assertNotNull(afterReplace)
        assertEquals(2, afterReplace!!.timeline.size)
        assertEquals(
            listOf("Created", "Technician en route"),
            afterReplace.timeline.sortedBy { it.createdAt }.map { it.note }
        )
    }

    @Test
    fun deleteParentComplaint_cascadesToTimelineEntries() = runBlocking {
        val complaint = createComplaint(
            localId = "local-cmp-cascade",
            remoteId = null,
            clientRequestId = "req-cascade",
            ownerUserId = "student-1"
        )
        complaintDao.insert(complaint)
        timelineDao.upsertEntries(
            listOf(
                TimelineEntity(
                    localId = "tl-c1",
                    complaintLocalId = complaint.localId,
                    status = ComplaintStatus.SUBMITTED,
                    note = "Step 1",
                    createdAt = 100L
                ),
                TimelineEntity(
                    localId = "tl-c2",
                    complaintLocalId = complaint.localId,
                    status = ComplaintStatus.UNDER_REVIEW,
                    note = "Step 2",
                    createdAt = 200L
                )
            )
        )
        assertEquals(2, timelineDao.getTimelineForComplaint(complaint.localId, complaint.ownerUserId).size)

        val deletedCount = complaintDao.deleteByLocalId(complaint.localId, complaint.ownerUserId)
        assertEquals(1, deletedCount)
        assertNull(complaintDao.getByLocalId(complaint.localId, complaint.ownerUserId))
        assertTrue(timelineDao.getTimelineForComplaint(complaint.localId, complaint.ownerUserId).isEmpty())
        database.openHelper.writableDatabase.query(
            "SELECT COUNT(*) FROM complaint_timeline WHERE complaintLocalId = ?",
            arrayOf(complaint.localId)
        ).use { cursor ->
            assertTrue(cursor.moveToFirst())
            assertEquals(0, cursor.getInt(0))
        }
    }

    @Test
    fun sqliteTypeConverterPersistence_roundTripsNonDefaultEnums() = runBlocking {
        val complaint = createComplaint(
            localId = "local-cmp-conv",
            remoteId = "remote-cmp-conv",
            clientRequestId = "req-conv",
            ownerUserId = "student-1",
            category = ComplaintCategory.ELECTRICAL,
            priority = ComplaintPriority.EMERGENCY,
            status = ComplaintStatus.IN_PROGRESS,
            syncStatus = SyncStatus.FAILED
        )
        complaintDao.insert(complaint)
        timelineDao.upsertEntries(
            listOf(
                TimelineEntity(
                    localId = "tl-conv",
                    complaintLocalId = complaint.localId,
                    status = ComplaintStatus.WITHDRAWN,
                    note = "Withdrawn test"
                )
            )
        )
        userProfileDao.upsertProfile(
            UserProfileEntity(
                userId = "warden-1",
                name = "Dr. Sharma",
                email = "warden@hostelcare.edu",
                role = Role.WARDEN,
                isChiefWarden = true
            )
        )

        val loadedComplaint = complaintDao.getByLocalId("local-cmp-conv", "student-1")
        val loadedTimeline = timelineDao.getTimelineForComplaint("local-cmp-conv", "student-1").single()
        val loadedProfile = userProfileDao.getProfile("warden-1")

        assertNotNull(loadedComplaint)
        assertEquals(ComplaintCategory.ELECTRICAL, loadedComplaint!!.category)
        assertEquals(ComplaintPriority.EMERGENCY, loadedComplaint.priority)
        assertEquals(ComplaintStatus.IN_PROGRESS, loadedComplaint.status)
        assertEquals(SyncStatus.FAILED, loadedComplaint.syncStatus)
        assertEquals(ComplaintStatus.WITHDRAWN, loadedTimeline.status)
        assertNotNull(loadedProfile)
        assertEquals(Role.WARDEN, loadedProfile!!.role)
        assertTrue(loadedProfile.isChiefWarden)
    }

    @Test
    fun flowObservables_emitUpdatesAfterInsertAndSyncTransitions() = runBlocking {
        val ownerId = "student-flow"
        val sawZeroInitial = CompletableDeferred<Unit>()
        val sawOnePending = CompletableDeferred<Unit>()
        val sawZeroAfterSynced = CompletableDeferred<Unit>()

        val collectorJob = launch(Dispatchers.Default) {
            complaintDao.observePendingSyncCount(ownerId).collect { count ->
                when (count) {
                    0 -> {
                        if (!sawZeroInitial.isCompleted) {
                            sawZeroInitial.complete(Unit)
                        } else if (sawOnePending.isCompleted && !sawZeroAfterSynced.isCompleted) {
                            sawZeroAfterSynced.complete(Unit)
                        }
                    }
                    1 -> {
                        if (sawZeroInitial.isCompleted && !sawOnePending.isCompleted) {
                            sawOnePending.complete(Unit)
                        }
                    }
                }
            }
        }

        try {
            withTimeout(5_000L) { sawZeroInitial.await() }

            val complaint = createComplaint(
                localId = "local-cmp-flow",
                remoteId = null,
                clientRequestId = "req-flow",
                ownerUserId = ownerId,
                syncStatus = SyncStatus.PENDING
            )
            complaintDao.insert(complaint)
            withTimeout(5_000L) { sawOnePending.await() }

            val ownerList = complaintDao.observeByOwner(ownerId).first()
            assertEquals(1, ownerList.size)
            assertEquals(complaint.localId, ownerList.first().localId)

            complaintDao.updateSyncState(
                complaint.localId,
                ownerId,
                SyncStatus.SYNCED,
                null,
                1,
                9999L
            )
            withTimeout(5_000L) { sawZeroAfterSynced.await() }

            timelineDao.upsertEntries(
                listOf(
                    TimelineEntity(
                        localId = "tl-flow",
                        complaintLocalId = complaint.localId,
                        status = ComplaintStatus.SUBMITTED,
                        note = "Timeline emitted"
                    )
                )
            )
            val withTimeline = complaintDao.observeWithTimelineByOwner(ownerId).first()
            assertEquals(1, withTimeline.size)
            assertEquals(1, withTimeline.first().timeline.size)
        } finally {
            collectorJob.cancel()
        }
    }

    @Test
    fun userProfileAndOwnerIsolation_persistAndClearCorrectly() = runBlocking {
        val user1 = UserProfileEntity(
            userId = "user-1",
            name = "Sahil",
            email = "sahil@hostel.edu",
            studentId = "12305507",
            hostelName = "BH-1",
            hostelBlock = "A",
            roomNumber = "204",
            role = Role.STUDENT,
            isActiveSession = true
        )
        val user2 = UserProfileEntity(
            userId = "user-2",
            name = "Ravi",
            email = "ravi@hostel.edu",
            staffId = "ST-11",
            role = Role.STAFF,
            isActiveSession = true
        )

        userProfileDao.upsertProfile(user1)
        assertEquals("user-1", userProfileDao.getActiveProfile()?.userId)
        assertEquals("user-1", userProfileDao.observeProfile("user-1").first()?.userId)

        userProfileDao.deactivateAllSessions()
        userProfileDao.upsertProfile(user2)

        assertFalse(userProfileDao.getProfile("user-1")!!.isActiveSession)
        assertEquals("user-2", userProfileDao.observeActiveProfile().first()?.userId)

        // Verify complaint isolation across ownerUserId accounts.
        complaintDao.insert(
            createComplaint(
                localId = "c-u1",
                remoteId = "r-u1",
                clientRequestId = "req-u1",
                ownerUserId = "user-1",
                syncStatus = SyncStatus.SYNCED
            )
        )
        complaintDao.insert(
            createComplaint(
                localId = "c-u2",
                remoteId = "r-u2",
                clientRequestId = "req-u2",
                ownerUserId = "user-2",
                syncStatus = SyncStatus.PENDING
            )
        )
        assertEquals(1, complaintDao.observeByOwner("user-1").first().size)
        assertEquals(0, complaintDao.getPendingSyncCount("user-1"))
        assertEquals(1, complaintDao.getPendingSyncComplaints("user-2").size)

        complaintDao.deleteSyncedByOwner("user-1")
        assertTrue(complaintDao.observeByOwner("user-1").first().isEmpty())
        assertEquals(1, complaintDao.observeByOwner("user-2").first().size)

        userProfileDao.clearProfile("user-2")
        assertNull(userProfileDao.getProfile("user-2"))

        userProfileDao.clearAllProfiles()
        assertNull(userProfileDao.getProfile("user-1"))
        assertNull(userProfileDao.getActiveProfile())
    }

    private fun createComplaint(
        localId: String,
        remoteId: String?,
        clientRequestId: String,
        ownerUserId: String,
        ticketId: String = "HC-0001",
        title: String = "Sample Issue",
        category: ComplaintCategory = ComplaintCategory.OTHER,
        priority: ComplaintPriority = ComplaintPriority.MEDIUM,
        status: ComplaintStatus = ComplaintStatus.SUBMITTED,
        syncStatus: SyncStatus = SyncStatus.PENDING
    ): ComplaintEntity {
        return ComplaintEntity(
            localId = localId,
            remoteId = remoteId,
            clientRequestId = clientRequestId,
            ownerUserId = ownerUserId,
            studentId = "12305507",
            ticketId = ticketId,
            title = title,
            description = "Sample description",
            category = category,
            priority = priority,
            hostelName = "BH-1",
            hostelBlock = "A",
            roomNumber = "204",
            status = status,
            syncStatus = syncStatus,
            createdAt = 1_700_000_000_000L,
            updatedAt = 1_700_000_000_000L
        )
    }
}
