package com.hostelcare.app.data.repository

import android.content.Context
import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.work.Configuration
import androidx.work.ListenableWorker
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.testing.TestListenableWorkerBuilder
import androidx.work.testing.WorkManagerTestInitHelper
import com.google.gson.JsonObject
import com.hostelcare.app.ai.MockAiComplaintAnalyzer
import com.hostelcare.app.data.local.HostelCareDatabase
import com.hostelcare.app.data.local.LocalPhotoStorage
import com.hostelcare.app.data.local.entity.ComplaintEntity
import com.hostelcare.app.data.local.entity.TimelineEntity
import com.hostelcare.app.data.model.Complaint
import com.hostelcare.app.data.model.ComplaintCategory
import com.hostelcare.app.data.model.ComplaintPriority
import com.hostelcare.app.data.model.ComplaintStatus
import com.hostelcare.app.data.model.Role
import com.hostelcare.app.data.model.SyncStatus
import com.hostelcare.app.data.remote.AiAnalysisData
import com.hostelcare.app.data.remote.AiAnalyzeRequest
import com.hostelcare.app.data.remote.AiAnalyzeResponse
import com.hostelcare.app.data.remote.ApiService
import com.hostelcare.app.data.remote.AssignStaffRequest
import com.hostelcare.app.data.remote.AuthResponse
import com.hostelcare.app.data.remote.ChangePasswordRequest
import com.hostelcare.app.data.remote.CompleteStaffTaskRequest
import com.hostelcare.app.data.remote.ComplaintRequest
import com.hostelcare.app.data.remote.ComplaintResponse
import com.hostelcare.app.data.remote.ComplaintsListResponse
import com.hostelcare.app.data.remote.CreateStaffRequest
import com.hostelcare.app.data.remote.InAppNotificationsResponse
import com.hostelcare.app.data.remote.LoginRequest
import com.hostelcare.app.data.remote.NetworkComplaint
import com.hostelcare.app.data.remote.NetworkTimeline
import com.hostelcare.app.data.remote.NetworkUser
import com.hostelcare.app.data.remote.ProfilePhotoResponse
import com.hostelcare.app.data.remote.ProfileResponse
import com.hostelcare.app.data.remote.RegisterRequest
import com.hostelcare.app.data.remote.SimpleSuccessResponse
import com.hostelcare.app.data.remote.ToggleStaffStatusRequest
import com.hostelcare.app.data.remote.TokenManager
import com.hostelcare.app.data.remote.UpdateComplaintStatusRequest
import com.hostelcare.app.data.remote.UpdateProfileRequest
import com.hostelcare.app.data.remote.UpdateStaffRequest
import com.hostelcare.app.data.remote.UpdateStaffTaskStatusRequest
import com.hostelcare.app.data.remote.UpdateWardenProfileRequest
import com.hostelcare.app.data.remote.WardenComplaintDetailResponse
import com.hostelcare.app.data.remote.WardenComplaintsResponse
import com.hostelcare.app.data.remote.WardenDashboardResponse
import com.hostelcare.app.data.remote.WardenProfileResponse
import com.hostelcare.app.data.remote.WardenReportsResponse
import com.hostelcare.app.data.remote.WardenStaffDetailResponse
import com.hostelcare.app.data.remote.WardenStaffListResponse
import com.hostelcare.app.data.remote.WithdrawComplaintRequest
import com.hostelcare.app.data.sync.ComplaintSyncScheduler
import com.hostelcare.app.data.sync.ComplaintSyncTrigger
import com.hostelcare.app.data.sync.ComplaintSyncWorker
import com.hostelcare.app.ui.screens.student.ComplaintDetailsState
import com.hostelcare.app.ui.screens.student.StudentViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.RequestBody
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import retrofit2.Response
import java.io.ByteArrayOutputStream
import java.io.File

@RunWith(AndroidJUnit4::class)
class ComplaintAccountIsolationInstrumentedTest {

    private lateinit var context: Context
    private lateinit var database: HostelCareDatabase
    private lateinit var tokenManager: TokenManager
    private lateinit var mediaRootDir: File
    private lateinit var photoStorage: LocalPhotoStorage
    private lateinit var fakeApi: IsolationFakeApiService
    private lateinit var syncTrigger: CountingSyncTrigger
    private lateinit var repository: OfflineFirstHostelRepository
    private var networkAvailable: Boolean = true

