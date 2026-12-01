package com.hostelcare.app.data.sync

import androidx.work.BackoffPolicy
import androidx.work.NetworkType
import com.hostelcare.app.ai.AiComplaintAnalyzer
import com.hostelcare.app.data.local.LocalPhotoStorage
import com.hostelcare.app.data.local.entity.ComplaintEntity
import com.hostelcare.app.data.local.mapper.HostelCareMappers.toDomain
import com.hostelcare.app.data.model.AiAnalysisResult
import com.hostelcare.app.data.model.Complaint
import com.hostelcare.app.data.model.ComplaintCategory
import com.hostelcare.app.data.model.ComplaintPriority
import com.hostelcare.app.data.model.ComplaintStatus
import com.hostelcare.app.data.model.Notification
import com.hostelcare.app.data.model.Role
import com.hostelcare.app.data.model.Staff
import com.hostelcare.app.data.model.SyncStatus
import com.hostelcare.app.data.model.User
import com.hostelcare.app.data.remote.ChangePasswordRequest
import com.hostelcare.app.data.remote.CreateStaffRequest
import com.hostelcare.app.data.remote.InAppNotificationsResponse
import com.hostelcare.app.data.remote.UpdateStaffRequest
import com.hostelcare.app.data.remote.WardenComplaintDetail
import com.hostelcare.app.data.remote.WardenDashboardResponse
import com.hostelcare.app.data.remote.WardenProfileData
import com.hostelcare.app.data.remote.WardenRecentComplaint
import com.hostelcare.app.data.remote.WardenReportsResponse
import com.hostelcare.app.data.remote.WardenStaffDetail
import com.hostelcare.app.data.remote.WardenStaffItem
import com.hostelcare.app.data.repository.HostelRepository
import com.hostelcare.app.ui.screens.student.NewComplaintState
import com.hostelcare.app.ui.screens.student.StudentViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.file.Files

class Stage2cSyncUnitTest {

    @Test
    fun buildSyncRequest_configuresConnectedNetworkAndExponentialBackoff() {
        val request = ComplaintSyncScheduler.buildSyncRequest()
        val spec = request.workSpec

        assertEquals(NetworkType.CONNECTED, spec.constraints.requiredNetworkType)
        assertEquals(BackoffPolicy.EXPONENTIAL, spec.backoffPolicy)
        assertEquals(ComplaintSyncScheduler.BACKOFF_SECONDS * 1000L, spec.backoffDelayDuration)
        assertTrue(request.tags.contains(ComplaintSyncScheduler.SYNC_WORK_TAG))
    }

    @Test
    fun offlinePendingEntity_mapsDistinctLocalIdentityAndSyncStatus() {
        val entity = ComplaintEntity(
            localId = "local-uuid-123",
            remoteId = null,
            clientRequestId = "req-uuid-123",
            ownerUserId = "student-1",
            studentId = "student-1",
            title = "Fan Not Working",
            description = "Ceiling fan stopped spinning",
            category = ComplaintCategory.ELECTRICAL,
            priority = ComplaintPriority.HIGH,
            hostelBlock = "B",
            roomNumber = "108",
            localPhotoPath = "/data/user/0/com.hostelcare.app/files/hostelcare_media/complaints/complaint_local-uuid-123.jpg",
            syncStatus = SyncStatus.PENDING
        )

        val domain = entity.toDomain()
        assertEquals("local-uuid-123", domain.id)
        assertEquals("local-uuid-123", domain.localId)
        assertEquals("req-uuid-123", domain.clientRequestId)
        assertEquals(SyncStatus.PENDING, domain.syncStatus)
        assertEquals(ComplaintStatus.SUBMITTED, domain.status)
        assertTrue(domain.photoUri!!.endsWith(".jpg"))
    }

