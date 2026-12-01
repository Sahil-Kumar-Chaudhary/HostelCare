package com.hostelcare.app.data.repository

import android.content.Context
import android.util.Base64
import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.google.gson.JsonObject
import com.hostelcare.app.data.local.HostelCareDatabase
import com.hostelcare.app.data.local.LocalPhotoStorage
import com.hostelcare.app.data.local.entity.ComplaintEntity
import com.hostelcare.app.data.local.entity.TimelineEntity
import com.hostelcare.app.data.local.entity.UserProfileEntity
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
import com.hostelcare.app.data.remote.InAppNotificationItem
import com.hostelcare.app.data.remote.InAppNotificationsResponse
import com.hostelcare.app.data.remote.LoginRequest
import com.hostelcare.app.data.remote.NetworkComplaint
import com.hostelcare.app.data.remote.NetworkTimeline
import com.hostelcare.app.data.remote.NetworkUser
import com.hostelcare.app.data.remote.NetworkWardenScope
import com.hostelcare.app.data.remote.ProfilePhotoResponse
import com.hostelcare.app.data.remote.ProfileResponse
import com.hostelcare.app.data.remote.RegisterRequest
import com.hostelcare.app.data.remote.SimpleSuccessResponse
import com.hostelcare.app.data.remote.StaffStatsData
import com.hostelcare.app.data.remote.StaffTaskDetail
import com.hostelcare.app.data.remote.StaffTaskDetailResponse
import com.hostelcare.app.data.remote.StaffTaskItem
import com.hostelcare.app.data.remote.StaffTasksResponse
import com.hostelcare.app.data.remote.ToggleStaffStatusRequest
import com.hostelcare.app.data.remote.UpdateComplaintStatusRequest
import com.hostelcare.app.data.remote.UpdateProfileRequest
import com.hostelcare.app.data.remote.UpdateStaffRequest
import com.hostelcare.app.data.remote.UpdateStaffTaskStatusRequest
import com.hostelcare.app.data.remote.UpdateWardenProfileRequest
import com.hostelcare.app.data.remote.WardenComplaintDetail
import com.hostelcare.app.data.remote.WardenComplaintDetailResponse
import com.hostelcare.app.data.remote.WardenComplaintsResponse
import com.hostelcare.app.data.remote.WardenDashboardResponse
import com.hostelcare.app.data.remote.WardenProfileData
import com.hostelcare.app.data.remote.WardenProfileResponse
import com.hostelcare.app.data.remote.WardenRecentComplaint
import com.hostelcare.app.data.remote.WardenReportStats
import com.hostelcare.app.data.remote.WardenReportsResponse
import com.hostelcare.app.data.remote.WardenStaffDetail
import com.hostelcare.app.data.remote.WardenStaffDetailResponse
import com.hostelcare.app.data.remote.WardenStaffItem
import com.hostelcare.app.data.remote.WardenStaffListResponse
import com.hostelcare.app.data.remote.WardenStatsData
import com.hostelcare.app.data.remote.WithdrawComplaintRequest
import com.hostelcare.app.data.remote.TokenManager
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.RequestBody
import okhttp3.ResponseBody.Companion.toResponseBody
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
import java.io.IOException

@RunWith(AndroidJUnit4::class)
class OfflineFirstHostelRepositoryTest {

    private lateinit var context: Context
    private lateinit var database: HostelCareDatabase
    private lateinit var tokenManager: TokenManager
    private lateinit var mediaRootDir: File
    private lateinit var photoStorage: LocalPhotoStorage
    private lateinit var fakeApi: FakeApiService
    private lateinit var repository: OfflineFirstHostelRepository
    private var networkAvailable: Boolean = true

