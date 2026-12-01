package com.hostelcare.app.data.local

import android.content.Context
import androidx.room.Room
import androidx.room.testing.MigrationTestHelper
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.hostelcare.app.ai.MockAiComplaintAnalyzer
import com.hostelcare.app.data.local.entity.NotificationEntity
import com.hostelcare.app.data.model.NotificationType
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
import com.hostelcare.app.data.remote.InAppNotificationItem
import com.hostelcare.app.data.remote.InAppNotificationsResponse
import com.hostelcare.app.data.remote.LoginRequest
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
import com.hostelcare.app.data.repository.OfflineFirstHostelRepository
import com.hostelcare.app.data.sync.ComplaintSyncTrigger
import com.hostelcare.app.ui.screens.student.StudentNotificationsUiState
import com.hostelcare.app.ui.screens.student.StudentViewModel
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.RequestBody
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import retrofit2.Response
import java.io.File
import java.io.IOException

@RunWith(AndroidJUnit4::class)
class Stage2dMigrationAndNotificationsInstrumentedTest {

    companion object {
        private const val MIGRATION_DB_NAME = "stage2d_migration_test.db"
    }

    @get:Rule
    val migrationHelper = MigrationTestHelper(
        InstrumentationRegistry.getInstrumentation(),
        HostelCareDatabase::class.java
    )

    private lateinit var context: Context
    private lateinit var database: HostelCareDatabase
    private lateinit var tokenManager: TokenManager
    private lateinit var mediaRootDir: File
    private lateinit var photoStorage: LocalPhotoStorage
    private lateinit var fakeApi: FakeNotificationApiService
    private lateinit var repository: OfflineFirstHostelRepository
    private var networkAvailable: Boolean = true