    @Before
    fun setUp() {
        context = InstrumentationRegistry.getInstrumentation().targetContext
        WorkManagerTestInitHelper.initializeTestWorkManager(
            context,
            Configuration.Builder().setMinimumLoggingLevel(android.util.Log.DEBUG).build()
        )
        database = Room.inMemoryDatabaseBuilder(context, HostelCareDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        tokenManager = TokenManager(context)
        runBlocking { tokenManager.clearToken() }
        mediaRootDir = File(context.filesDir, "isolation_media_${System.currentTimeMillis()}").apply { mkdirs() }
        photoStorage = LocalPhotoStorage(mediaRootDir)
        fakeApi = IsolationFakeApiService()
        syncTrigger = CountingSyncTrigger()
        networkAvailable = true
        repository = createRepository()
    }

    @After
    fun tearDown() {
        ComplaintSyncWorker.testExecutorProvider = null
        runBlocking { tokenManager.clearToken() }
        database.close()
        mediaRootDir.deleteRecursively()
    }

    private fun createRepository(): OfflineFirstHostelRepository {
        return OfflineFirstHostelRepository(
            context = context,
            apiService = fakeApi,
            tokenManager = tokenManager,
            database = database,
            photoStorage = photoStorage,
            networkChecker = { networkAvailable },
            syncTrigger = syncTrigger
        )
    }

    @Test
    fun userA_insertsAndRetrievesOwnComplaintAndTimeline_byLocalIdAndRemoteId() = runBlocking {
        val complaintDao = database.complaintDao()
        val timelineDao = database.timelineDao()

        val entity = ComplaintEntity(
            localId = "userA-loc-1",
            remoteId = "userA-rem-1",
            clientRequestId = "req-a-1",
            ownerUserId = "student-a",
            studentId = "student-a",
            ticketId = "HC-A101",
            title = "Leaky Faucet",
            description = "Washbasin tap leaking nonstop",
            category = ComplaintCategory.PLUMBING,
            priority = ComplaintPriority.HIGH,
            hostelName = "BH-1",
            hostelBlock = "A",
            roomNumber = "105",
            status = ComplaintStatus.ASSIGNED,
            syncStatus = SyncStatus.SYNCED,
            createdAt = 1000L,
            updatedAt = 2000L
        )
        complaintDao.insert(entity)
        timelineDao.upsertEntries(
            listOf(
                TimelineEntity(
                    localId = "tl-a-1",
                    remoteId = "rtl-a-1",
                    complaintLocalId = entity.localId,
                    status = ComplaintStatus.SUBMITTED,
                    note = "Submitted by student",
                    updatedByName = "User A",
                    updatedByRole = "student",
                    createdAt = 1000L
                ),
                TimelineEntity(
                    localId = "tl-a-2",
                    remoteId = "rtl-a-2",
                    complaintLocalId = entity.localId,
                    status = ComplaintStatus.ASSIGNED,
                    note = "Plumber assigned",
                    updatedByName = "Warden",
                    updatedByRole = "warden",
                    createdAt = 2000L
                )
            )
        )

        // Scenario 2: User A retrieves by localId
        assertEquals(entity.localId, complaintDao.getByLocalId("userA-loc-1", "student-a")?.localId)
        assertEquals(entity.localId, complaintDao.getById("userA-loc-1", "student-a")?.localId)
        val byLocalWithTimeline = complaintDao.getWithTimelineById("userA-loc-1", "student-a")
        assertNotNull(byLocalWithTimeline)
        assertEquals(2, byLocalWithTimeline!!.timeline.size)
        assertEquals(2, complaintDao.observeWithTimelineById("userA-loc-1", "student-a").first()?.timeline?.size)
        assertEquals(2, timelineDao.getTimelineForComplaint("userA-loc-1", "student-a").size)

        // Scenario 3: User A retrieves by remoteId
        assertEquals(entity.localId, complaintDao.getByRemoteId("userA-rem-1", "student-a")?.localId)
        assertEquals(entity.localId, complaintDao.getById("userA-rem-1", "student-a")?.localId)
        val byRemoteWithTimeline = complaintDao.getWithTimelineById("userA-rem-1", "student-a")
        assertNotNull(byRemoteWithTimeline)
        assertEquals("HC-A101", byRemoteWithTimeline!!.complaint.ticketId)
        assertEquals(2, complaintDao.observeWithTimelineById("userA-rem-1", "student-a").first()?.timeline?.size)
        assertEquals(2, timelineDao.observeTimelineForComplaint("userA-rem-1", "student-a").first().size)
    }

    @Test
    fun userB_cannotRetrieveObserveOrMutateUserAComplaintOrTimeline_atDaoLayer() = runBlocking {
        val complaintDao = database.complaintDao()
        val timelineDao = database.timelineDao()

        val userAEntity = ComplaintEntity(
            localId = "userA-loc-sec",
            remoteId = "userA-rem-sec",
            clientRequestId = "req-a-sec",
            ownerUserId = "student-a",
            studentId = "student-a",
            ticketId = "HC-A202",
            title = "Private Room Issue",
            description = "Sensitive maintenance note for User A",
            category = ComplaintCategory.ELECTRICAL,
            priority = ComplaintPriority.EMERGENCY,
            hostelBlock = "B",
            roomNumber = "202",
            status = ComplaintStatus.IN_PROGRESS,
            syncStatus = SyncStatus.PENDING,
            createdAt = 1500L,
            updatedAt = 1500L
        )
        val userBEntity = ComplaintEntity(
            localId = "userB-loc-sec",
            remoteId = "userB-rem-sec",
            clientRequestId = "req-b-sec",
            ownerUserId = "student-b",
            studentId = "student-b",
            ticketId = "HC-B202",
            title = "User B Own Issue",
            description = "Belongs to User B",
            category = ComplaintCategory.OTHER,
            priority = ComplaintPriority.LOW,
            hostelBlock = "C",
            roomNumber = "303",
            syncStatus = SyncStatus.SYNCED,
            createdAt = 1600L,
            updatedAt = 1600L
        )
        complaintDao.upsertAll(listOf(userAEntity, userBEntity))
        timelineDao.upsertEntries(
            listOf(
                TimelineEntity(
                    localId = "tl-sec-1",
                    remoteId = "rtl-sec-1",
                    complaintLocalId = userAEntity.localId,
                    status = ComplaintStatus.SUBMITTED,
                    note = "Private timeline note",
                    createdAt = 1500L
                )
            )
        )

        // Scenario 4 & 5: User B cannot retrieve User A's complaint by localId or remoteId
        assertNull(complaintDao.getByLocalId("userA-loc-sec", "student-b"))
        assertNull(complaintDao.getByRemoteId("userA-rem-sec", "student-b"))
        assertNull(complaintDao.getById("userA-loc-sec", "student-b"))
        assertNull(complaintDao.getById("userA-rem-sec", "student-b"))
        assertNull(complaintDao.getWithTimelineById("userA-loc-sec", "student-b"))
        assertNull(complaintDao.getWithTimelineById("userA-rem-sec", "student-b"))
        assertNull(complaintDao.observeByLocalId("userA-loc-sec", "student-b").first())
        assertNull(complaintDao.observeByRemoteId("userA-rem-sec", "student-b").first())

        // Parameterization check (SQL injection string cannot bypass owner filter)
        assertNull(complaintDao.getById("userA-loc-sec", "' OR '1'='1"))
        assertNull(complaintDao.observeWithTimelineById("userA-rem-sec", "' OR '1'='1").first())

        // Scenario 6: User B cannot observe User A's complaint through ComplaintWithTimeline Flow
        assertNull(complaintDao.observeWithTimelineByLocalId("userA-loc-sec", "student-b").first())
        assertNull(complaintDao.observeWithTimelineByRemoteId("userA-rem-sec", "student-b").first())
        assertNull(complaintDao.observeWithTimelineById("userA-loc-sec", "student-b").first())
        assertNull(complaintDao.observeWithTimelineById("userA-rem-sec", "student-b").first())

        // Scenario 7: User B cannot retrieve User A's timeline through protected TimelineDao lookups
        assertTrue(timelineDao.getTimelineForComplaint("userA-loc-sec", "student-b").isEmpty())
        assertTrue(timelineDao.getTimelineForComplaint("userA-rem-sec", "student-b").isEmpty())
        assertTrue(timelineDao.observeTimelineForComplaint("userA-loc-sec", "student-b").first().isEmpty())
        assertTrue(timelineDao.observeTimelineForComplaint("userA-rem-sec", "student-b").first().isEmpty())

        // User B also cannot mutate or delete User A's complaint via owner-scoped DAO operations
        assertEquals(0, complaintDao.deleteByLocalId("userA-loc-sec", "student-b"))
        complaintDao.updateSyncState("userA-loc-sec", "student-b", SyncStatus.FAILED, "tampered", 99, 9999L)
        val intact = complaintDao.getByLocalId("userA-loc-sec", "student-a")
        assertNotNull(intact)
        assertEquals(SyncStatus.PENDING, intact!!.syncStatus)
        assertNull(intact.syncError)

        // User B can still access their own complaint
        assertEquals("HC-B202", complaintDao.getById("userB-rem-sec", "student-b")?.ticketId)
    }

    @Test
    fun repositoryAndViewModel_isolateAccountsOfflineAndOnline_andRestoreOnSwitchBackToUserA() = runBlocking {
        // Login as User A
        fakeApi.currentAuthUser = fakeApi.userA
        assertTrue(repository.login("usera@hostel.edu", "Secret@123", "student").isSuccess)

        // Scenario 1: User A creates an online synced complaint with server remoteId + 2 timeline entries
        fakeApi.nextCreatedRemoteId = "rem-repo-a1"
        val pngBytes = createValidPngBytes()
        val syncedDraft = Complaint(
            id = "loc-repo-a1",
            localId = "loc-repo-a1",
            clientRequestId = "req-repo-a1",
            title = "Ceiling Fan Noise",
            description = "Loud rattling noise at speed 3",
            category = ComplaintCategory.ELECTRICAL,
            priority = ComplaintPriority.MEDIUM,
            hostelBlock = "A",
            roomNumber = "204",
            studentId = "spoofed-student-id-ignored" // Repository must ignore arbitrary UI studentId and bind session user
        )
        val syncedResult = repository.submitComplaint(syncedDraft, pngBytes, "image/png")
        assertTrue(syncedResult.isSuccess)
        val syncedSaved = syncedResult.getOrThrow()
        assertEquals("rem-repo-a1", syncedSaved.id)
        assertEquals("loc-repo-a1", syncedSaved.localId)
        assertEquals("student-a", database.complaintDao().getByLocalId("loc-repo-a1", "student-a")?.ownerUserId)

        // Also seed offline pending complaint for User A
        networkAvailable = false
        val pendingDraft = Complaint(
            id = "loc-repo-a2-pend",
            localId = "loc-repo-a2-pend",
            clientRequestId = "req-repo-a2",
            title = "Locker Hinge Broken",
            description = "Door cannot close offline test",
            category = ComplaintCategory.FURNITURE,
            priority = ComplaintPriority.LOW,
            hostelBlock = "A",
            roomNumber = "204",
            studentId = "student-a"
        )
        assertTrue(repository.submitComplaint(pendingDraft).isSuccess)

        // Fetch full detail online with 2 timeline items so timeline is cached in Room
        networkAvailable = true
        fakeApi.complaintsByRemoteId["rem-repo-a1"] = fakeApi.complaintsByRemoteId["rem-repo-a1"]!!.copy(
            timeline = listOf(
                NetworkTimeline(
                    id = "ntl-a-1",
                    status = "submitted",
                    note = "Complaint registered",
                    updatedBy = JsonObject().apply {
                        addProperty("name", "User A")
                        addProperty("role", "student")
                    },
                    createdAt = "2026-11-10T09:00:00.000Z"
                ),
                NetworkTimeline(
                    id = "ntl-a-2",
                    status = "under_review",
                    note = "Warden reviewing request",
                    updatedBy = JsonObject().apply {
                        addProperty("name", "Chief Warden")
                        addProperty("role", "warden")
                    },
                    createdAt = "2026-11-10T10:00:00.000Z"
                )
            )
        )
        assertTrue(repository.fetchComplaint("rem-repo-a1").isSuccess)

        // Scenario 2, 3 & 10: Verify User A views detail & timeline via StudentViewModel
        val viewModel = StudentViewModel(repository, MockAiComplaintAnalyzer())
        val collectors = listOf(
            launch(Dispatchers.Unconfined) { viewModel.observedComplaint.collect {} },
            launch(Dispatchers.Unconfined) { viewModel.observedTimeline.collect {} },
            launch(Dispatchers.Unconfined) { viewModel.complaintDetailsState.collect {} },
            launch(Dispatchers.Unconfined) { viewModel.complaints.collect {} }
        )

        try {
            viewModel.fetchComplaintDetails("rem-repo-a1")
            waitUntil(5000L) {
                viewModel.complaintDetailsState.value is ComplaintDetailsState.Success &&
                    viewModel.observedTimeline.value.size == 2
            }
            assertEquals("Ceiling Fan Noise", viewModel.observedComplaint.value?.title)
            assertEquals(listOf("Complaint registered", "Warden reviewing request"), viewModel.observedTimeline.value.map { it.note })

            // Verify User A also retrieves by localId via Repository
            assertEquals("Ceiling Fan Noise", repository.getComplaint("loc-repo-a1").first()?.title)
            assertEquals(2, repository.getComplaintTimeline("loc-repo-a1").first().size)

            // Logout clears active session and clears ViewModel detail + timeline immediately
            viewModel.logout()
            waitUntil(5000L) {
                repository.getCachedUser() == null &&
                    viewModel.observedComplaint.value == null &&
                    viewModel.observedTimeline.value.isEmpty()
            }
            assertNull(repository.getComplaint("loc-repo-a1").first())
            assertNull(repository.getComplaint("rem-repo-a1").first())
            assertTrue(repository.getComplaintTimeline("loc-repo-a1").first().isEmpty())
            assertTrue(repository.fetchComplaint("loc-repo-a1").isFailure)
            assertTrue(repository.submitComplaint(pendingDraft).isFailure)

            // Switch to User B
            fakeApi.currentAuthUser = fakeApi.userB
            assertTrue(repository.login("userb@hostel.edu", "Secret@123", "student").isSuccess)

            // Scenario 4, 5, 6, 7: User B cannot read User A's synced or pending complaint/timeline
            assertNull(repository.getComplaint("loc-repo-a1").first())
            assertNull(repository.getComplaint("rem-repo-a1").first())
            assertNull(repository.getComplaint("loc-repo-a2-pend").first())
            assertTrue(repository.getComplaintTimeline("loc-repo-a1").first().isEmpty())
            assertTrue(repository.getComplaintTimeline("rem-repo-a1").first().isEmpty())
            assertTrue(repository.getComplaintTimeline("loc-repo-a2-pend").first().isEmpty())

            // Offline fetchComplaint by User B must fail and never fall back to User A's cached Room record
            networkAvailable = false
            assertTrue(repository.fetchComplaint("loc-repo-a1").isFailure)
            assertTrue(repository.fetchComplaint("rem-repo-a1").isFailure)
            assertTrue(repository.fetchComplaint("loc-repo-a2-pend").isFailure)

            // Online 403 from server must fail cleanly without falling back to Room cache and without logging User B out
            networkAvailable = true
            fakeApi.forceForbiddenOnGetComplaint = true
            val forbiddenResult = repository.fetchComplaint("rem-repo-a1")
            assertTrue(forbiddenResult.isFailure)
            assertEquals("student-b", repository.getCachedUser()?.id)
            assertNotNull(tokenManager.getToken.first())
            fakeApi.forceForbiddenOnGetComplaint = false

            // Even if a misconfigured server returned HTTP 200 with student = "student-a", repository rejects ownership mismatch
            val spoofedFetch = repository.fetchComplaint("rem-repo-a1")
            assertTrue(spoofedFetch.isFailure)

            // User B cannot retry User A's pending complaint sync
            assertTrue(repository.retrySyncComplaint("loc-repo-a2-pend").isFailure)
            assertEquals(SyncStatus.PENDING, database.complaintDao().getByLocalId("loc-repo-a2-pend", "student-a")?.syncStatus)

            // ViewModel as User B must expose neither complaint nor timeline when navigated to User A's complaintId
            viewModel.fetchComplaintDetails("rem-repo-a1")
            waitUntil(5000L) { viewModel.complaintDetailsState.value is ComplaintDetailsState.Error }
            assertNull(viewModel.observedComplaint.value)
            assertTrue(viewModel.observedTimeline.value.isEmpty())

            // Scenario 8 & 10: Switch back to User A -> User A can still retrieve complaint, photo, and timeline
            viewModel.logout()
            waitUntil(5000L) { repository.getCachedUser() == null }
            fakeApi.currentAuthUser = fakeApi.userA
            assertTrue(repository.login("usera@hostel.edu", "Secret@123", "student").isSuccess)

            val restoredLocal = repository.getComplaint("loc-repo-a1").first()
            val restoredRemote = repository.getComplaint("rem-repo-a1").first()
            val restoredPending = repository.getComplaint("loc-repo-a2-pend").first()
            assertNotNull(restoredLocal)
            assertNotNull(restoredRemote)
            assertNotNull(restoredPending)
            assertEquals(2, repository.getComplaintTimeline("rem-repo-a1").first().size)
            assertTrue(File(restoredRemote!!.photoUri!!).isFile)

            viewModel.fetchComplaintDetails("rem-repo-a1")
            waitUntil(5000L) {
                viewModel.complaintDetailsState.value is ComplaintDetailsState.Success &&
                    viewModel.observedTimeline.value.size == 2
            }
            assertEquals("Ceiling Fan Noise", viewModel.observedComplaint.value?.title)
        } finally {
            collectors.forEach { it.cancel() }
        }
    }

    @Test
    fun workManagerAndScheduler_syncOnlyAuthenticatedOwnerComplaints() = runBlocking {
        // User A submits an offline pending complaint
        fakeApi.currentAuthUser = fakeApi.userA
        repository.login("usera@hostel.edu", "Secret@123", "student")
        networkAvailable = false
        repository.submitComplaint(
            Complaint(
                id = "wm-userA-loc",
                localId = "wm-userA-loc",
                clientRequestId = "req-wm-userA",
                title = "User A Offline Complaint",
                description = "Pending offline upload",
                category = ComplaintCategory.PLUMBING,
                hostelBlock = "A",
                roomNumber = "101",
                studentId = "student-a"
            ),
            createValidPngBytes(),
            "image/png"
        )

        // Logout User A; verify null active profile does not schedule sync even when ownerUserId is omitted
        repository.logout()
        assertFalse(ComplaintSyncScheduler.scheduleSyncIfPending(context, database))

        // Login as User B with network available -> must neither schedule nor upload User A's pending complaint
        networkAvailable = true
        fakeApi.currentAuthUser = fakeApi.userB
        repository.login("userb@hostel.edu", "Secret@123", "student")
        assertFalse(ComplaintSyncScheduler.scheduleSyncIfPending(context, database))

        val workManager = WorkManager.getInstance(context)
        assertTrue(workManager.getWorkInfosForUniqueWork(ComplaintSyncScheduler.UNIQUE_SYNC_WORK_NAME).get().isEmpty())

        ComplaintSyncWorker.testExecutorProvider = { repository }
        val workerAsUserB = TestListenableWorkerBuilder<ComplaintSyncWorker>(context).build()
        assertEquals(ListenableWorker.Result.success(), workerAsUserB.doWork())
        assertTrue(fakeApi.uploadedClientRequestIds.isEmpty())
        assertEquals(SyncStatus.PENDING, database.complaintDao().getByLocalId("wm-userA-loc", "student-a")?.syncStatus)

        // User B also queues their own offline complaint
        networkAvailable = false
        repository.submitComplaint(
            Complaint(
                id = "wm-userB-loc",
                localId = "wm-userB-loc",
                clientRequestId = "req-wm-userB",
                title = "User B Offline Complaint",
                description = "Must remain pending while User A syncs",
                category = ComplaintCategory.CLEANING,
                hostelBlock = "C",
                roomNumber = "305",
                studentId = "student-b"
            )
        )

        // Switch back to User A and come online -> scheduler detects User A's pending item and worker uploads ONLY User A's complaint
        repository.logout()
        networkAvailable = true
        fakeApi.currentAuthUser = fakeApi.userA
        fakeApi.nextCreatedRemoteId = "rem-wm-userA"
        repository.login("usera@hostel.edu", "Secret@123", "student")

        assertTrue(syncTrigger.scheduleIfPendingTrueCalls >= 1)
        assertTrue(ComplaintSyncScheduler.scheduleSyncIfPending(context, database))
        val enqueued = workManager.getWorkInfosForUniqueWork(ComplaintSyncScheduler.UNIQUE_SYNC_WORK_NAME).get()
        assertEquals(1, enqueued.size)
        assertTrue(enqueued.single().state == WorkInfo.State.ENQUEUED || enqueued.single().state == WorkInfo.State.BLOCKED)

        val workerAsUserA = TestListenableWorkerBuilder<ComplaintSyncWorker>(context).build()
        assertEquals(ListenableWorker.Result.success(), workerAsUserA.doWork())

        assertEquals(listOf("req-wm-userA"), fakeApi.uploadedClientRequestIds)
        val syncedA = database.complaintDao().getByLocalId("wm-userA-loc", "student-a")!!
        val untouchedB = database.complaintDao().getByLocalId("wm-userB-loc", "student-b")!!
        assertEquals(SyncStatus.SYNCED, syncedA.syncStatus)
        assertEquals("rem-wm-userA", syncedA.remoteId)
        assertEquals(SyncStatus.PENDING, untouchedB.syncStatus)
        assertNull(untouchedB.remoteId)
    }

    @Test
    fun inMemoryRepository_isolatesStudentComplaintsAndClearsOnLogout() = runBlocking {
        val inMemoryRepo = InMemoryHostelRepository(fakeApi, tokenManager)

        fakeApi.currentAuthUser = fakeApi.userA
        fakeApi.complaintsByRemoteId["mem-a-1"] = NetworkComplaint(
            id = "mem-a-1",
            ticketId = "HC-M1",
            student = "student-a",
            title = "User A Memory Complaint",
            description = "Visible only to User A",
            category = "other",
            priority = "low",
            hostelBlock = "A",
            roomNumber = "101",
            photoUrl = null,
            aiSummary = null,
            status = "submitted",
            assignedStaff = null,
            resolutionNote = null,
            createdAt = "2026-11-10T09:00:00.000Z",
            updatedAt = "2026-11-10T09:00:00.000Z"
        )
        assertTrue(inMemoryRepo.login("usera@hostel.edu", "Secret@123", "student").isSuccess)
        inMemoryRepo.refreshComplaints()
        assertNotNull(inMemoryRepo.getComplaint("mem-a-1").first())

        inMemoryRepo.logout()
        assertNull(inMemoryRepo.getComplaint("mem-a-1").first())
        assertTrue(inMemoryRepo.getAllComplaints().first().isEmpty())

        fakeApi.currentAuthUser = fakeApi.userB
        assertTrue(inMemoryRepo.login("userb@hostel.edu", "Secret@123", "student").isSuccess)
        assertNull(inMemoryRepo.getComplaint("mem-a-1").first())
    }

    private suspend fun waitUntil(timeoutMs: Long, predicate: () -> Boolean) {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (!predicate()) {
            if (System.currentTimeMillis() >= deadline) {
                throw AssertionError("Condition was not met within ${timeoutMs}ms")
            }
            kotlinx.coroutines.delay(25)
        }
    }

    private fun createValidPngBytes(): ByteArray {
        val bmp = android.graphics.Bitmap.createBitmap(4, 4, android.graphics.Bitmap.Config.ARGB_8888)
        val out = ByteArrayOutputStream()
        bmp.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, out)
        bmp.recycle()
        return out.toByteArray()
    }