    @Before
    fun setUp() {
        context = InstrumentationRegistry.getInstrumentation().targetContext
        database = Room.inMemoryDatabaseBuilder(context, HostelCareDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        tokenManager = TokenManager(context)
        runBlocking { tokenManager.clearToken() }
        mediaRootDir = File(context.filesDir, "test_media_${System.currentTimeMillis()}").apply { mkdirs() }
        photoStorage = LocalPhotoStorage(mediaRootDir)
        fakeApi = FakeApiService()
        networkAvailable = true
        repository = OfflineFirstHostelRepository(
            context = context,
            apiService = fakeApi,
            tokenManager = tokenManager,
            database = database,
            photoStorage = photoStorage,
            networkChecker = { networkAvailable }
        )
    }

    @After
    fun tearDown() {
        runBlocking { tokenManager.clearToken() }
        database.close()
        mediaRootDir.deleteRecursively()
    }

    @Test
    fun loginAndProfileCache_supportsOfflineColdStartAndRejects401Jwt() = runBlocking {
        val loginRes = repository.login("sahil@hostel.edu", "Secret@123", "student")
        assertTrue(loginRes.isSuccess)
        val loggedInUser = loginRes.getOrThrow()
        assertEquals("student-1", loggedInUser.id)
        assertFalse(repository.isOfflineModeFlow().first())

        val cachedEntity = database.userProfileDao().getActiveProfile()
        assertNotNull(cachedEntity)
        assertEquals("student-1", cachedEntity!!.userId)

        // Create a fresh repository instance sharing DB/TokenManager to simulate offline cold start
        networkAvailable = false
        val coldRepo = OfflineFirstHostelRepository(
            context = context,
            apiService = fakeApi,
            tokenManager = tokenManager,
            database = database,
            photoStorage = photoStorage,
            networkChecker = { networkAvailable }
        )
        val offlineUser = coldRepo.getCurrentUser()
        assertNotNull(offlineUser)
        assertEquals("student-1", offlineUser!!.id)
        assertEquals("Sahil Chaudhary", offlineUser.name)
        assertTrue(coldRepo.isOfflineModeFlow().first())

        // Simulate expired JWT when back online -> must clear session & never reuse stale cache
        networkAvailable = true
        fakeApi.getProfileHandler = {
            Response.error(401, """{"message":"Token expired"}""".toResponseBody("application/json".toMediaType()))
        }
        val rejectedUser = coldRepo.getCurrentUser()
        assertNull(rejectedUser)
        assertNull(tokenManager.getToken.first())
        assertNull(database.userProfileDao().getActiveProfile())
    }

    @Test
    fun refreshAndCachedRetrieval_reconcilesRemoteUpdatesAndPreservesPendingRecords() = runBlocking {
        repository.login("sahil@hostel.edu", "Secret@123", "student")

        // Insert a local PENDING unsynced complaint and a SYNCED stale complaint
        val pendingEntity = ComplaintEntity(
            localId = "local-pending-1",
            remoteId = null,
            clientRequestId = "req-pending-1",
            ownerUserId = "student-1",
            studentId = "12305507",
            title = "Offline Draft Issue",
            description = "Waiting to sync",
            hostelBlock = "A",
            roomNumber = "204",
            status = ComplaintStatus.SUBMITTED,
            syncStatus = SyncStatus.PENDING,
            createdAt = 1_700_000_000_000L
        )
        val staleSynced = ComplaintEntity(
            localId = "local-stale-synced",
            remoteId = "srv-deleted-on-server",
            clientRequestId = "req-stale",
            ownerUserId = "student-1",
            title = "Old Resolved",
            description = "Removed remotely",
            hostelBlock = "A",
            roomNumber = "204",
            status = ComplaintStatus.RESOLVED,
            syncStatus = SyncStatus.SYNCED,
            createdAt = 1_699_000_000_000L
        )
        val otherOwnerComplaint = ComplaintEntity(
            localId = "other-user-cmp",
            remoteId = "srv-other-user",
            clientRequestId = "req-other",
            ownerUserId = "student-2",
            title = "Other Student Issue",
            description = "Must remain isolated",
            hostelBlock = "C",
            roomNumber = "101",
            syncStatus = SyncStatus.SYNCED
        )
        database.complaintDao().upsertAll(listOf(pendingEntity, staleSynced, otherOwnerComplaint))

        val base64Jpeg = encodeTestPngDataUri()
        fakeApi.complaints = listOf(
            NetworkComplaint(
                id = "srv-cmp-1",
                ticketId = "HC-1001",
                student = "student-1",
                title = "Broken Shower",
                description = "Shower head detached",
                category = "plumbing",
                priority = "high",
                hostelBlock = "A",
                roomNumber = "204",
                photoUrl = base64Jpeg,
                aiSummary = "Plumbing fixture replacement needed.",
                aiStatus = "completed",
                aiProvider = "gemini",
                status = "assigned",
                assignedStaff = "staff-7",
                resolutionNote = null,
                createdAt = "2026-10-24T10:00:00.000Z",
                updatedAt = "2026-10-24T11:00:00.000Z",
                hostelName = "BH-1",
                timeline = listOf(
                    NetworkTimeline(
                        id = "ntl-1",
                        status = "submitted",
                        note = "Submitted",
                        updatedBy = JsonObject().apply {
                            addProperty("name", "Sahil")
                            addProperty("role", "student")
                        },
                        createdAt = "2026-10-24T10:00:00.000Z"
                    ),
                    NetworkTimeline(
                        id = "ntl-2",
                        status = "assigned",
                        note = "Assigned plumber",
                        updatedBy = JsonObject().apply {
                            addProperty("name", "Warden")
                            addProperty("role", "warden")
                        },
                        createdAt = "2026-10-24T11:00:00.000Z"
                    )
                )
            )
        )

        repository.refreshComplaints()

        val student1Complaints = repository.getComplaintsForStudent("student-1").first()
        // Stale SYNCED row pruned; PENDING row preserved; remote row cached
        assertEquals(2, student1Complaints.size)
        assertTrue(student1Complaints.any { it.localId == "local-pending-1" && it.syncStatus == SyncStatus.PENDING })

        val cachedRemote = student1Complaints.first { it.id == "srv-cmp-1" }
        assertEquals("Broken Shower", cachedRemote.title)
        assertEquals(SyncStatus.SYNCED, cachedRemote.syncStatus)
        assertNotNull(cachedRemote.lastSyncedAt)
        assertEquals(2, cachedRemote.timeline.size)

        // Base64 photo was decoded to file under mediaRootDir and NEVER stored raw in Room
        val entityInDb = database.complaintDao().getByRemoteId("srv-cmp-1", "student-1")!!
        assertNull(entityInDb.remotePhotoRef)
        assertNotNull(entityInDb.localPhotoPath)
        assertTrue(File(entityInDb.localPhotoPath!!).isFile)
        assertEquals(entityInDb.localPhotoPath, cachedRemote.photoUri)

        // Owner isolation: student-2 record untouched
        val student2Complaints = repository.getComplaintsForStudent("student-2").first()
        assertEquals(1, student2Complaints.size)
        assertEquals("srv-other-user", student2Complaints.single().id)

        // Offline refresh failure must NOT clear Room cache
        networkAvailable = false
        repository.refreshComplaints()
        assertEquals(2, repository.getComplaintsForStudent("student-1").first().size)

        // Offline fetchComplaint falls back cleanly to cached Room complaint + timeline
        val offlineDetail = repository.fetchComplaint("srv-cmp-1")
        assertTrue(offlineDetail.isSuccess)
        assertEquals(2, offlineDetail.getOrThrow().timeline.size)
        assertTrue(repository.isOfflineModeFlow().first())
    }

    @Test
    fun timelinePreservationAndAiPersistence_updateRoomFlowAutomatically() = runBlocking {
        repository.login("sahil@hostel.edu", "Secret@123", "student")

        // Detail endpoint has 2 timeline entries
        fakeApi.singleComplaint = NetworkComplaint(
            id = "srv-ai-1",
            ticketId = "HC-202",
            student = "student-1",
            title = "AC tripping breaker",
            description = "Trips MCB after 2 minutes",
            category = "other",
            priority = "low",
            hostelBlock = "B",
            roomNumber = "309",
            photoUrl = null,
            aiSummary = null,
            aiStatus = "processing",
            aiProvider = null,
            status = "under_review",
            assignedStaff = null,
            resolutionNote = null,
            createdAt = "2026-10-25T08:00:00.000Z",
            updatedAt = "2026-10-25T08:05:00.000Z",
            timeline = listOf(
                NetworkTimeline(id = "t1", status = "submitted", note = "Logged", createdAt = "2026-10-25T08:00:00.000Z"),
                NetworkTimeline(id = "t2", status = "under_review", note = "Reviewing", createdAt = "2026-10-25T08:05:00.000Z")
            )
        )
        val fetched = repository.fetchComplaint("srv-ai-1")
        assertTrue(fetched.isSuccess)
        val initialLocalId = fetched.getOrThrow().localId
        assertEquals(2, repository.getComplaintTimeline("srv-ai-1").first().size)

        // Summary list refresh omits `timeline` (`null`) -> must preserve existing 2 timeline rows & localId
        fakeApi.complaints = listOf(
            fakeApi.singleComplaint!!.copy(timeline = null)
        )
        repository.refreshComplaints()
        val afterSummaryRefresh = repository.getComplaint("srv-ai-1").first()!!
        assertEquals(initialLocalId, afterSummaryRefresh.localId)
        assertEquals(2, afterSummaryRefresh.timeline.size)

        // Trigger AI analysis -> updates Room & emits updated AI fields via Flow
        fakeApi.analyzeResponse = AiAnalyzeResponse(
            message = "Analyzed",
            analysis = AiAnalysisData(
                category = "electrical",
                priority = "emergency",
                summary = "Immediate compressor/MCB short inspection required."
            ),
            provider = "gemini"
        )
        fakeApi.singleComplaint = fakeApi.singleComplaint!!.copy(
            category = "electrical",
            priority = "emergency",
            aiSummary = "Immediate compressor/MCB short inspection required.",
            aiStatus = "completed",
            aiProvider = "gemini"
        )
        val aiRes = repository.triggerAiAnalysis("srv-ai-1", forceRetry = true)
        assertTrue(aiRes.isSuccess)

        val observedAfterAi = repository.getComplaint("srv-ai-1").first()!!
        assertEquals("completed", observedAfterAi.aiStatus)
        assertEquals("gemini", observedAfterAi.aiProvider)
        assertEquals(ComplaintCategory.ELECTRICAL, observedAfterAi.category)
        assertEquals(ComplaintPriority.EMERGENCY, observedAfterAi.priority)
        assertEquals("Immediate compressor/MCB short inspection required.", observedAfterAi.aiSummary)
    }

    @Test
    fun onlineFirstSubmission_withPhotoSavesToRoomAndPreservesLocalImage() = runBlocking {
        repository.login("sahil@hostel.edu", "Secret@123", "student")

        val pngBytes = createValidPngBytes()
        fakeApi.createdComplaintResponse = NetworkComplaint(
            id = "srv-created-77",
            ticketId = "HC-777",
            student = "student-1",
            title = "Window Latch Broken",
            description = "Cannot lock window",
            category = "furniture",
            priority = "medium",
            hostelBlock = "A",
            roomNumber = "204",
            photoUrl = "https://cdn.example.com/uploads/win77.png",
            aiSummary = null,
            aiStatus = null,
            aiProvider = null,
            status = "submitted",
            assignedStaff = null,
            resolutionNote = null,
            createdAt = "2026-10-26T09:00:00.000Z",
            updatedAt = "2026-10-26T09:00:00.000Z",
            timeline = null
        )

        val draft = Complaint(
            id = "draft-loc-77",
            localId = "draft-loc-77",
            clientRequestId = "req-submit-77",
            title = "Window Latch Broken",
            description = "Cannot lock window",
            category = ComplaintCategory.FURNITURE,
            priority = ComplaintPriority.MEDIUM,
            hostelBlock = "A",
            roomNumber = "204",
            studentId = "12305507"
        )

        val submitResult = repository.submitComplaint(draft, pngBytes, "image/png")
        assertTrue(submitResult.isSuccess)
        val saved = submitResult.getOrThrow()
        assertEquals("srv-created-77", saved.id)
        assertEquals("draft-loc-77", saved.localId)
        assertEquals(SyncStatus.SYNCED, saved.syncStatus)
        assertNotNull(saved.photoUri)
        assertTrue(File(saved.photoUri!!).isFile)
        assertEquals(1, saved.timeline.size)

        // When offline afterwards, local photo & complaint remain readable in Room
        networkAvailable = false
        val offlineList = repository.getComplaintsForStudent("student-1").first()
        assertEquals(1, offlineList.size)
        assertTrue(File(offlineList.single().photoUri!!).isFile)
    }

    @Test
    fun wardenStaffAndNotificationsCompatibility_remainOperational() = runBlocking {
        val wardenDash = repository.getWardenDashboard()
        assertTrue(wardenDash.isSuccess)
        assertEquals(5, wardenDash.getOrThrow().stats.total)

        val wardenList = repository.getWardenComplaints()
        assertTrue(wardenList.isSuccess)
        assertEquals(1, wardenList.getOrThrow().size)

        val assignRes = repository.assignWardenStaff("w-1", "staff-1", "Priority check")
        assertTrue(assignRes.isSuccess)

        val staffTasks = repository.getStaffTasks()
        assertTrue(staffTasks.isSuccess)
        assertEquals(1, staffTasks.getOrThrow().tasks.size)

        val staffStatus = repository.updateStaffTaskStatus("t-1", "in_progress", "Started")
        assertTrue(staffStatus.isSuccess)

        val notifications = repository.getInAppNotifications()
        assertTrue(notifications.isSuccess)
        assertEquals(1, notifications.getOrThrow().unreadCount)

        // Failure maps IOException cleanly
        fakeApi.throwIoOnWarden = true
        val ioFailure = repository.getWardenDashboard()
        assertTrue(ioFailure.isFailure)
        assertTrue(ioFailure.exceptionOrNull()?.message?.contains("Unable to connect") == true)
    }

    private fun createValidPngBytes(): ByteArray {
        val bmp = android.graphics.Bitmap.createBitmap(4, 4, android.graphics.Bitmap.Config.ARGB_8888)
        val out = ByteArrayOutputStream()
        bmp.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, out)
        bmp.recycle()
        return out.toByteArray()
    }