    @Before
    fun setUp() {
        context = InstrumentationRegistry.getInstrumentation().targetContext
        context.deleteDatabase(MIGRATION_DB_NAME)

        database = Room.inMemoryDatabaseBuilder(context, HostelCareDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        tokenManager = TokenManager(context)
        runBlocking { tokenManager.clearToken() }
        mediaRootDir = File(context.filesDir, "stage2d_media_${System.currentTimeMillis()}").apply { mkdirs() }
        photoStorage = LocalPhotoStorage(mediaRootDir)
        fakeApi = FakeNotificationApiService()
        networkAvailable = true
        repository = createRepo()
    }

    @After
    fun tearDown() {
        runBlocking { tokenManager.clearToken() }
        database.close()
        context.deleteDatabase(MIGRATION_DB_NAME)
        mediaRootDir.deleteRecursively()
    }

    private fun createRepo(): OfflineFirstHostelRepository {
        return OfflineFirstHostelRepository(
            context = context,
            apiService = fakeApi,
            tokenManager = tokenManager,
            database = database,
            photoStorage = photoStorage,
            networkChecker = { networkAvailable },
            syncTrigger = object : ComplaintSyncTrigger {
                override fun scheduleSync() {}
                override fun scheduleSyncIfPending(hasPending: Boolean) {}
            }
        )
    }

    @Test
    fun migrate1To2_preservesExistingComplaintsTimelinesProfilesAndEnablesNotifications() = runBlocking {
        // 1. Create schema v1 and populate existing complaints, timelines, and user_profiles records
        migrationHelper.createDatabase(MIGRATION_DB_NAME, 1).apply {
            execSQL(
                """
                INSERT INTO user_profiles (
                    userId, name, email, studentId, staffId, wardenId, gender, phone,
                    collegeName, course, currentYear, semester, hostelName, hostelBlock, roomNumber,
                    profilePhotoRef, hasProfilePhoto, role, isChiefWarden, isActiveSession, cachedAt
                ) VALUES (
                    'student-mig-1', 'Sahil Chaudhary', 'sahil@hostel.edu', '12305507', '', '', 'Male', '9999999999',
                    'Engineering College', 'BTech', '3', '6', 'BH-1', 'A', '204',
                    NULL, 0, 'STUDENT', 0, 1, 1700000000000
                )
                """.trimIndent()
            )
            execSQL(
                """
                INSERT INTO complaints (
                    localId, remoteId, clientRequestId, ownerUserId, studentId, ticketId,
                    title, description, category, priority, hostelName, hostelBlock, roomNumber,
                    localPhotoPath, remotePhotoRef, hasRemotePhoto, completionPhotoRef,
                    aiSummary, aiStatus, aiProvider, status, assignedStaffId,
                    assignmentInstructions, workNotes, resolutionNote, feedbackRating, feedbackNote,
                    syncStatus, syncError, syncAttempts, createdAt, updatedAt, lastSyncedAt
                ) VALUES (
                    'loc-mig-cmp-1', 'srv-mig-1', 'req-mig-1', 'student-mig-1', 'student-mig-1', 'HC-501',
                    'Pipe Leak', 'Washroom pipe leaking', 'PLUMBING', 'HIGH', 'BH-1', 'A', '204',
                    NULL, NULL, 0, NULL,
                    'Summary text', 'completed', 'gemini', 'ASSIGNED', 'staff-1',
                    NULL, NULL, NULL, NULL, NULL,
                    'SYNCED', NULL, 0, 1700000000000, 1700000500000, 1700000500000
                )
                """.trimIndent()
            )
            execSQL(
                """
                INSERT INTO complaint_timeline (
                    localId, remoteId, complaintLocalId, status, note, updatedByName, updatedByRole, createdAt
                ) VALUES (
                    'tl-mig-1', 'rtl-mig-1', 'loc-mig-cmp-1', 'ASSIGNED', 'Plumber assigned', 'Warden', 'warden', 1700000500000
                )
                """.trimIndent()
            )
            close()
        }

        // 2. Run explicit MIGRATION_1_2 and validate schema against exported 2.json
        migrationHelper.runMigrationsAndValidate(
            MIGRATION_DB_NAME,
            2,
            true,
            HostelCareDatabase.MIGRATION_1_2
        ).close()

        // 3. Reopen real Room v2 database using MIGRATION_1_2 and verify ALL v1 records + new notifications work
        val migratedDb = Room.databaseBuilder(
            context,
            HostelCareDatabase::class.java,
            MIGRATION_DB_NAME
        )
            .addMigrations(*HostelCareDatabase.ALL_MIGRATIONS)
            .allowMainThreadQueries()
            .build()

        try {
            val profile = migratedDb.userProfileDao().getProfile("student-mig-1")
            assertNotNull(profile)
            assertEquals("Sahil Chaudhary", profile!!.name)
            assertTrue(profile.isActiveSession)

            val complaints = migratedDb.complaintDao().getAllByOwner("student-mig-1")
            assertEquals(1, complaints.size)
            assertEquals("loc-mig-cmp-1", complaints.single().localId)
            assertEquals("HC-501", complaints.single().ticketId)

            val withTimeline = migratedDb.complaintDao().getWithTimelineById("loc-mig-cmp-1", "student-mig-1")
            assertNotNull(withTimeline)
            assertEquals(1, withTimeline!!.timeline.size)
            assertEquals("Plumber assigned", withTimeline.timeline.single().note)

            // Notifications table is usable right after migration
            migratedDb.notificationDao().upsert(
                NotificationEntity(
                    localId = "n-mig-1",
                    remoteId = "srv-n-1",
                    ownerUserId = "student-mig-1",
                    title = "Plumber Assigned",
                    message = "Task assigned for HC-501",
                    type = NotificationType.COMPLAINT_ASSIGNED,
                    complaintId = "srv-mig-1",
                    isRead = false
                )
            )
            assertEquals(1, migratedDb.notificationDao().getAllByOwner("student-mig-1").size)
            assertEquals(1, migratedDb.notificationDao().observeUnreadCountByOwner("student-mig-1").first())
        } finally {
            migratedDb.close()
        }
    }

    @Test
    fun notificationDao_unreadCountFlowEmissionsAndAccountIsolation() = runBlocking {
        val dao = database.notificationDao()
        val emissions = mutableListOf<Int>()
        val sawZeroInitial = CompletableDeferred<Unit>()
        val sawTwoUnread = CompletableDeferred<Unit>()
        val sawOneUnread = CompletableDeferred<Unit>()
        val sawZeroAfterMarkAll = CompletableDeferred<Unit>()

        val job = launch(Dispatchers.IO) {
            dao.observeUnreadCountByOwner("student-1").collect { count ->
                emissions.add(count)
                if (count == 0 && !sawZeroInitial.isCompleted) sawZeroInitial.complete(Unit)
                if (count == 2 && !sawTwoUnread.isCompleted) sawTwoUnread.complete(Unit)
                if (count == 1 && sawTwoUnread.isCompleted && !sawOneUnread.isCompleted) sawOneUnread.complete(Unit)
                if (count == 0 && sawOneUnread.isCompleted && !sawZeroAfterMarkAll.isCompleted) sawZeroAfterMarkAll.complete(Unit)
            }
        }

        try {
            withTimeout(5000L) { sawZeroInitial.await() }

            dao.upsertAll(
                listOf(
                    NotificationEntity(
                        localId = "loc-s1-1",
                        remoteId = "shared-remote-1",
                        ownerUserId = "student-1",
                        title = "N1",
                        message = "M1",
                        type = NotificationType.COMPLAINT_CREATED,
                        isRead = false,
                        createdAt = 1000L
                    ),
                    NotificationEntity(
                        localId = "loc-s1-2",
                        remoteId = "shared-remote-2",
                        ownerUserId = "student-1",
                        title = "N2",
                        message = "M2",
                        type = NotificationType.COMPLAINT_ASSIGNED,
                        isRead = false,
                        createdAt = 2000L
                    ),
                    // Same remoteId namespace under another user must remain strictly isolated
                    NotificationEntity(
                        localId = "loc-s2-1",
                        remoteId = "shared-remote-1",
                        ownerUserId = "student-2",
                        title = "Other Student Notif",
                        message = "Should not leak",
                        type = NotificationType.SYSTEM,
                        isRead = false,
                        createdAt = 3000L
                    )
                )
            )
            withTimeout(5000L) { sawTwoUnread.await() }

            assertEquals(2, dao.observeByOwner("student-1").first().size)
            assertEquals(1, dao.observeByOwner("student-2").first().size)
            assertEquals("Other Student Notif", dao.observeUnreadByOwner("student-2").first().single().title)

            dao.updateReadStatus("shared-remote-1", "student-1", isRead = true)
            withTimeout(5000L) { sawOneUnread.await() }

            dao.markAllAsRead("student-1")
            withTimeout(5000L) { sawZeroAfterMarkAll.await() }

            // User 2 unread count must remain untouched by User 1 markAllAsRead
            assertEquals(1, dao.observeUnreadCountByOwner("student-2").first())
            assertTrue(emissions.containsAll(listOf(0, 2, 1, 0)))
        } finally {
            job.cancel()
        }
    }

    @Test
    fun repositoryRefresh_deduplicatesPreservesPartialCacheAndSurvivesOfflineRestart() = runBlocking {
        repository.login("sahil@hostel.edu", "Secret@123", "student")

        fakeApi.notificationsByUser["student-1"] = mutableListOf(
            InAppNotificationItem(
                id = "rem-n1",
                title = "Ticket Created",
                message = "Logged HC-101",
                type = "complaint_created",
                complaintId = "cmp-101",
                isRead = false,
                createdAt = "2026-11-28T10:00:00.000Z"
            ),
            InAppNotificationItem(
                id = "rem-n2",
                title = "Assigned",
                message = "Technician assigned",
                type = "complaint_assigned",
                complaintId = "cmp-101",
                isRead = false,
                createdAt = "2026-11-28T11:00:00.000Z"
            )
        )

        // First refresh caches 2 rows
        assertTrue(repository.refreshNotifications().isSuccess)
        val firstRows = database.notificationDao().getAllByOwner("student-1")
        assertEquals(2, firstRows.size)
        val firstLocalIds = firstRows.associate { it.remoteId!! to it.localId }

        // Repeated refresh with updated fields & same remote IDs produces zero duplicates & keeps localIds
        fakeApi.notificationsByUser["student-1"]!![0] = fakeApi.notificationsByUser["student-1"]!![0].copy(
            message = "Logged HC-101 (updated)",
            isRead = true
        )
        assertTrue(repository.refreshNotifications().isSuccess)
        val secondRows = database.notificationDao().getAllByOwner("student-1")
        assertEquals(2, secondRows.size)
        assertEquals(firstLocalIds, secondRows.associate { it.remoteId!! to it.localId })
        assertTrue(secondRows.first { it.remoteId == "rem-n1" }.isRead)

        // Partial/newer server response (like capped limit(50) feed) does NOT delete previously cached rows
        fakeApi.notificationsByUser["student-1"] = mutableListOf(
            InAppNotificationItem(
                id = "rem-n3",
                title = "Resolved",
                message = "Issue resolved",
                type = "complaint_resolved",
                complaintId = "cmp-101",
                isRead = false,
                createdAt = "2026-11-28T12:00:00.000Z"
            )
        )
        assertTrue(repository.refreshNotifications().isSuccess)
        assertEquals(3, database.notificationDao().getAllByOwner("student-1").size)

        // API HTTP 500 error preserves existing cache cleanly
        fakeApi.nextGetNotificationsErrorCode = 500
        val serverErrRes = repository.refreshNotifications()
        assertTrue(serverErrRes.isFailure)
        assertEquals(3, database.notificationDao().getAllByOwner("student-1").size)

        // Offline cold start with fresh repository still reads all 3 cached notifications and unreadCount=2
        fakeApi.nextGetNotificationsErrorCode = null
        networkAvailable = false
        val restartedRepo = createRepo()
        val offlineItems = restartedRepo.observeInAppNotifications("student-1").first()
        assertEquals(3, offlineItems.size)
        assertEquals(2, restartedRepo.observeUnreadNotificationCount("student-1").first())

        // Account switch isolation: Student B sees empty cache and never sees Student A notifications
        restartedRepo.logout()
        networkAvailable = true
        fakeApi.activeUser = fakeApi.student2
        restartedRepo.login("other@hostel.edu", "Secret@123", "student")
        assertTrue(restartedRepo.observeInAppNotifications("student-2").first().isEmpty())
    }

    @Test
    fun markAsRead_updatesRoomImmediatelyAndReportsHonestServerFailureOffline() = runBlocking {
        repository.login("sahil@hostel.edu", "Secret@123", "student")
        fakeApi.notificationsByUser["student-1"] = mutableListOf(
            InAppNotificationItem(
                id = "rem-r1",
                title = "Update 1",
                message = "Unread 1",
                type = "status_updated",
                complaintId = "c-1",
                isRead = false,
                createdAt = "2026-11-28T09:00:00.000Z"
            ),
            InAppNotificationItem(
                id = "rem-r2",
                title = "Update 2",
                message = "Unread 2",
                type = "work_started",
                complaintId = "c-1",
                isRead = false,
                createdAt = "2026-11-28T09:30:00.000Z"
            )
        )
        repository.refreshNotifications()
        assertEquals(2, repository.observeUnreadNotificationCount("student-1").first())

        // Mark single notification read ONLINE -> updates Room + server succeeds
        val onlineMark = repository.markInAppNotificationRead("rem-r1")
        assertTrue(onlineMark.isSuccess)
        assertEquals(listOf("rem-r1"), fakeApi.markedReadIds)
        assertEquals(1, repository.observeUnreadNotificationCount("student-1").first())
        assertTrue(database.notificationDao().findByRemoteIdAndOwner("rem-r1", "student-1")!!.isRead)

        // Mark second notification read OFFLINE -> updates Room immediately WITHOUT deleting item,
        // does NOT claim server updated (returns failure with explicit message)
        networkAvailable = false
        val offlineMark = repository.markInAppNotificationRead("rem-r2")
        assertTrue(offlineMark.isFailure)
        assertTrue(offlineMark.exceptionOrNull()?.message?.contains("server", ignoreCase = true) == true)
        assertEquals(1, fakeApi.markedReadIds.size) // server endpoint NOT hit offline
        assertEquals(0, repository.observeUnreadNotificationCount("student-1").first())
        assertEquals(2, repository.observeInAppNotifications("student-1").first().size)

        // Mark-all-read on server failure (HTTP 500) also updates Room without falsely claiming server success
        database.notificationDao().updateReadStatus("rem-r1", "student-1", isRead = false)
        assertEquals(1, repository.observeUnreadNotificationCount("student-1").first())
        networkAvailable = true
        fakeApi.nextMarkAllErrorCode = 500
        val failedMarkAll = repository.markAllInAppNotificationsRead()
        assertTrue(failedMarkAll.isFailure)
        assertEquals(0, repository.observeUnreadNotificationCount("student-1").first())
        assertEquals(2, repository.observeInAppNotifications("student-1").first().size)
    }

    @Test
    fun studentViewModel_notificationStatesReflectRoomFlowOfflineCacheEmptyAndErrorCleanly() = runBlocking {
        repository.login("sahil@hostel.edu", "Secret@123", "student")
        val viewModel = StudentViewModel(repository, MockAiComplaintAnalyzer())

        val collectors = listOf(
            launch(Dispatchers.Unconfined) { viewModel.notificationsState.collect {} },
            launch(Dispatchers.Unconfined) { viewModel.unreadCount.collect {} },
            launch(Dispatchers.Unconfined) { viewModel.isOfflineMode.collect {} }
        )

        try {
            // 1. Online with genuinely empty server -> Empty state
            fakeApi.notificationsByUser["student-1"] = mutableListOf()
            viewModel.loadNotifications()
            waitUntil(5000L) {
                !viewModel.isNotificationsRefreshing.value &&
                    viewModel.notificationsState.value is StudentNotificationsUiState.Empty
            }
            assertTrue(viewModel.notificationsState.value is StudentNotificationsUiState.Empty)

            // 2. Empty cache + Server HTTP 500 online -> Error state
            fakeApi.nextGetNotificationsErrorCode = 500
            viewModel.loadNotifications()
            waitUntil(5000L) {
                !viewModel.isNotificationsRefreshing.value &&
                    viewModel.notificationsState.value is StudentNotificationsUiState.Error
            }
            assertTrue(viewModel.notificationsState.value is StudentNotificationsUiState.Error)

            // 3. Populate cache online -> Success with unread count = 1
            fakeApi.nextGetNotificationsErrorCode = null
            fakeApi.notificationsByUser["student-1"] = mutableListOf(
                InAppNotificationItem(
                    id = "vm-n1",
                    title = "Resolved",
                    message = "Completed repair",
                    type = "complaint_resolved",
                    complaintId = "cmp-9",
                    isRead = false,
                    createdAt = "2026-11-28T10:00:00.000Z"
                )
            )
            viewModel.loadNotifications()
            waitUntil(5000L) {
                val s = viewModel.notificationsState.value
                s is StudentNotificationsUiState.Success && s.notifications.size == 1 && viewModel.unreadCount.value == 1
            }

            // 4. Cached items stay visible (Success) even when going offline OR server errors!
            networkAvailable = false
            viewModel.loadNotifications()
            waitUntil(5000L) { !viewModel.isNotificationsRefreshing.value && viewModel.isOfflineMode.value }
            val offlineState = viewModel.notificationsState.value as StudentNotificationsUiState.Success
            assertEquals(1, offlineState.notifications.size)
            assertTrue(viewModel.isOfflineMode.value)

            // 5. Mark read updates unreadCount Flow to 0 and records honest server-sync failure message
            var markCallback: Pair<Boolean, String?>? = null
            viewModel.markInAppNotificationRead("vm-n1") { ok, msg ->
                markCallback = ok to msg
            }
            waitUntil(5000L) { markCallback != null && viewModel.unreadCount.value == 0 }
            assertFalse(markCallback!!.first)
            assertTrue(viewModel.notificationsError.value?.contains("server", ignoreCase = true) == true)
        } finally {
            collectors.forEach { it.cancel() }
        }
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

    private class FakeNotificationApiService : ApiService {
        val student1 = NetworkUser(
            id = "student-1",
            name = "Sahil Chaudhary",
            studentId = "12305507",
            email = "sahil@hostel.edu",
            hostelName = "BH-1",
            hostelBlock = "A",
            roomNumber = "204",
            role = "student"
        )
        val student2 = NetworkUser(
            id = "student-2",
            name = "Other Student",
            studentId = "999999",
            email = "other@hostel.edu",
            hostelName = "BH-2",
            hostelBlock = "C",
            roomNumber = "101",
            role = "student"
        )
        var activeUser: NetworkUser = student1
        val notificationsByUser = mutableMapOf<String, MutableList<InAppNotificationItem>>()
        val markedReadIds = mutableListOf<String>()
        var nextGetNotificationsErrorCode: Int? = null
        var nextMarkReadErrorCode: Int? = null
        var nextMarkAllErrorCode: Int? = null

        override suspend fun login(request: LoginRequest): Response<AuthResponse> =
            Response.success(AuthResponse("OK", "jwt-${activeUser.id}", activeUser))

        override suspend fun register(request: RegisterRequest): Response<AuthResponse> =
            Response.success(AuthResponse("OK", "jwt-${activeUser.id}", activeUser))

        override suspend fun getProfile(): Response<ProfileResponse> =
            Response.success(ProfileResponse(activeUser))

        override suspend fun getComplaints(): Response<ComplaintsListResponse> =
            Response.success(ComplaintsListResponse(emptyList()))

        override suspend fun getInAppNotifications(): Response<InAppNotificationsResponse> {
            nextGetNotificationsErrorCode?.let { code ->
                return Response.error(
                    code,
                    """{"message":"Server error ($code)"}""".toResponseBody("application/json".toMediaType())
                )
            }
            val list = notificationsByUser[activeUser.id].orEmpty()
            return Response.success(
                InAppNotificationsResponse(
                    success = true,
                    unreadCount = list.count { !it.isRead },
                    notifications = list
                )
            )
        }

        override suspend fun markInAppNotificationRead(id: String): Response<SimpleSuccessResponse> {
            nextMarkReadErrorCode?.let { code ->
                return Response.error(
                    code,
                    """{"message":"Server error ($code)"}""".toResponseBody("application/json".toMediaType())
                )
            }
            markedReadIds.add(id)
            return Response.success(SimpleSuccessResponse(true, "Marked as read"))
        }

        override suspend fun markAllInAppNotificationsRead(): Response<SimpleSuccessResponse> {
            nextMarkAllErrorCode?.let { code ->
                return Response.error(
                    code,
                    """{"message":"Server error ($code)"}""".toResponseBody("application/json".toMediaType())
                )
            }
            return Response.success(SimpleSuccessResponse(true, "All marked read"))
        }

        override suspend fun changePassword(request: ChangePasswordRequest) = Response.success(SimpleSuccessResponse(true, "OK"))
        override suspend fun updateProfile(request: UpdateProfileRequest) = Response.success(ProfileResponse(activeUser))
        override suspend fun updateProfilePhoto(photo: MultipartBody.Part) = Response.success(ProfilePhotoResponse("OK", null))
        override suspend fun deleteProfilePhoto() = Response.success(ProfilePhotoResponse("OK", null))
        override suspend fun createComplaint(idempotencyKey: String?, request: ComplaintRequest): Response<ComplaintResponse> = error("unused")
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
        ): Response<ComplaintResponse> = error("unused")
        override suspend fun getComplaint(id: String): Response<ComplaintResponse> =
            Response.error(404, """{"message":"Not found"}""".toResponseBody("application/json".toMediaType()))
        override suspend fun withdrawComplaint(id: String, request: WithdrawComplaintRequest): Response<ComplaintResponse> = error("unused")
        override suspend fun analyzeComplaint(request: AiAnalyzeRequest): Response<AiAnalyzeResponse> = error("unused")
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
    }
}