    private class CountingSyncTrigger : ComplaintSyncTrigger {
        var scheduleCalls = 0
        var scheduleIfPendingTrueCalls = 0

        override fun scheduleSync() {
            scheduleCalls++
        }

        override fun scheduleSyncIfPending(hasPending: Boolean) {
            if (hasPending) {
                scheduleIfPendingTrueCalls++
                scheduleCalls++
            }
        }
    }

    private class IsolationFakeApiService : ApiService {
        val userA = NetworkUser(
            id = "student-a",
            name = "Student A",
            studentId = "STU-A",
            email = "usera@hostel.edu",
            hostelName = "BH-1",
            hostelBlock = "A",
            roomNumber = "204",
            role = "student"
        )
        val userB = NetworkUser(
            id = "student-b",
            name = "Student B",
            studentId = "STU-B",
            email = "userb@hostel.edu",
            hostelName = "BH-2",
            hostelBlock = "C",
            roomNumber = "305",
            role = "student"
        )
        var currentAuthUser: NetworkUser = userA
        var nextCreatedRemoteId: String? = null
        var forceForbiddenOnGetComplaint: Boolean = false
        val complaintsByRemoteId = linkedMapOf<String, NetworkComplaint>()
        val uploadedClientRequestIds = mutableListOf<String>()
        private var seq = 1

