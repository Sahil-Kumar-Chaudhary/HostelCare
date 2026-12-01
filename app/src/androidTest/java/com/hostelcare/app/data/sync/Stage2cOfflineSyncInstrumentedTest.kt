package com.hostelcare.app.data.sync

import android.content.Context
import android.util.Log
import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.work.Configuration
import androidx.work.ListenableWorker
import androidx.work.NetworkType
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.testing.TestListenableWorkerBuilder
import androidx.work.testing.WorkManagerTestInitHelper
import com.google.gson.JsonObject
import com.hostelcare.app.ai.MockAiComplaintAnalyzer
import com.hostelcare.app.data.local.HostelCareDatabase
import com.hostelcare.app.data.local.LocalPhotoStorage
import com.hostelcare.app.ui.screens.student.NewComplaintState
import com.hostelcare.app.ui.screens.student.StudentViewModel
import com.hostelcare.app.data.model.Complaint
import com.hostelcare.app.data.model.ComplaintCategory
import com.hostelcare.app.data.model.ComplaintPriority
import com.hostelcare.app.data.model.ComplaintStatus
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
import kotlinx.coroutines.flow.first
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
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import retrofit2.Response
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException

@RunWith(AndroidJUnit4::class)
class Stage2cOfflineSyncInstrumentedTest {

    private lateinit var context: Context
    private lateinit var database: HostelCareDatabase
    private lateinit var tokenManager: TokenManager
    private lateinit var mediaRootDir: File
    private lateinit var photoStorage: LocalPhotoStorage
    private lateinit var api: Stage2cFakeApiService
    private lateinit var syncTrigger: RecordingSyncTrigger
    private lateinit var repository: OfflineFirstHostelRepository
    private var networkAvailable: Boolean = true