    private fun encodeTestPngDataUri(): String {
        val b64 = Base64.encodeToString(createValidPngBytes(), Base64.NO_WRAP)
        return "data:image/png;base64,$b64"
    }

    private class FakeApiService : ApiService {
        var complaints: List<NetworkComplaint> = emptyList()
        var singleComplaint: NetworkComplaint? = null
        var createdComplaintResponse: NetworkComplaint? = null
        var analyzeResponse: AiAnalyzeResponse = AiAnalyzeResponse("ok", AiAnalysisData("other", "low", "summary"))
        var throwIoOnWarden: Boolean = false

        var defaultUser = NetworkUser(
            id = "student-1",
            name = "Sahil Chaudhary",
            studentId = "12305507",
            email = "sahil@hostel.edu",
            phone = "9999999999",
            hostelName = "BH-1",
            hostelBlock = "A",
            roomNumber = "204",
            role = "student"
        )

        var getProfileHandler: suspend () -> Response<ProfileResponse> = {
            Response.success(ProfileResponse(defaultUser))
        }

        override suspend fun register(request: RegisterRequest): Response<AuthResponse> =
            Response.success(AuthResponse("Registered", "jwt-reg", defaultUser))

        override suspend fun login(request: LoginRequest): Response<AuthResponse> =
            Response.success(AuthResponse("OK", "jwt-token-123", defaultUser))