        override suspend fun login(request: LoginRequest): Response<AuthResponse> =
            Response.success(AuthResponse("OK", "jwt-${currentAuthUser.id}", currentAuthUser))

        override suspend fun register(request: RegisterRequest): Response<AuthResponse> =
            Response.success(AuthResponse("OK", "jwt-${currentAuthUser.id}", currentAuthUser))

        override suspend fun getProfile(): Response<ProfileResponse> =
            Response.success(ProfileResponse(currentAuthUser))

        override suspend fun createComplaint(
            idempotencyKey: String?,
            request: ComplaintRequest
        ): Response<ComplaintResponse> {
            val clientReq = request.clientRequestId ?: idempotencyKey ?: "req-${seq++}"
            uploadedClientRequestIds.add(clientReq)
            val remoteId = nextCreatedRemoteId ?: "rem-${seq++}"
            nextCreatedRemoteId = null
            val created = NetworkComplaint(
                id = remoteId,
                ticketId = "HC-$remoteId",
                clientRequestId = clientReq,
                student = currentAuthUser.id,
                title = request.title,
                description = request.description,
                category = request.category.lowercase(),
                priority = request.priority?.lowercase() ?: "medium",
                hostelBlock = request.hostelBlock,
                roomNumber = request.roomNumber,
                photoUrl = request.photoUrl,
                aiSummary = request.aiSummary,
                status = "submitted",
                assignedStaff = null,
                resolutionNote = null,
                createdAt = "2026-11-10T09:00:00.000Z",
                updatedAt = "2026-11-10T09:00:00.000Z",
                timeline = emptyList()
            )
            complaintsByRemoteId[remoteId] = created
            return Response.success(201, ComplaintResponse("Created", created))
        }