    @Before
    fun setUp() {
        context = InstrumentationRegistry.getInstrumentation().targetContext
        WorkManagerTestInitHelper.initializeTestWorkManager(
            context,
            Configuration.Builder()
                .setMinimumLoggingLevel(Log.DEBUG)
                .build()
        )
        database = Room.inMemoryDatabaseBuilder(context, HostelCareDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        tokenManager = TokenManager(context)
        runBlocking { tokenManager.clearToken() }
        mediaRootDir = File(context.filesDir, "stage2c_media_${System.currentTimeMillis()}").apply { mkdirs() }
        photoStorage = LocalPhotoStorage(mediaRootDir)
        api = Stage2cFakeApiService()
        syncTrigger = RecordingSyncTrigger()
        networkAvailable = true
        repository = createRepo()
    }

    @After
    fun tearDown() {
        ComplaintSyncWorker.testExecutorProvider = null
        runBlocking { tokenManager.clearToken() }
        database.close()
        mediaRootDir.deleteRecursively()
    }

    private fun createRepo(): OfflineFirstHostelRepository {
        return OfflineFirstHostelRepository(
            context = context,
            apiService = api,
            tokenManager = tokenManager,
            database = database,
            photoStorage = photoStorage,
            networkChecker = { networkAvailable },
            syncTrigger = syncTrigger
        )
    }

    @Test
    fun offlineSubmission_withoutPhoto_persistsPendingAndSurvivesRestartUntilSyncedByWorker() = runBlocking {
        repository.login("sahil@hostel.edu", "Secret@123", "student")

        networkAvailable = false
        val draft = Complaint(
            id = "offline-draft-1",
            localId = "offline-draft-1",
            clientRequestId = "req-offline-1",
            title = "Water Pipe Leak",
            description = "Heavy dripping under sink",
            category = ComplaintCategory.PLUMBING,
            priority = ComplaintPriority.HIGH,
            hostelBlock = "A",
            roomNumber = "204",
            studentId = "student-1"
        )

        val submitRes = repository.submitComplaint(draft)
        assertTrue(submitRes.isSuccess)
        val savedOffline = submitRes.getOrThrow()
        assertEquals("offline-draft-1", savedOffline.id)
        assertEquals(SyncStatus.PENDING, savedOffline.syncStatus)
        assertEquals(1, syncTrigger.scheduleCalls)
        assertEquals(1, repository.observePendingSyncCount("student-1").first())

        // Simulate app restart with fresh repository instance sharing Room + TokenManager
        val restartedRepo = createRepo()
        val persistedBeforeSync = restartedRepo.getComplaintsForStudent("student-1").first()
        assertEquals(1, persistedBeforeSync.size)
        assertEquals(SyncStatus.PENDING, persistedBeforeSync.single().syncStatus)
        assertEquals("req-offline-1", persistedBeforeSync.single().clientRequestId)

        // Restore internet and execute WorkManager ComplaintSyncWorker
        networkAvailable = true
        ComplaintSyncWorker.testExecutorProvider = { restartedRepo }
        val worker = TestListenableWorkerBuilder<ComplaintSyncWorker>(context).build()
        val workerResult = worker.doWork()
        assertEquals(ListenableWorker.Result.success(), workerResult)

        // Same Room row updated in place (no duplicate row)
        val allEntities = database.complaintDao().getAllByOwner("student-1")
        assertEquals(1, allEntities.size)
        val syncedEntity = allEntities.single()
        assertEquals("offline-draft-1", syncedEntity.localId)
        assertEquals("srv-101", syncedEntity.remoteId)
        assertEquals("HC-101", syncedEntity.ticketId)
        assertEquals(SyncStatus.SYNCED, syncedEntity.syncStatus)
        assertNotNull(syncedEntity.lastSyncedAt)
        assertEquals(0, restartedRepo.observePendingSyncCount("student-1").first())
    }

    @Test
    fun offlineSubmission_withPhoto_uploadsMultipartPreservesLocalFileAndIdempotencyKey() = runBlocking {
        repository.login("sahil@hostel.edu", "Secret@123", "student")

        networkAvailable = false
        val pngBytes = createValidPngBytes()
        val draft = Complaint(
            id = "offline-photo-1",
            localId = "offline-photo-1",
            clientRequestId = "req-photo-idemp-1",
            title = "Broken Switchboard",
            description = "Sparking socket near study desk",
            category = ComplaintCategory.ELECTRICAL,
            priority = ComplaintPriority.EMERGENCY,
            hostelBlock = "B",
            roomNumber = "305",
            studentId = "student-1"
        )

        val submitRes = repository.submitComplaint(draft, pngBytes, "image/png")
        assertTrue(submitRes.isSuccess)
        val offlineSaved = submitRes.getOrThrow()
        assertEquals(SyncStatus.PENDING, offlineSaved.syncStatus)
        assertNotNull(offlineSaved.photoUri)
        val localFile = File(offlineSaved.photoUri!!)
        assertTrue(localFile.isFile)

        // Come back online and sync via Worker
        networkAvailable = true
        ComplaintSyncWorker.testExecutorProvider = { repository }
        val worker = TestListenableWorkerBuilder<ComplaintSyncWorker>(context).build()
        assertEquals(ListenableWorker.Result.success(), worker.doWork())

        // Verify multipart upload received idempotency key + clientRequestId + photo part
        assertEquals(1, api.multipartCalls.size)
        val call = api.multipartCalls.single()
        assertEquals("req-photo-idemp-1", call.idempotencyKey)
        assertEquals("req-photo-idemp-1", call.clientRequestIdPart)
        assertTrue(call.hasPhotoPart)

        // Local photo file is still intact on disk after sync
        assertTrue(localFile.isFile)
        val afterSync = repository.getComplaint("offline-photo-1").first()!!
        assertEquals(SyncStatus.SYNCED, afterSync.syncStatus)
        assertEquals(localFile.absolutePath, afterSync.photoUri)
    }

    @Test
    fun transientFailure_retriesCleanlyAndServerIdempotencyPreventsDuplicates() = runBlocking {
        repository.login("sahil@hostel.edu", "Secret@123", "student")
        networkAvailable = false

        val draft = Complaint(
            id = "offline-retry-1",
            localId = "offline-retry-1",
            clientRequestId = "req-retry-idemp-99",
            title = "WiFi Router Down",
            description = "Floor 2 router blinking red",
            category = ComplaintCategory.INTERNET,
            hostelBlock = "C",
            roomNumber = "212",
            studentId = "student-1"
        )
        repository.submitComplaint(draft)

        // Attempt 1 online: server returns 503 Service Unavailable (or simulated dropped response after insert)
        networkAvailable = true
        api.nextJsonResponses.addLast(
            Response.error(503, """{"message":"Service busy"}""".toResponseBody("application/json".toMediaType()))
        )

        ComplaintSyncWorker.testExecutorProvider = { repository }
        val attempt1Worker = TestListenableWorkerBuilder<ComplaintSyncWorker>(context).build()
        assertEquals(ListenableWorker.Result.retry(), attempt1Worker.doWork())

        val afterTransient = database.complaintDao().getByLocalId("offline-retry-1", "student-1")!!
        assertEquals(SyncStatus.PENDING, afterTransient.syncStatus)
        assertEquals(1, afterTransient.syncAttempts)

        // Bounded retry guard stops looping if MAX_TRANSIENT_RETRY_ATTEMPTS reached
        api.nextJsonResponses.addLast(
            Response.error(503, """{"message":"Still busy"}""".toResponseBody("application/json".toMediaType()))
        )
        val maxAttemptWorker = TestListenableWorkerBuilder<ComplaintSyncWorker>(context)
            .setRunAttemptCount(ComplaintSyncWorker.MAX_TRANSIENT_RETRY_ATTEMPTS)
            .build()
        assertEquals(ListenableWorker.Result.failure(), maxAttemptWorker.doWork())

        // Attempt 3: server succeeds using idempotent replay (reuses same clientRequestId -> single server row)
        val finalWorker = TestListenableWorkerBuilder<ComplaintSyncWorker>(context).build()
        assertEquals(ListenableWorker.Result.success(), finalWorker.doWork())

        // All attempts sent the exact same clientRequestId & Idempotency-Key
        assertEquals(3, api.jsonCalls.size)
        assertTrue(api.jsonCalls.all { it.idempotencyKey == "req-retry-idemp-99" && it.request.clientRequestId == "req-retry-idemp-99" })
        assertEquals(1, api.serverComplaintsByClientReqId.size)
        assertEquals(SyncStatus.SYNCED, database.complaintDao().getByLocalId("offline-retry-1", "student-1")!!.syncStatus)
    }

    @Test
    fun authFailure401_marksFailedClearsSessionAndStopsRetryLoop() = runBlocking {
        repository.login("sahil@hostel.edu", "Secret@123", "student")
        networkAvailable = false
        repository.submitComplaint(
            Complaint(
                id = "offline-auth-1",
                localId = "offline-auth-1",
                clientRequestId = "req-auth-1",
                title = "Door Hinges Loose",
                description = "Needs tightening",
                category = ComplaintCategory.FURNITURE,
                hostelBlock = "A",
                roomNumber = "204",
                studentId = "student-1"
            )
        )

        networkAvailable = true
        api.nextJsonResponses.addLast(
            Response.error(401, """{"message":"Token expired"}""".toResponseBody("application/json".toMediaType()))
        )

        ComplaintSyncWorker.testExecutorProvider = { repository }
        val worker = TestListenableWorkerBuilder<ComplaintSyncWorker>(context).build()
        val result = worker.doWork()

        assertEquals(ListenableWorker.Result.failure(), result)
        val entity = database.complaintDao().getByLocalId("offline-auth-1", "student-1")!!
        assertEquals(SyncStatus.FAILED, entity.syncStatus)
        assertEquals(emptyList<Any>(), database.complaintDao().getAutoSyncQueue("student-1"))
    }

    @Test
    fun multiplePendingComplaints_andMultiAccountIsolation_andNonFatalAiFailure() = runBlocking {
        // Student A logs in and queues 2 complaints offline (created at different times)
        repository.login("sahil@hostel.edu", "Secret@123", "student")
        networkAvailable = false
        repository.submitComplaint(
            Complaint(
                id = "s1-c1",
                localId = "s1-c1",
                clientRequestId = "req-s1-1",
                title = "First Issue",
                description = "Queued first",
                category = ComplaintCategory.PLUMBING,
                hostelBlock = "A",
                roomNumber = "101",
                studentId = "student-1",
                createdAt = 1_000L
            )
        )
        repository.submitComplaint(
            Complaint(
                id = "s1-c2",
                localId = "s1-c2",
                clientRequestId = "req-s1-2",
                title = "Second Issue",
                description = "Queued second",
                category = ComplaintCategory.ELECTRICAL,
                hostelBlock = "A",
                roomNumber = "102",
                studentId = "student-1",
                createdAt = 2_000L
            )
        )

        // Student A logs out; Student B logs in -> must not see or upload Student A's complaints
        repository.logout()
        networkAvailable = true
        api.nextUser = NetworkUser(
            id = "student-2",
            name = "Other Student",
            studentId = "999999",
            email = "other@hostel.edu",
            hostelName = "BH-2",
            hostelBlock = "C",
            roomNumber = "301",
            role = "student"
        )
        repository.login("other@hostel.edu", "Secret@123", "student")
        assertTrue(repository.getComplaintsForStudent("student-2").first().isEmpty())
        val student2Outcome = repository.synchronizePendingComplaints()
        assertEquals(SyncBatchStatus.NO_PENDING_WORK, student2Outcome.status)
        assertEquals(0, api.jsonCalls.size)

        // Student A logs back in and AI service throws HTTP 500 -> complaints still sync in FIFO order and stay SYNCED
        repository.logout()
        api.nextUser = api.defaultStudent1
        repository.login("sahil@hostel.edu", "Secret@123", "student")
        api.aiThrowsFailure = true

        val student1Outcome = repository.synchronizePendingComplaints()
        assertEquals(SyncBatchStatus.SUCCESS, student1Outcome.status)
        assertEquals(2, student1Outcome.uploadedCount)
        assertEquals(listOf("req-s1-1", "req-s1-2"), api.jsonCalls.map { it.idempotencyKey })
        assertEquals(SyncStatus.SYNCED, database.complaintDao().getByLocalId("s1-c1", "student-1")!!.syncStatus)
        assertEquals(SyncStatus.SYNCED, database.complaintDao().getByLocalId("s1-c2", "student-1")!!.syncStatus)
    }

    @Test
    fun workManagerScheduler_skipsWhenEmptyAndEnqueuesUniqueConnectedWorkWhenPending() = runBlocking {
        repository.login("sahil@hostel.edu", "Secret@123", "student")
        val workManager = WorkManager.getInstance(context)

        // Empty DB -> no work enqueued
        assertFalse(ComplaintSyncScheduler.scheduleSyncIfPending(context, database, "student-1"))
        val emptyInfos = workManager.getWorkInfosForUniqueWork(ComplaintSyncScheduler.UNIQUE_SYNC_WORK_NAME).get()
        assertTrue(emptyInfos.isEmpty())

        // FAILED-only DB -> auto-sync scheduler does NOT loop
        repository.submitComplaint(
            Complaint(
                id = "wm-failed-1",
                localId = "wm-failed-1",
                clientRequestId = "req-wm-failed",
                title = "Permanent Bad Request",
                description = "Will fail",
                category = ComplaintCategory.OTHER,
                hostelBlock = "A",
                roomNumber = "101",
                studentId = "student-1"
            )
        )
        val failedRow = database.complaintDao().getByLocalId("wm-failed-1", "student-1")!!
        database.complaintDao().upsert(failedRow.copy(syncStatus = SyncStatus.FAILED, syncError = "Invalid"))
        assertFalse(ComplaintSyncScheduler.scheduleSyncIfPending(context, database, "student-1"))

        // PENDING row -> enqueues unique work with CONNECTED network constraint
        networkAvailable = false
        repository.submitComplaint(
            Complaint(
                id = "wm-pending-1",
                localId = "wm-pending-1",
                clientRequestId = "req-wm-pending",
                title = "Needs Sync",
                description = "Queued",
                category = ComplaintCategory.OTHER,
                hostelBlock = "A",
                roomNumber = "101",
                studentId = "student-1"
            )
        )
        assertTrue(ComplaintSyncScheduler.scheduleSyncIfPending(context, database, "student-1"))
        val scheduledInfos = workManager.getWorkInfosForUniqueWork(ComplaintSyncScheduler.UNIQUE_SYNC_WORK_NAME).get()
        assertEquals(1, scheduledInfos.size)
        val info = scheduledInfos.single()
        assertTrue(info.state == WorkInfo.State.ENQUEUED || info.state == WorkInfo.State.BLOCKED)
        assertEquals(NetworkType.CONNECTED, info.constraints.requiredNetworkType)
    }

    @Test
    fun retrySyncComplaint_recoversFailedDraftWhenValidAndUpdatesExistingRow() = runBlocking {
        repository.login("sahil@hostel.edu", "Secret@123", "student")
        networkAvailable = false

        val pngBytes = createValidPngBytes()
        val draft = Complaint(
            id = "retry-failed-1",
            localId = "retry-failed-1",
            clientRequestId = "req-manual-retry-1",
            title = "Window Glass Cracked",
            description = "Corner crack needs repair",
            category = ComplaintCategory.FURNITURE,
            hostelBlock = "A",
            roomNumber = "204",
            studentId = "student-1"
        )
        repository.submitComplaint(draft, pngBytes, "image/png")

        // Simulate prior FAILED state (e.g. from temporary 400 / recovered file issue)
        val stored = database.complaintDao().getByLocalId("retry-failed-1", "student-1")!!
        database.complaintDao().upsert(
            stored.copy(
                syncStatus = SyncStatus.FAILED,
                syncError = "Previous sync error"
            )
        )

        networkAvailable = true
        val retryRes = repository.retrySyncComplaint("retry-failed-1")
        assertTrue(retryRes.isSuccess)

        val updated = database.complaintDao().getByLocalId("retry-failed-1", "student-1")!!
        assertEquals(SyncStatus.SYNCED, updated.syncStatus)
        assertEquals(null, updated.syncError)
        assertNotNull(updated.remoteId)
        assertTrue(File(updated.localPhotoPath!!).isFile)
    }

    @Test
    fun studentViewModel_offlineSubmitAndManualSyncUpdateStatesAndRoom() = runBlocking {
        repository.login("sahil@hostel.edu", "Secret@123", "student")
        networkAvailable = false

        val viewModel = StudentViewModel(repository, MockAiComplaintAnalyzer())
        viewModel.startNewComplaint(
            Complaint(
                id = "vm-off-1",
                localId = "vm-off-1",
                clientRequestId = "req-vm-off-1",
                title = "Broken Desk Lamp",
                description = "Power button stuck",
                category = ComplaintCategory.ELECTRICAL,
                hostelBlock = "A",
                roomNumber = "204",
                studentId = "student-1"
            )
        )
        val assignedLocalId = viewModel.draftComplaint.value!!.localId
        viewModel.submitComplaint()

        var deadline = System.currentTimeMillis() + 5000L
        while (viewModel.newComplaintState.value !is NewComplaintState.Success &&
            System.currentTimeMillis() < deadline
        ) {
            kotlinx.coroutines.delay(25)
        }
        val state = viewModel.newComplaintState.value as NewComplaintState.Success
        assertTrue(state.isQueuedOffline)
        assertEquals(assignedLocalId, state.complaintId)
        assertEquals(1, repository.observePendingSyncCount("student-1").first())

        networkAvailable = true
        var syncCallbackResult: Pair<Boolean, String>? = null
        viewModel.syncPendingComplaints { ok, msg ->
            syncCallbackResult = ok to msg
        }
        deadline = System.currentTimeMillis() + 5000L
        while (syncCallbackResult == null && System.currentTimeMillis() < deadline) {
            kotlinx.coroutines.delay(25)
        }
        assertNotNull(syncCallbackResult)
        assertTrue(syncCallbackResult!!.first)
        assertEquals(0, repository.observePendingSyncCount("student-1").first())
    }

    private fun createValidPngBytes(): ByteArray {
        val bmp = android.graphics.Bitmap.createBitmap(4, 4, android.graphics.Bitmap.Config.ARGB_8888)
        val out = ByteArrayOutputStream()
        bmp.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, out)
        bmp.recycle()
        return out.toByteArray()
    }