        override suspend fun changePassword(request: ChangePasswordRequest): Response<SimpleSuccessResponse> =
            Response.success(SimpleSuccessResponse(true, "Changed"))

        override suspend fun getProfile(): Response<ProfileResponse> = getProfileHandler()

        override suspend fun updateProfile(request: UpdateProfileRequest): Response<ProfileResponse> {
            defaultUser = defaultUser.copy(
                name = request.name,
                email = request.email,
                hostelBlock = request.hostelBlock,
                roomNumber = request.roomNumber,
                phone = request.phone,
                hostelName = request.hostelName
            )
            return Response.success(ProfileResponse(defaultUser))
        }

        override suspend fun updateProfilePhoto(photo: MultipartBody.Part): Response<ProfilePhotoResponse> =
            Response.success(ProfilePhotoResponse("Updated", "https://cdn.example.com/profile.jpg"))

        override suspend fun deleteProfilePhoto(): Response<ProfilePhotoResponse> =
            Response.success(ProfilePhotoResponse("Deleted", null))

        override suspend fun createComplaint(
            idempotencyKey: String?,
            request: ComplaintRequest
        ): Response<ComplaintResponse> =
            Response.success(ComplaintResponse("Created", createdComplaintResponse!!))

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
        ): Response<ComplaintResponse> =
            Response.success(ComplaintResponse("Created", createdComplaintResponse!!))