    @Test
    fun localPhotoStorage_readsSavedComplaintBytesAndDetectsMime() {
        val tempRoot = Files.createTempDirectory("stage2c_photo_test").toFile()
        try {
            val storage = LocalPhotoStorage(tempRoot)
            // Minimal valid PNG signature header accepted by JVM fallback validator
            val pngStub = byteArrayOf(
                0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A,
                0x00, 0x00, 0x00, 0x0D
            )
            val savedPath = storage.saveComplaintPhotoBytes("loc-1", pngStub, "image/png")
            assertNotNull(savedPath)

            val readBack = storage.readComplaintPhotoBytes(savedPath)
            assertNotNull(readBack)
            assertEquals("image/png", readBack!!.second)
            assertEquals(pngStub.size, readBack.first.size)

            assertNull(storage.readComplaintPhotoBytes("${tempRoot.absolutePath}/missing.jpg"))
        } finally {
            tempRoot.deleteRecursively()
        }
    }

    @Test
    fun newComplaintStateAndRepositoryDefaults_supportOfflineQueueFeedback() = runBlocking(Dispatchers.Default) {
        val repo = FakeUnitRepository(
            returnedComplaintSyncStatus = SyncStatus.PENDING,
            syncOutcome = SyncBatchOutcome(SyncBatchStatus.SUCCESS, uploadedCount = 1)
        )
        val offlineState = NewComplaintState.Success(complaintId = "loc-42", isQueuedOffline = true)
        val defaultOnlineState = NewComplaintState.Success(complaintId = "srv-42")
        assertTrue(offlineState.isQueuedOffline)
        assertFalse(defaultOnlineState.isQueuedOffline)

        val submitted = repo.submitComplaint(
            Complaint(
                id = "loc-42",
                localId = "loc-42",
                clientRequestId = "req-42",
                title = "Tap leaking",
                description = "Constant drip in washroom",
                category = ComplaintCategory.PLUMBING,
                hostelBlock = "A",
                roomNumber = "202",
                studentId = "student-1"
            )
        ).getOrThrow()
        assertEquals(SyncStatus.PENDING, submitted.syncStatus)

        val outcome = repo.synchronizePendingComplaintsNow()
        assertEquals(SyncBatchStatus.SUCCESS, outcome.status)
        assertEquals(1, outcome.uploadedCount)
        assertTrue(repo.retrySyncComplaint("loc-42").isSuccess)
    }

    private object NoOpAnalyzer : AiComplaintAnalyzer {
        override suspend fun analyzeComplaint(
            title: String,
            description: String,
            category: ComplaintCategory
        ): Result<AiAnalysisResult> {
            return Result.success(AiAnalysisResult(category, ComplaintPriority.LOW, "ok"))
        }
    }