        override suspend fun createComplaintWithPhoto(
            idempotencyKey: String?,
            title: RequestBody,
            description: RequestBody,
            category: RequestBody,
            priority: RequestBody?,
            hostelBlock: RequestBody,
            roomNumber: RequestBody,
            aiSummary: RequestBody?,
            clientRequestId: RequestBody?,
            photo: MultipartBody.Part?
        ): Response<ComplaintResponse> {
            val clientReq = clientRequestId?.let { bodyToString(it) } ?: idempotencyKey ?: "req-${seq++}"
            uploadedClientRequestIds.add(clientReq)
            val remoteId = nextCreatedRemoteId ?: "rem-${seq++}"
            nextCreatedRemoteId = null
            val created = NetworkComplaint(
                id = remoteId,
                ticketId = "HC-$remoteId",
                clientRequestId = clientReq,
                student = currentAuthUser.id,
                title = bodyToString(title),
                description = bodyToString(description),
                category = bodyToString(category).lowercase(),
                priority = priority?.let { bodyToString(it).lowercase() } ?: "medium",
                hostelBlock = bodyToString(hostelBlock),
                roomNumber = bodyToString(roomNumber),
                photoUrl = "https://cdn.example.com/uploads/$remoteId.png",
                aiSummary = aiSummary?.let { bodyToString(it) },
                status = "submitted",
                assignedStaff = null,
                resolutionNote = null,
                createdAt = "2026-11-10T09:00:00.000Z",
                updatedAt = "2026-11-10T09:00:00.000Z",
                timeline = emptyList()
            )
            complaintsByRemoteId[remoteId] = created
            return Response.success(201, ComplaintResponse("Created", created))
        }