    private class RecordingSyncTrigger : ComplaintSyncTrigger {
        var scheduleCalls = 0
        override fun scheduleSync() {
            scheduleCalls++
        }
        override fun scheduleSyncIfPending(hasPending: Boolean) {
            if (hasPending) scheduleCalls++
        }
    }

    private data class RecordedJsonCall(
        val idempotencyKey: String?,
        val request: ComplaintRequest
    )

    private data class RecordedMultipartCall(
        val idempotencyKey: String?,
        val clientRequestIdPart: String?,
        val hasPhotoPart: Boolean
    )

    private class Stage2cFakeApiService : ApiService {
        val defaultStudent1 = NetworkUser(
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
        var nextUser: NetworkUser = defaultStudent1
        val jsonCalls = mutableListOf<RecordedJsonCall>()
        val multipartCalls = mutableListOf<RecordedMultipartCall>()
        val nextJsonResponses = ArrayDeque<Response<ComplaintResponse>>()
        val serverComplaintsByClientReqId = linkedMapOf<String, NetworkComplaint>()
        private var seq = 100
        var aiThrowsFailure = false

        override suspend fun login(request: LoginRequest): Response<AuthResponse> =
            Response.success(AuthResponse("OK", "jwt-${nextUser.id}", nextUser))

        override suspend fun register(request: RegisterRequest): Response<AuthResponse> =
            Response.success(AuthResponse("OK", "jwt-${nextUser.id}", nextUser))

        override suspend fun getProfile(): Response<ProfileResponse> =
            Response.success(ProfileResponse(nextUser))

        override suspend fun createComplaint(
            idempotencyKey: String?,
            request: ComplaintRequest
        ): Response<ComplaintResponse> {
            jsonCalls.add(RecordedJsonCall(idempotencyKey, request))
            if (nextJsonResponses.isNotEmpty()) {
                return nextJsonResponses.removeFirst()
            }
            val key = request.clientRequestId ?: idempotencyKey ?: "anon-${seq++}"
            val existing = serverComplaintsByClientReqId[key]
            if (existing != null) {
                return Response.success(200, ComplaintResponse("Replay", existing))
            }
            seq++
            val created = NetworkComplaint(
                id = "srv-$seq",
                ticketId = "HC-$seq",
                clientRequestId = key,
                student = nextUser.id,
                title = request.title,
                description = request.description,
                category = request.category.lowercase(),
                priority = request.priority?.lowercase() ?: "medium",
                hostelBlock = request.hostelBlock,
                roomNumber = request.roomNumber,
                photoUrl = request.photoUrl,
                aiSummary = request.aiSummary,
                aiStatus = "pending",
                aiProvider = null,
                status = "submitted",
                assignedStaff = null,
                resolutionNote = null,
                createdAt = "2026-10-30T10:00:00.000Z",
                updatedAt = "2026-10-30T10:00:00.000Z",
                timeline = null
            )
            serverComplaintsByClientReqId[key] = created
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
            val clientReqStr = clientRequestId?.let { bodyToString(it) }
            multipartCalls.add(
                RecordedMultipartCall(
                    idempotencyKey = idempotencyKey,
                    clientRequestIdPart = clientReqStr,
                    hasPhotoPart = photo != null
                )
            )
            val key = clientReqStr ?: idempotencyKey ?: "photo-${seq++}"
            seq++
            val created = NetworkComplaint(
                id = "srv-$seq",
                ticketId = "HC-$seq",
                clientRequestId = key,
                student = nextUser.id,
                title = bodyToString(title),
                description = bodyToString(description),
                category = bodyToString(category).lowercase(),
                priority = priority?.let { bodyToString(it).lowercase() } ?: "medium",
                hostelBlock = bodyToString(hostelBlock),
                roomNumber = bodyToString(roomNumber),
                photoUrl = "https://cdn.example.com/uploads/$seq.png",
                aiSummary = null,
                aiStatus = "pending",
                aiProvider = null,
                status = "submitted",
                assignedStaff = null,
                resolutionNote = null,
                createdAt = "2026-10-30T10:00:00.000Z",
                updatedAt = "2026-10-30T10:00:00.000Z",
                timeline = null
            )
            serverComplaintsByClientReqId[key] = created
            return Response.success(201, ComplaintResponse("Created", created))
        }

        private fun bodyToString(body: RequestBody): String {
            val buffer = Buffer()
            body.writeTo(buffer)
            return buffer.readUtf8()
        }

        override suspend fun getComplaints(): Response<ComplaintsListResponse> =
            Response.success(
                ComplaintsListResponse(
                    serverComplaintsByClientReqId.values.filter { it.student == nextUser.id }
                )
            )

        override suspend fun getComplaint(id: String): Response<ComplaintResponse> {
            val found = serverComplaintsByClientReqId.values.find { it.id == id }
            return if (found != null) {
                Response.success(ComplaintResponse("OK", found))
            } else {
                Response.error(404, """{"message":"Not found"}""".toResponseBody("application/json".toMediaType()))
            }
        }

        override suspend fun analyzeComplaint(request: AiAnalyzeRequest): Response<AiAnalyzeResponse> {
            if (aiThrowsFailure) throw IOException("AI unreachable")
            return Response.success(
                AiAnalyzeResponse("OK", AiAnalysisData("other", "low", "summary"))
            )
        }

        override suspend fun changePassword(request: ChangePasswordRequest) = Response.success(SimpleSuccessResponse(true, "OK"))
        override suspend fun updateProfile(request: UpdateProfileRequest) = Response.success(ProfileResponse(nextUser))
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