        override suspend fun getComplaints(): Response<ComplaintsListResponse> =
            Response.success(ComplaintsListResponse(complaints))

        override suspend fun getComplaint(id: String): Response<ComplaintResponse> {
            val found = singleComplaint ?: complaints.find { it.id == id }
            return if (found != null) {
                Response.success(ComplaintResponse("OK", found))
            } else {
                Response.error(404, """{"message":"Not found"}""".toResponseBody("application/json".toMediaType()))
            }
        }

        override suspend fun withdrawComplaint(
            id: String,
            request: WithdrawComplaintRequest
        ): Response<ComplaintResponse> {
            val base = singleComplaint ?: complaints.first()
            return Response.success(ComplaintResponse("Withdrawn", base.copy(status = "withdrawn")))
        }

        override suspend fun analyzeComplaint(request: AiAnalyzeRequest): Response<AiAnalyzeResponse> =
            Response.success(analyzeResponse)

        override suspend fun getWardenDashboard(): Response<WardenDashboardResponse> {
            if (throwIoOnWarden) throw IOException("Offline")
            return Response.success(
                WardenDashboardResponse(
                    success = true,
                    warden = NetworkWardenScope("Warden", "w@hostel.edu", "BH-1", null, true),
                    stats = WardenStatsData(total = 5, pending = 2, inProgress = 2, resolved = 1, priorityIssues = 1),
                    recentComplaints = emptyList()
                )
            )
        }