        private fun bodyToString(body: RequestBody): String {
            val buffer = Buffer()
            body.writeTo(buffer)
            return buffer.readUtf8()
        }

        override suspend fun getComplaints(): Response<ComplaintsListResponse> =
            Response.success(
                ComplaintsListResponse(complaintsByRemoteId.values.filter { it.student == currentAuthUser.id })
            )

        override suspend fun getComplaint(id: String): Response<ComplaintResponse> {
            if (forceForbiddenOnGetComplaint) {
                return Response.error(
                    403,
                    """{"message":"Not authorized to view this complaint"}""".toResponseBody("application/json".toMediaType())
                )
            }
            val found = complaintsByRemoteId[id]
            return if (found != null) {
                Response.success(ComplaintResponse("OK", found))
            } else {
                Response.error(404, """{"message":"Not found"}""".toResponseBody("application/json".toMediaType()))
            }
        }

        override suspend fun analyzeComplaint(request: AiAnalyzeRequest): Response<AiAnalyzeResponse> =
            Response.success(AiAnalyzeResponse("OK", AiAnalysisData("other", "low", "summary")))

        override suspend fun changePassword(request: ChangePasswordRequest) = Response.success(SimpleSuccessResponse(true, "OK"))
        override suspend fun updateProfile(request: UpdateProfileRequest) = Response.success(ProfileResponse(currentAuthUser))
        override suspend fun updateProfilePhoto(photo: MultipartBody.Part) = Response.success(ProfilePhotoResponse("OK", null))
        override suspend fun deleteProfilePhoto() = Response.success(ProfilePhotoResponse("OK", null))
        override suspend fun withdrawComplaint(id: String, request: WithdrawComplaintRequest): Response<ComplaintResponse> = error("unused")
        override suspend fun getWardenDashboard(): Response<WardenDashboardResponse> = error("unused")
        override suspend fun getWardenComplaints(search: String?, status: String?, category: String?, priority: String?): Response<WardenComplaintsResponse> = error("unused")
        override suspend fun getWardenComplaintDetail(id: String): Response<WardenComplaintDetailResponse> = error("unused")
        override suspend fun updateWardenComplaintStatus(id: String, request: UpdateComplaintStatusRequest) = Response.success(SimpleSuccessResponse(true, "OK"))
        override suspend fun assignWardenStaff(id: String, request: AssignStaffRequest) = Response.success(SimpleSuccessResponse(true, "OK"))
        override suspend fun getWardenStaff(filter: String?, search: String?): Response<WardenStaffListResponse> = error("unused")
        override suspend fun createWardenStaff(request: CreateStaffRequest) = Response.success(SimpleSuccessResponse(true, "OK"))
        override suspend fun getWardenStaffDetail(id: String): Response<WardenStaffDetailResponse> = error("unused")
        override suspend fun updateWardenStaff(id: String, request: UpdateStaffRequest) = Response.success(SimpleSuccessResponse(true, "OK"))
        override suspend fun toggleWardenStaffStatus(id: String, request: ToggleStaffStatusRequest) = Response.success(SimpleSuccessResponse(true, "OK"))
        override suspend fun getWardenReports(timeRange: String?): Response<WardenReportsResponse> = error("unused")
        override suspend fun getWardenProfile(): Response<WardenProfileResponse> = error("unused")
        override suspend fun updateWardenProfile(request: UpdateWardenProfileRequest) = Response.success(SimpleSuccessResponse(true, "OK"))
        override suspend fun getStaffTasks(status: String?) = error("unused")
        override suspend fun getStaffTaskDetail(id: String) = error("unused")
        override suspend fun updateStaffTaskStatus(id: String, request: UpdateStaffTaskStatusRequest) = Response.success(SimpleSuccessResponse(true, "OK"))
        override suspend fun completeStaffTask(id: String, request: CompleteStaffTaskRequest) = Response.success(SimpleSuccessResponse(true, "OK"))
        override suspend fun getInAppNotifications() = Response.success(InAppNotificationsResponse(true, 0, emptyList()))
        override suspend fun markInAppNotificationRead(id: String) = Response.success(SimpleSuccessResponse(true, "OK"))
        override suspend fun markAllInAppNotificationsRead() = Response.success(SimpleSuccessResponse(true, "OK"))
    }
}