    private class FakeUnitRepository(
        private val returnedComplaintSyncStatus: SyncStatus,
        private val syncOutcome: SyncBatchOutcome
    ) : HostelRepository {
        var triggerAiCalled = false
        var refreshCalled = false
        var syncNowCalled = false
        var retriedLocalId: String? = null

        private val userFlow = MutableStateFlow<User?>(
            User(id = "student-1", name = "Sahil", email = "sahil@test.edu", role = Role.STUDENT)
        )

        override suspend fun submitComplaint(
            complaint: Complaint,
            photoBytes: ByteArray?,
            mimeType: String?
        ): Result<Complaint> {
            return Result.success(
                complaint.copy(
                    id = complaint.localId,
                    syncStatus = returnedComplaintSyncStatus
                )
            )
        }

        override suspend fun refreshComplaints() {
            refreshCalled = true
        }

        override suspend fun triggerAiAnalysis(complaintId: String, forceRetry: Boolean): Result<Unit> {
            triggerAiCalled = true
            return Result.success(Unit)
        }

        override suspend fun synchronizePendingComplaintsNow(): SyncBatchOutcome {
            syncNowCalled = true
            return syncOutcome
        }

        override suspend fun retrySyncComplaint(localId: String): Result<Unit> {
            retriedLocalId = localId
            return Result.success(Unit)
        }

        override suspend fun login(email: String, password: String, portal: String?) = error("unused")
        override suspend fun registerStudent(user: User, password: String, confirmPassword: String, acceptedTerms: Boolean) = error("unused")
        override suspend fun getCurrentUser(): User? = userFlow.value
        override suspend fun logout() {}
        override suspend fun updateUser(user: User): Result<User> = Result.success(user)
        override suspend fun updateProfilePhoto(photoBytes: ByteArray, mimeType: String) = Result.success("")
        override suspend fun deleteProfilePhoto() = Result.success(Unit)
        override fun currentUserFlow(): Flow<User?> = userFlow
        override fun getComplaintsForStudent(studentId: String): Flow<List<Complaint>> = flowOf(emptyList())
        override suspend fun fetchComplaint(id: String) = Result.failure<Complaint>(Exception("unused"))
        override suspend fun withdrawComplaint(complaintId: String, reason: String?) = Result.failure<Complaint>(Exception("unused"))
        override fun getAllComplaints(): Flow<List<Complaint>> = flowOf(emptyList())
        override fun getComplaint(id: String): Flow<Complaint?> = flowOf(null)
        override suspend fun updateComplaintStatus(id: String, status: ComplaintStatus, resolutionNote: String?) = Result.success(Unit)
        override suspend fun assignStaffToComplaint(complaintId: String, staffId: String) = Result.success(Unit)
        override suspend fun submitFeedback(complaintId: String, rating: Int, note: String?) = Result.success(Unit)
        override fun getAvailableStaff(): Flow<List<Staff>> = flowOf(emptyList())
        override fun getNotificationsForUser(userId: String): Flow<List<Notification>> = flowOf(emptyList())
        override suspend fun markNotificationAsRead(id: String) {}
        override suspend fun analyzeComplaint(title: String, description: String, category: String?) = Result.failure<AiAnalysisResult>(Exception("unused"))
        override suspend fun getWardenDashboard() = Result.failure<WardenDashboardResponse>(Exception("unused"))
        override suspend fun getWardenComplaints(search: String?, status: String?, category: String?, priority: String?) = Result.failure<List<WardenRecentComplaint>>(Exception("unused"))
        override suspend fun getWardenComplaintDetail(id: String) = Result.failure<WardenComplaintDetail>(Exception("unused"))
        override suspend fun updateWardenComplaintStatus(id: String, status: String, note: String?, resolutionNote: String?) = Result.success(Unit)
        override suspend fun assignWardenStaff(id: String, staffId: String, instructions: String?) = Result.success(Unit)
        override suspend fun getWardenStaff(filter: String?, search: String?) = Result.failure<List<WardenStaffItem>>(Exception("unused"))
        override suspend fun createWardenStaff(request: CreateStaffRequest) = Result.success(Unit)
        override suspend fun getWardenStaffDetail(id: String) = Result.failure<WardenStaffDetail>(Exception("unused"))
        override suspend fun updateWardenStaff(id: String, request: UpdateStaffRequest) = Result.success(Unit)
        override suspend fun toggleWardenStaffStatus(id: String, isActive: Boolean) = Result.success(Unit)
        override suspend fun getWardenReports(timeRange: String?) = Result.failure<WardenReportsResponse>(Exception("unused"))
        override suspend fun getWardenProfile() = Result.failure<WardenProfileData>(Exception("unused"))
        override suspend fun updateWardenProfile(name: String?, phone: String?) = Result.success(Unit)
        override suspend fun changePassword(currentPassword: String, newPassword: String) = Result.success(Unit)
        override suspend fun getStaffTasks(status: String?) = Result.failure<com.hostelcare.app.data.remote.StaffTasksResponse>(Exception("unused"))
        override suspend fun getStaffTaskDetail(id: String) = Result.failure<com.hostelcare.app.data.remote.StaffTaskDetail>(Exception("unused"))
        override suspend fun updateStaffTaskStatus(id: String, status: String?, workNotes: String?) = Result.success(Unit)
        override suspend fun completeStaffTask(id: String, completionNotes: String?, completionPhotoUrl: String?) = Result.success(Unit)
        override suspend fun getInAppNotifications() = Result.failure<InAppNotificationsResponse>(Exception("unused"))
        override suspend fun markInAppNotificationRead(id: String) = Result.success(Unit)
        override suspend fun markAllInAppNotificationsRead() = Result.success(Unit)
    }
}