        override suspend fun getWardenComplaints(
            search: String?,
            status: String?,
            category: String?,
            priority: String?
        ): Response<WardenComplaintsResponse> = Response.success(
            WardenComplaintsResponse(
                success = true,
                count = 1,
                complaints = listOf(
                    WardenRecentComplaint(
                        id = "wc-1",
                        ticketId = "HC-1",
                        title = "Light issue",
                        description = "Bulb out",
                        category = "electrical",
                        priority = "medium",
                        status = "submitted",
                        hostelBlock = "A",
                        roomNumber = "101",
                        photoUrl = null,
                        aiSummary = null,
                        createdAt = null,
                        student = null,
                        assignedStaff = null
                    )
                )
            )
        )

        override suspend fun getWardenComplaintDetail(id: String): Response<WardenComplaintDetailResponse> =
            Response.success(
                WardenComplaintDetailResponse(
                    success = true,
                    complaint = WardenComplaintDetail(
                        id = id,
                        ticketId = "HC-1",
                        title = "Light",
                        description = "Bulb",
                        category = "electrical",
                        priority = "low",
                        status = "submitted",
                        hostelName = "BH-1",
                        hostelBlock = "A",
                        roomNumber = "101",
                        photoUrl = null,
                        completionPhotoUrl = null,
                        aiSummary = null,
                        assignmentInstructions = null,
                        workNotes = null,
                        resolutionNote = null,
                        createdAt = null,
                        student = null,
                        assignedStaff = null
                    )
                )
            )

        override suspend fun updateWardenComplaintStatus(
            id: String,
            request: UpdateComplaintStatusRequest
        ): Response<SimpleSuccessResponse> = Response.success(SimpleSuccessResponse(true, "Updated"))

        override suspend fun assignWardenStaff(
            id: String,
            request: AssignStaffRequest
        ): Response<SimpleSuccessResponse> = Response.success(SimpleSuccessResponse(true, "Assigned"))

        override suspend fun getWardenStaff(filter: String?, search: String?): Response<WardenStaffListResponse> =
            Response.success(WardenStaffListResponse(true, 0, emptyList()))

        override suspend fun createWardenStaff(request: CreateStaffRequest): Response<SimpleSuccessResponse> =
            Response.success(SimpleSuccessResponse(true, "Created"))

        override suspend fun getWardenStaffDetail(id: String): Response<WardenStaffDetailResponse> =
            Response.success(
                WardenStaffDetailResponse(
                    true,
                    WardenStaffDetail(id, "ST-1", "Ravi", "r@h.edu", null, "Electrical", "BH-1", "A")
                )
            )

        override suspend fun updateWardenStaff(id: String, request: UpdateStaffRequest): Response<SimpleSuccessResponse> =
            Response.success(SimpleSuccessResponse(true, "Updated"))

        override suspend fun toggleWardenStaffStatus(
            id: String,
            request: ToggleStaffStatusRequest
        ): Response<SimpleSuccessResponse> = Response.success(SimpleSuccessResponse(true, "Toggled"))

        override suspend fun getWardenReports(timeRange: String?): Response<WardenReportsResponse> =
            Response.success(WardenReportsResponse(true, timeRange ?: "30days", WardenReportStats()))

        override suspend fun getWardenProfile(): Response<WardenProfileResponse> =
            Response.success(
                WardenProfileResponse(
                    true,
                    WardenProfileData("w-1", "W-01", "Warden", "w@h.edu", null, null, "BH-1", null, null, "warden", true)
                )
            )

        override suspend fun updateWardenProfile(request: UpdateWardenProfileRequest): Response<SimpleSuccessResponse> =
            Response.success(SimpleSuccessResponse(true, "Updated"))

        override suspend fun getStaffTasks(status: String?): Response<StaffTasksResponse> =
            Response.success(
                StaffTasksResponse(
                    success = true,
                    stats = StaffStatsData(totalAssigned = 1),
                    tasks = listOf(
                        StaffTaskItem(
                            id = "t-1",
                            ticketId = "HC-10",
                            title = "Fix Fan",
                            description = "Noise",
                            category = "electrical",
                            priority = "low",
                            status = "assigned",
                            hostelName = "BH-1",
                            hostelBlock = "A",
                            roomNumber = "204",
                            photoUrl = null,
                            aiSummary = null,
                            assignmentInstructions = null,
                            workNotes = null,
                            createdAt = null,
                            student = null
                        )
                    )
                )
            )

        override suspend fun getStaffTaskDetail(id: String): Response<StaffTaskDetailResponse> =
            Response.success(
                StaffTaskDetailResponse(
                    true,
                    StaffTaskDetail(
                        id = id,
                        ticketId = "HC-10",
                        title = "Fix Fan",
                        description = "Noise",
                        category = "electrical",
                        priority = "low",
                        status = "assigned",
                        hostelName = "BH-1",
                        hostelBlock = "A",
                        roomNumber = "204",
                        photoUrl = null,
                        completionPhotoUrl = null,
                        assignmentInstructions = null,
                        workNotes = null,
                        aiSummary = null,
                        createdAt = null,
                        student = null
                    )
                )
            )

        override suspend fun updateStaffTaskStatus(
            id: String,
            request: UpdateStaffTaskStatusRequest
        ): Response<SimpleSuccessResponse> = Response.success(SimpleSuccessResponse(true, "Updated"))

        override suspend fun completeStaffTask(
            id: String,
            request: CompleteStaffTaskRequest
        ): Response<SimpleSuccessResponse> = Response.success(SimpleSuccessResponse(true, "Completed"))

        override suspend fun getInAppNotifications(): Response<InAppNotificationsResponse> =
            Response.success(
                InAppNotificationsResponse(
                    success = true,
                    unreadCount = 1,
                    notifications = listOf(
                        InAppNotificationItem(
                            id = "n-1",
                            title = "Complaint Assigned",
                            message = "Technician assigned",
                            type = "complaint_assigned",
                            complaintId = "srv-cmp-1",
                            isRead = false
                        )
                    )
                )
            )

        override suspend fun markInAppNotificationRead(id: String): Response<SimpleSuccessResponse> =
            Response.success(SimpleSuccessResponse(true, "Read"))

        override suspend fun markAllInAppNotificationsRead(): Response<SimpleSuccessResponse> =
            Response.success(SimpleSuccessResponse(true, "All Read"))
    }
}
