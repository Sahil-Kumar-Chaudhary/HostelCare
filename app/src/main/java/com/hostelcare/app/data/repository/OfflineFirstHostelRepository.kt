package com.hostelcare.app.data.repository

import android.content.Context
import android.util.Log
import androidx.room.withTransaction
import com.hostelcare.app.data.local.HostelCareDatabase
import com.hostelcare.app.data.local.LocalPhotoStorage
import com.hostelcare.app.data.local.entity.ComplaintEntity
import com.hostelcare.app.data.local.entity.TimelineEntity
import com.hostelcare.app.data.local.mapper.HostelCareMappers
import com.hostelcare.app.data.local.mapper.HostelCareMappers.toDomain
import com.hostelcare.app.data.local.mapper.HostelCareMappers.toEntity
import com.hostelcare.app.data.model.AiAnalysisResult
import com.hostelcare.app.data.model.Complaint
import com.hostelcare.app.data.model.ComplaintStatus
import com.hostelcare.app.data.model.Notification
import com.hostelcare.app.data.model.Role
import com.hostelcare.app.data.model.Staff
import com.hostelcare.app.data.model.SyncStatus
import com.hostelcare.app.data.model.TimelineItem
import com.hostelcare.app.data.model.User
import com.hostelcare.app.data.remote.AiAnalyzeRequest
import com.hostelcare.app.data.remote.ApiService
import com.hostelcare.app.data.remote.AssignStaffRequest
import com.hostelcare.app.data.remote.ChangePasswordRequest
import com.hostelcare.app.data.remote.CompleteStaffTaskRequest
import com.hostelcare.app.data.remote.ComplaintRequest
import com.hostelcare.app.data.remote.CreateStaffRequest
import com.hostelcare.app.data.remote.InAppNotificationItem
import com.hostelcare.app.data.remote.InAppNotificationsResponse
import com.hostelcare.app.data.remote.LoginRequest
import com.hostelcare.app.data.remote.NetworkComplaint
import com.hostelcare.app.data.remote.RegisterRequest
import com.hostelcare.app.data.remote.RetrofitClient
import com.hostelcare.app.data.remote.StaffTaskDetail
import com.hostelcare.app.data.remote.StaffTasksResponse
import com.hostelcare.app.data.remote.ToggleStaffStatusRequest
import com.hostelcare.app.data.remote.TokenManager
import com.hostelcare.app.data.remote.UpdateComplaintStatusRequest
import com.hostelcare.app.data.remote.UpdateProfileRequest
import com.hostelcare.app.data.remote.UpdateStaffRequest
import com.hostelcare.app.data.remote.UpdateStaffTaskStatusRequest
import com.hostelcare.app.data.remote.UpdateWardenProfileRequest
import com.hostelcare.app.data.remote.WardenComplaintDetail
import com.hostelcare.app.data.remote.WardenDashboardResponse
import com.hostelcare.app.data.remote.WardenProfileData
import com.hostelcare.app.data.remote.WardenRecentComplaint
import com.hostelcare.app.data.remote.WardenReportsResponse
import com.hostelcare.app.data.remote.WardenStaffDetail
import com.hostelcare.app.data.remote.WardenStaffItem
import com.hostelcare.app.data.remote.WithdrawComplaintRequest
import com.hostelcare.app.data.sync.ComplaintSyncScheduler
import com.hostelcare.app.data.sync.ComplaintSyncTrigger
import com.hostelcare.app.data.sync.SyncBatchOutcome
import com.hostelcare.app.data.sync.SyncBatchStatus
import com.hostelcare.app.data.sync.SyncExecutor
import com.hostelcare.app.utils.NetworkUtils
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.MultipartBody
import okhttp3.RequestBody
import org.json.JSONObject
import java.io.IOException
import java.util.UUID

/**
 * Room-backed offline-first repository for HostelCare.
 *
 * - Student complaints, timelines, and user profiles use Room as local source of truth.
 * - Complaint submissions save immediately to Room with [SyncStatus.PENDING] and sync via WorkManager.
 * - Warden, Staff, and In-App Notification endpoints retain full Retrofit compatibility.
 */
class OfflineFirstHostelRepository(
    private val context: Context,
    private val apiService: ApiService,
    private val tokenManager: TokenManager,
    private val database: HostelCareDatabase,
    private val photoStorage: LocalPhotoStorage = LocalPhotoStorage(context),
    private val networkChecker: () -> Boolean = { NetworkUtils.isNetworkAvailable(context) },
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val syncTrigger: ComplaintSyncTrigger = ComplaintSyncScheduler.createTrigger(context)
) : HostelRepository, SyncExecutor {

    companion object {
        private const val TAG = "OfflineFirstRepo"
    }

    private sealed interface SingleUploadResult {
        data class Synced(val complaint: Complaint, val remoteId: String) : SingleUploadResult
        data class TransientFailure(val message: String, val exception: Exception? = null) : SingleUploadResult
        data class PermanentFailure(val message: String, val isAuthFailure: Boolean = false) : SingleUploadResult
    }

    private val complaintDao = database.complaintDao()
    private val timelineDao = database.timelineDao()
    private val userProfileDao = database.userProfileDao()
    private val notificationDao = database.notificationDao()

    private val repoScope = CoroutineScope(SupervisorJob() + ioDispatcher)
    private val sessionMutex = Mutex()
    private val syncMutex = Mutex()

    private val _currentUser = MutableStateFlow<User?>(null)
    private val _isOfflineMode = MutableStateFlow(false)

    private val staffList = listOf(
        Staff(id = "staff1", name = "Ramesh Kumar", roleTitle = "Duty Plumber"),
        Staff(id = "staff2", name = "Suresh Patil", roleTitle = "Senior Plumber", isAvailable = false),
        Staff(id = "staff3", name = "Manoj Singh", roleTitle = "General Maintenance Tech"),
        Staff(id = "staff4", name = "Vikramaditya Rao", roleTitle = "Duty Electrician")
    )

    init {
        repoScope.launch {
            hydrateCachedUserIfTokenPresent()
        }
    }

    private suspend fun hydrateCachedUserIfTokenPresent() {
        sessionMutex.withLock {
            if (_currentUser.value != null) return
            val token = runCatching { tokenManager.getToken.firstOrNull() }.getOrNull()
            if (token.isNullOrBlank()) return
            val cached = runCatching { userProfileDao.getActiveProfile() }.getOrNull() ?: return
            _isOfflineMode.value = !networkChecker()
            _currentUser.value = cached.toDomain()
        }
    }

    private suspend fun resolveActiveOwnerId(): String? {
        _currentUser.value?.id?.takeIf { it.isNotBlank() }?.let { return it }
        val token = runCatching { tokenManager.getToken.firstOrNull() }.getOrNull()
        if (token.isNullOrBlank()) return null
        return runCatching { userProfileDao.getActiveProfile()?.userId }
            .getOrNull()
            ?.takeIf { it.isNotBlank() }
    }

    private suspend fun resolveActiveUser(): User? {
        _currentUser.value?.let { return it }
        val token = runCatching { tokenManager.getToken.firstOrNull() }.getOrNull()
        if (token.isNullOrBlank()) return null
        return runCatching { userProfileDao.getActiveProfile()?.toDomain() }.getOrNull()
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    private fun activeOwnerIdFlow(): Flow<String?> {
        return _currentUser
            .flatMapLatest { user ->
                if (user != null && user.id.isNotBlank()) {
                    flowOf<String?>(user.id)
                } else {
                    flow { emit(resolveActiveOwnerId()) }
                }
            }
            .distinctUntilChanged()
    }

    private suspend fun persistAuthenticatedProfile(domainUser: User): User {
        val existing = runCatching { userProfileDao.getProfile(domainUser.id) }.getOrNull()
        val resolvedPhoto = if (domainUser.profilePhotoUri.isNullOrBlank()) {
            photoStorage.deleteProfilePhoto(domainUser.id)
            null
        } else {
            photoStorage.resolveProfilePhotoForStorage(
                userId = domainUser.id,
                photoUrl = domainUser.profilePhotoUri,
                existingProfilePhotoRef = existing?.profilePhotoRef
            )
        }
        val entity = domainUser.toEntity(
            isActiveSession = true,
            resolvedPhotoRef = resolvedPhoto
        )
        runCatching {
            database.withTransaction {
                userProfileDao.deactivateAllSessions()
                userProfileDao.upsertProfile(entity)
            }
        }.onFailure { e ->
            Log.e(TAG, "Failed persisting UserProfileEntity: ${e.message}")
        }
        return entity.toDomain()
    }

    private suspend fun restoreCachedSessionForOffline(): User? {
        val token = runCatching { tokenManager.getToken.firstOrNull() }.getOrNull()
        if (token.isNullOrBlank()) {
            deactivateCachedSessionSafely()
            _currentUser.value = null
            _isOfflineMode.value = false
            return null
        }
        val cached = runCatching { userProfileDao.getActiveProfile() }.getOrNull()
        return if (cached != null) {
            val domain = cached.toDomain()
            _isOfflineMode.value = true
            _currentUser.value = domain
            domain
        } else {
            null
        }
    }

    private suspend fun clearAuthenticatedSession() {
        runCatching { tokenManager.clearToken() }
        deactivateCachedSessionSafely()
        _currentUser.value = null
        _isOfflineMode.value = false
    }

    private suspend fun deactivateCachedSessionSafely() {
        runCatching { userProfileDao.deactivateAllSessions() }
            .onFailure { e -> Log.w(TAG, "Failed deactivating sessions: ${e.message}") }
    }

    private fun mapNetworkException(operation: String, endpoint: String, e: Throwable): Exception {
        val sanitizedBaseUrl = RetrofitClient.baseUrl.trimEnd('/')
        val fullUrl = "$sanitizedBaseUrl/$endpoint"
        return when (e) {
            is java.net.SocketTimeoutException -> {
                Log.e(TAG, "$operation timed out connecting to $fullUrl [SocketTimeoutException]: ${e.message}")
                Exception("Connection timed out. The server may be starting up, please try again in a few moments.")
            }
            is java.net.UnknownHostException -> {
                Log.e(TAG, "$operation failed DNS resolution for $fullUrl [UnknownHostException]: ${e.message}")
                Exception("Unable to reach server. Please check your internet connection and DNS settings.")
            }
            is java.net.ConnectException -> {
                Log.e(TAG, "$operation failed to establish connection to $fullUrl [ConnectException]: ${e.message}")
                Exception("Could not connect to the server at $sanitizedBaseUrl. Please verify your network connection and server status.")
            }
            is javax.net.ssl.SSLException -> {
                Log.e(TAG, "$operation failed TLS/SSL handshake with $fullUrl [SSLException]: ${e.message}")
                Exception("Secure connection error. Please ensure your device clock is accurate and try again.")
            }
            is IOException -> {
                Log.e(TAG, "$operation I/O error contacting $fullUrl [${e.javaClass.simpleName}]: ${e.message}")
                Exception("Network error: ${e.localizedMessage ?: "Unable to connect to the server."}")
            }
            else -> {
                Log.e(TAG, "$operation failed with unexpected error [${e.javaClass.simpleName}]: ${e.message}")
                Exception(e.localizedMessage ?: "Something went wrong. Please try again.")
            }
        }
    }

    // =====================================================
    // AUTH & USER PROFILE CACHE
    // =====================================================

    override suspend fun login(email: String, password: String, portal: String?): Result<User> =
        withContext(ioDispatcher) {
            val trimmed = email.trim()
            val isEmail = trimmed.contains("@")
            val req = LoginRequest(
                email = if (isEmail) trimmed.lowercase() else null,
                studentId = if (!isEmail) trimmed else null,
                password = password,
                portal = portal
            )
            val sanitizedBaseUrl = RetrofitClient.baseUrl.trimEnd('/')
            Log.i(TAG, "Initiating login request to $sanitizedBaseUrl/api/auth/login (idType=${if (isEmail) "email" else "studentId"}, portal=$portal)")
            try {
                val response = apiService.login(req)
                if (response.isSuccessful && response.body() != null) {
                    val body = response.body()!!
                    val resolvedUser = sessionMutex.withLock {
                        body.token?.let { tokenManager.saveToken(it) }
                        val savedUser = persistAuthenticatedProfile(body.user.toLocalUser())
                        _isOfflineMode.value = false
                        _currentUser.value = savedUser
                        savedUser
                    }
                    val hasPending = runCatching {
                        complaintDao.getAutoSyncQueueCount(resolvedUser.id) > 0
                    }.getOrDefault(false)
                    if (hasPending) {
                        syncTrigger.scheduleSyncIfPending(true)
                    }
                    Result.success(resolvedUser)
                } else {
                    val statusCode = response.code()
                    val errBody = runCatching { response.errorBody()?.string() }.getOrNull()
                    val parsedMessage = parseJsonErrorMessage(errBody)
                    val finalErrorMsg = parsedMessage ?: when (statusCode) {
                        401 -> "Invalid credentials"
                        403 -> "Access denied for the selected portal"
                        404 -> "Account not found"
                        500 -> "Server encountered an error. Please try again later."
                        502, 503, 504 -> "Server is temporarily unavailable. Please try again shortly."
                        else -> "Login failed (code $statusCode)"
                    }
                    Result.failure(Exception(finalErrorMsg))
                }
            } catch (e: Throwable) {
                Result.failure(mapNetworkException("Login", "api/auth/login", e))
            }
        }

    override suspend fun registerStudent(
        user: User,
        password: String,
        confirmPassword: String,
        acceptedTerms: Boolean
    ): Result<User> = withContext(ioDispatcher) {
        try {
            val req = RegisterRequest(
                name = user.name,
                studentId = user.studentId,
                gender = user.gender,
                email = user.email,
                phone = user.phone,
                collegeName = user.collegeName,
                course = user.course,
                currentYear = user.currentYear,
                semester = user.semester,
                hostelName = user.hostelName,
                hostelBlock = user.hostelBlock,
                roomNumber = user.roomNumber,
                password = password,
                confirmPassword = confirmPassword,
                acceptedTerms = acceptedTerms
            )
            val response = apiService.register(req)
            if (response.isSuccessful && response.body() != null) {
                val body = response.body()!!
                if (!body.token.isNullOrBlank()) {
                    sessionMutex.withLock {
                        tokenManager.saveToken(body.token)
                        val resolved = persistAuthenticatedProfile(body.user.toLocalUser())
                        _isOfflineMode.value = false
                        _currentUser.value = resolved
                        Result.success(resolved)
                    }
                } else {
                    Result.success(body.user.toLocalUser())
                }
            } else {
                val errBody = runCatching { response.errorBody()?.string() }.getOrNull()
                val errorMsg = parseJsonErrorMessage(errBody)
                    ?: "Registration failed: ${response.message()}"
                Result.failure(Exception(errorMsg))
            }
        } catch (e: Throwable) {
            Result.failure(mapNetworkException("Student registration", "api/auth/register", e))
        }
    }

    override suspend fun getCurrentUser(): User? = withContext(ioDispatcher) {
        sessionMutex.withLock {
            val token = runCatching { tokenManager.getToken.firstOrNull() }.getOrNull()
            if (token.isNullOrBlank()) {
                deactivateCachedSessionSafely()
                _currentUser.value = null
                _isOfflineMode.value = false
                return@withLock null
            }

            if (!networkChecker()) {
                return@withLock restoreCachedSessionForOffline()
            }

            return@withLock try {
                val response = apiService.getProfile()
                when {
                    response.isSuccessful && response.body() != null -> {
                        val domainUser = response.body()!!.user.toLocalUser()
                        val resolved = persistAuthenticatedProfile(domainUser)
                        _isOfflineMode.value = false
                        _currentUser.value = resolved
                        resolved
                    }
                    response.code() == 401 || response.code() == 403 -> {
                        // Do not falsely reuse cached profile when server explicitly rejects JWT.
                        clearAuthenticatedSession()
                        null
                    }
                    else -> {
                        restoreCachedSessionForOffline()
                    }
                }
            } catch (_: IOException) {
                restoreCachedSessionForOffline()
            } catch (e: Exception) {
                Log.w(TAG, "Profile verification failed (${e.javaClass.simpleName}): ${e.message}")
                restoreCachedSessionForOffline()
            }
        }
    }

    override suspend fun logout() = withContext(ioDispatcher) {
        sessionMutex.withLock {
            clearAuthenticatedSession()
        }
    }

    override suspend fun updateProfilePhoto(photoBytes: ByteArray, mimeType: String): Result<String> =
        withContext(ioDispatcher) {
            try {
                val reqFile = RequestBody.create(mimeType.toMediaTypeOrNull(), photoBytes)
                val photoPart = MultipartBody.Part.createFormData("photo", "profile.jpg", reqFile)
                val response = apiService.updateProfilePhoto(photoPart)
                if (response.isSuccessful && response.body() != null) {
                    val url = response.body()!!.photoUrl ?: ""
                    val current = _currentUser.value
                    val localSavedPath = current?.let {
                        photoStorage.saveProfilePhotoBytes(it.id, photoBytes, mimeType)
                    }
                    val displayUri = localSavedPath ?: url
                    if (current != null) {
                        sessionMutex.withLock {
                            val updatedUser = current.copy(profilePhotoUri = displayUri)
                            val entity = updatedUser.toEntity(
                                isActiveSession = true,
                                resolvedPhotoRef = localSavedPath ?: url.takeUnless { LocalPhotoStorage.isDataUri(it) }
                            )
                            runCatching { userProfileDao.upsertProfile(entity) }
                            _currentUser.value = entity.toDomain()
                        }
                    }
                    Result.success(displayUri)
                } else {
                    Result.failure(Exception("Failed to upload photo: ${response.message()}"))
                }
            } catch (e: Exception) {
                Result.failure(mapNetworkException("Update profile photo", "api/profile/photo", e))
            }
        }

    override suspend fun deleteProfilePhoto(): Result<Unit> = withContext(ioDispatcher) {
        try {
            val response = apiService.deleteProfilePhoto()
            if (response.isSuccessful) {
                sessionMutex.withLock {
                    val current = _currentUser.value
                    if (current != null) {
                        photoStorage.deleteProfilePhoto(current.id)
                        val updatedUser = current.copy(profilePhotoUri = null)
                        val entity = updatedUser.toEntity(
                            isActiveSession = true,
                            resolvedPhotoRef = null
                        )
                        runCatching { userProfileDao.upsertProfile(entity) }
                        _currentUser.value = updatedUser
                    }
                }
                Result.success(Unit)
            } else {
                Result.failure(Exception("Failed to delete photo: ${response.message()}"))
            }
        } catch (e: Exception) {
            Result.failure(mapNetworkException("Delete profile photo", "api/profile/photo", e))
        }
    }

    override suspend fun updateUser(user: User): Result<User> = withContext(ioDispatcher) {
        try {
            val req = UpdateProfileRequest(
                name = user.name,
                email = user.email,
                hostelBlock = user.hostelBlock,
                roomNumber = user.roomNumber,
                phone = user.phone,
                collegeName = user.collegeName,
                course = user.course,
                currentYear = user.currentYear,
                semester = user.semester,
                hostelName = user.hostelName
            )
            val response = apiService.updateProfile(req)
            if (response.isSuccessful && response.body() != null) {
                sessionMutex.withLock {
                    val updated = persistAuthenticatedProfile(response.body()!!.user.toLocalUser())
                    _isOfflineMode.value = false
                    _currentUser.value = updated
                    Result.success(updated)
                }
            } else {
                val errBody = runCatching { response.errorBody()?.string() }.getOrNull()
                val msg = parseJsonErrorMessage(errBody) ?: "Update failed: ${response.message()}"
                Result.failure(Exception(msg))
            }
        } catch (e: Exception) {
            Result.failure(mapNetworkException("Update profile", "api/profile", e))
        }
    }

    override fun currentUserFlow(): Flow<User?> = _currentUser.asStateFlow()

    override fun getCachedUser(): User? = _currentUser.value

    override fun isOfflineModeFlow(): Flow<Boolean> = _isOfflineMode.asStateFlow()

    // =====================================================
    // STUDENT COMPLAINTS & TIMELINES (ROOM SOURCE OF TRUTH)
    // =====================================================

    override fun getComplaintsForStudent(studentId: String): Flow<List<Complaint>> {
        if (studentId.isBlank()) return flowOf(emptyList())
        return complaintDao.observeWithTimelineByOwner(studentId)
            .map { rows -> rows.map { it.toDomain() } }
            .catch { e ->
                Log.e(TAG, "Error observing student complaints from Room: ${e.message}")
                emit(emptyList())
            }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    override fun getAllComplaints(): Flow<List<Complaint>> {
        return activeOwnerIdFlow().flatMapLatest { ownerId ->
            if (ownerId.isNullOrBlank()) flowOf(emptyList()) else getComplaintsForStudent(ownerId)
        }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    override fun getComplaint(id: String): Flow<Complaint?> {
        if (id.isBlank()) return flowOf(null)
        return activeOwnerIdFlow()
            .flatMapLatest { ownerId ->
                if (ownerId.isNullOrBlank()) {
                    flowOf(null)
                } else {
                    complaintDao.observeWithTimelineById(id, ownerId)
                        .map { it?.toDomain() }
                }
            }
            .catch { e ->
                Log.e(TAG, "Error observing complaint $id from Room: ${e.message}")
                emit(null)
            }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    override fun getComplaintTimeline(id: String): Flow<List<TimelineItem>> {
        if (id.isBlank()) return flowOf(emptyList())
        return activeOwnerIdFlow()
            .flatMapLatest { ownerId ->
                if (ownerId.isNullOrBlank()) {
                    flowOf(emptyList())
                } else {
                    timelineDao.observeTimelineForComplaint(id, ownerId)
                        .map { rows -> rows.sortedBy { it.createdAt }.map { it.toDomain() } }
                }
            }
            .catch { e ->
                Log.e(TAG, "Error observing timeline for $id: ${e.message}")
                emit(emptyList())
            }
    }

    override fun observePendingSyncCount(studentId: String): Flow<Int> {
        if (studentId.isBlank()) return flowOf(0)
        return complaintDao.observePendingSyncCount(studentId)
            .catch { e ->
                Log.e(TAG, "Error observing pending sync count: ${e.message}")
                emit(0)
            }
    }

    override suspend fun refreshComplaints(): Unit = withContext(ioDispatcher) {
        val ownerId = resolveActiveOwnerId() ?: return@withContext
        if (!networkChecker()) {
            _isOfflineMode.value = true
            return@withContext
        }
        try {
            val response = apiService.getComplaints()
            if (response.isSuccessful && response.body() != null) {
                _isOfflineMode.value = false
                reconcileRemoteComplaintList(ownerId, response.body()!!.complaints)
            } else if (response.code() == 401 || response.code() == 403) {
                sessionMutex.withLock { clearAuthenticatedSession() }
            } else {
                Log.w(TAG, "refreshComplaints HTTP ${response.code()}: keeping cached Room data")
            }
        } catch (_: IOException) {
            _isOfflineMode.value = true
            Log.w(TAG, "refreshComplaints offline/network error: continuing with cached Room data")
        } catch (e: Exception) {
            Log.e(TAG, "refreshComplaints failed cleanly (${e.javaClass.simpleName}): ${e.message}")
        }
    }

    private suspend fun reconcileRemoteComplaintList(
        ownerId: String,
        remoteList: List<NetworkComplaint>
    ) {
        val now = System.currentTimeMillis()
        val existingByOwner = runCatching { complaintDao.getAllByOwner(ownerId) }.getOrDefault(emptyList())
        val existingByRemoteId = existingByOwner
            .mapNotNull { entity -> entity.remoteId?.let { it to entity } }
            .toMap()
        val existingByClientReqId = existingByOwner
            .mapNotNull { entity -> entity.clientRequestId?.takeIf { it.isNotBlank() }?.let { it to entity } }
            .toMap()

        data class PreparedRecord(
            val entity: ComplaintEntity,
            val timeline: List<TimelineEntity>?
        )

        val prepared = mutableListOf<PreparedRecord>()
        val syncedRemoteIds = mutableListOf<String>()

        for (remote in remoteList) {
            if (remote.id.isBlank()) continue
            if (remote.student.isNotBlank() && remote.student != ownerId) continue
            val cleanClientRequestId = remote.clientRequestId?.takeIf { it.isNotBlank() }
            val existing = existingByRemoteId[remote.id]
                ?: cleanClientRequestId?.let { existingByClientReqId[it] }
                ?: runCatching { complaintDao.getByRemoteId(remote.id, ownerId) }.getOrNull()
                ?: cleanClientRequestId?.let { runCatching { complaintDao.getByClientRequestId(ownerId, it) }.getOrNull() }

            // Preserve unsynced local PENDING/SYNCING/FAILED edits.
            if (existing != null && existing.syncStatus != SyncStatus.SYNCED) {
                continue
            }

            syncedRemoteIds.add(remote.id)
            val targetLocalId = existing?.localId ?: remote.id
            val (localPhotoPath, remotePhotoRef) = photoStorage.resolveComplaintPhotoForStorage(
                localId = targetLocalId,
                photoUrl = remote.photoUrl,
                existingLocalPhotoPath = existing?.localPhotoPath
            )

            val mappedEntity = with(HostelCareMappers) {
                remote.toEntity(
                    ownerUserId = ownerId,
                    existingEntity = existing,
                    resolvedLocalPhotoPath = localPhotoPath,
                    resolvedRemotePhotoRef = remotePhotoRef,
                    syncedAt = now
                )
            }
            val mappedTimeline = remote.timeline?.mapIndexed { idx, item ->
                with(HostelCareMappers) {
                    item.toEntity(
                        complaintLocalId = mappedEntity.localId,
                        fallbackStatus = mappedEntity.status,
                        fallbackCreatedAt = mappedEntity.createdAt,
                        index = idx
                    )
                }
            }
            prepared.add(PreparedRecord(mappedEntity, mappedTimeline))
        }

        val prunedLocalPhotos = mutableListOf<Pair<String, String?>>()
        database.withTransaction {
            if (prepared.isNotEmpty()) {
                complaintDao.upsertAll(prepared.map { it.entity })
                for (record in prepared) {
                    if (record.timeline != null) {
                        timelineDao.replaceTimelineSafely(record.entity.localId, record.timeline)
                    }
                }
            }

            // Identify previously SYNCED complaints no longer returned by the server.
            val activeSet = syncedRemoteIds.toHashSet()
            val unsyncedSet = existingByOwner
                .filter { it.syncStatus != SyncStatus.SYNCED }
                .mapNotNull { it.remoteId }
                .toHashSet()
            val stale = existingByOwner.filter { entity ->
                entity.syncStatus == SyncStatus.SYNCED &&
                    (entity.remoteId == null || (!activeSet.contains(entity.remoteId) && !unsyncedSet.contains(entity.remoteId)))
            }
            stale.forEach { prunedLocalPhotos.add(it.localId to it.localPhotoPath) }

            val protectedOrActiveRemoteIds = (syncedRemoteIds + unsyncedSet).distinct()
            if (protectedOrActiveRemoteIds.isEmpty()) {
                complaintDao.deleteSyncedByOwner(ownerId)
            } else {
                complaintDao.deleteSyncedNotInRemoteIds(ownerId, protectedOrActiveRemoteIds)
            }
        }

        // Remove cached files only for pruned SYNCED records outside the SQLite transaction.
        prunedLocalPhotos.forEach { (localId, path) ->
            photoStorage.deleteComplaintPhoto(localId, path)
        }
    }

    private suspend fun upsertSingleRemoteComplaint(
        remote: NetworkComplaint,
        overrideLocalId: String? = null,
        overrideOwnerId: String? = null,
        overrideClientRequestId: String? = null,
        overrideLocalPhotoBytes: ByteArray? = null,
        overridePhotoMimeType: String? = null,
        seedTimelineIfMissing: Boolean = false
    ): Complaint {
        val ownerId = overrideOwnerId?.takeIf { it.isNotBlank() }
            ?: resolveActiveOwnerId()
            ?: throw IllegalStateException("Cannot resolve authenticated complaint owner")
        val lookupClientReqId = overrideClientRequestId?.takeIf { it.isNotBlank() }
            ?: remote.clientRequestId?.takeIf { it.isNotBlank() }
        val existing = (overrideLocalId?.let { runCatching { complaintDao.getByLocalId(it, ownerId) }.getOrNull() })
            ?: runCatching { complaintDao.getByRemoteId(remote.id, ownerId) }.getOrNull()
            ?: lookupClientReqId?.let { runCatching { complaintDao.getByClientRequestId(ownerId, it) }.getOrNull() }

        val targetLocalId = existing?.localId ?: overrideLocalId ?: remote.id
        val directLocalPath = if (overrideLocalPhotoBytes != null && overrideLocalPhotoBytes.isNotEmpty()) {
            photoStorage.saveComplaintPhotoBytes(targetLocalId, overrideLocalPhotoBytes, overridePhotoMimeType)
        } else {
            null
        }
        val (resolvedLocalPhotoPath, remotePhotoRef) = photoStorage.resolveComplaintPhotoForStorage(
            localId = targetLocalId,
            photoUrl = remote.photoUrl,
            existingLocalPhotoPath = directLocalPath ?: existing?.localPhotoPath
        )

        val now = System.currentTimeMillis()
        val mappedEntity = with(HostelCareMappers) {
            remote.toEntity(
                ownerUserId = ownerId,
                existingEntity = existing ?: overrideLocalId?.let {
                    ComplaintEntity(
                        localId = it,
                        ownerUserId = ownerId,
                        clientRequestId = lookupClientReqId.orEmpty(),
                        title = remote.title,
                        description = remote.description,
                        hostelBlock = remote.hostelBlock,
                        roomNumber = remote.roomNumber
                    )
                },
                resolvedLocalPhotoPath = resolvedLocalPhotoPath,
                resolvedRemotePhotoRef = remotePhotoRef,
                syncedAt = now
            ).let { entity ->
                if (!lookupClientReqId.isNullOrBlank() && entity.clientRequestId.isNullOrBlank()) {
                    entity.copy(clientRequestId = lookupClientReqId)
                } else {
                    entity
                }
            }
        }

        val mappedTimeline = remote.timeline?.mapIndexed { idx, item ->
            with(HostelCareMappers) {
                item.toEntity(
                    complaintLocalId = mappedEntity.localId,
                    fallbackStatus = mappedEntity.status,
                    fallbackCreatedAt = mappedEntity.createdAt,
                    index = idx
                )
            }
        } ?: if (seedTimelineIfMissing) {
            listOf(
                TimelineEntity(
                    localId = "tl_${mappedEntity.localId}_submitted",
                    remoteId = null,
                    complaintLocalId = mappedEntity.localId,
                    status = mappedEntity.status,
                    note = "Complaint submitted",
                    createdAt = mappedEntity.createdAt
                )
            )
        } else {
            null
        }

        return database.withTransaction {
            complaintDao.upsert(mappedEntity)
            if (mappedTimeline != null) {
                timelineDao.replaceTimelineSafely(mappedEntity.localId, mappedTimeline)
            }
            complaintDao.getWithTimelineById(mappedEntity.localId, ownerId)?.toDomain()
                ?: mappedEntity.toDomain(mappedTimeline.orEmpty())
        }
    }

    override suspend fun fetchComplaint(id: String): Result<Complaint> = withContext(ioDispatcher) {
        if (id.isBlank()) {
            return@withContext Result.failure(Exception("Invalid complaint ID."))
        }
        val activeUser = resolveActiveUser()
        val ownerId = activeUser?.id?.takeIf { it.isNotBlank() }
            ?: return@withContext Result.failure(
                Exception("Your session has expired. Please log in again.")
            )

        val cachedLocal = runCatching { complaintDao.getWithTimelineById(id, ownerId) }.getOrNull()
        if (cachedLocal != null &&
            cachedLocal.complaint.remoteId.isNullOrBlank() &&
            cachedLocal.complaint.syncStatus != SyncStatus.SYNCED
        ) {
            return@withContext Result.success(cachedLocal.toDomain())
        }

        if (!networkChecker()) {
            _isOfflineMode.value = true
            val cached = cachedLocal?.toDomain()
            return@withContext if (cached != null) {
                Result.success(cached)
            } else {
                Result.failure(Exception("Unable to load complaint while offline."))
            }
        }

        try {
            val response = apiService.getComplaint(id)
            when {
                response.isSuccessful && response.body() != null -> {
                    val remoteComplaint = response.body()!!.complaint
                    if (activeUser.role == Role.STUDENT &&
                        remoteComplaint.student.isNotBlank() &&
                        remoteComplaint.student != ownerId
                    ) {
                        return@withContext Result.failure(
                            Exception("You are not authorized to view this complaint.")
                        )
                    }
                    _isOfflineMode.value = false
                    val saved = upsertSingleRemoteComplaint(
                        remote = remoteComplaint,
                        overrideOwnerId = ownerId
                    )
                    Result.success(saved)
                }
                response.code() == 401 -> {
                    sessionMutex.withLock { clearAuthenticatedSession() }
                    Result.failure(Exception("Your session has expired. Please log in again."))
                }
                response.code() == 403 -> {
                    val parsedMsg = parseJsonErrorMessage(runCatching { response.errorBody()?.string() }.getOrNull())
                    Result.failure(Exception(parsedMsg ?: "You are not authorized to view this complaint."))
                }
                else -> {
                    val cached = runCatching { complaintDao.getWithTimelineById(id, ownerId)?.toDomain() }.getOrNull()
                    if (cached != null) {
                        Result.success(cached)
                    } else {
                        Result.failure(Exception("Failed to load complaint (${response.code()})"))
                    }
                }
            }
        } catch (e: IOException) {
            _isOfflineMode.value = true
            val cached = runCatching { complaintDao.getWithTimelineById(id, ownerId)?.toDomain() }.getOrNull()
            if (cached != null) {
                Result.success(cached)
            } else {
                Result.failure(mapNetworkException("Fetch complaint", "api/complaints/$id", e))
            }
        } catch (e: Exception) {
            val cached = runCatching { complaintDao.getWithTimelineById(id, ownerId)?.toDomain() }.getOrNull()
            if (cached != null) {
                Result.success(cached)
            } else {
                Result.failure(e)
            }
        }
    }

    override suspend fun triggerAiAnalysis(complaintId: String, forceRetry: Boolean): Result<Unit> =
        withContext(ioDispatcher) {
            val ownerId = resolveActiveOwnerId()
                ?: return@withContext Result.failure(Exception("Your session has expired. Please log in again."))
            try {
                val req = AiAnalyzeRequest(
                    complaintId = complaintId,
                    title = "",
                    description = "",
                    category = null,
                    forceRetry = forceRetry
                )
                val response = apiService.analyzeComplaint(req)
                if (response.isSuccessful) {
                    val body = response.body()
                    val analysis = body?.analysis
                    if (analysis != null) {
                        val now = System.currentTimeMillis()
                        runCatching {
                            database.withTransaction {
                                val existing = complaintDao.getById(complaintId, ownerId)
                                if (existing != null) {
                                    complaintDao.upsert(
                                        existing.copy(
                                            category = HostelCareMappers.parseCategory(analysis.category),
                                            priority = HostelCareMappers.parsePriority(analysis.priority),
                                            aiSummary = analysis.summary,
                                            aiStatus = if (body.inProgress == true) "processing" else "completed",
                                            aiProvider = body.provider ?: existing.aiProvider,
                                            updatedAt = now,
                                            lastSyncedAt = now
                                        )
                                    )
                                }
                            }
                        }
                    }
                    // Sync full authoritative server record into Room as well.
                    fetchComplaint(complaintId)
                    Result.success(Unit)
                } else {
                    val err = parseJsonErrorMessage(runCatching { response.errorBody()?.string() }.getOrNull())
                    Result.failure(Exception(err ?: "AI analysis failed"))
                }
            } catch (e: Exception) {
                Result.failure(mapNetworkException("AI analysis", "api/ai/analyze-complaint", e))
            }
        }

    override suspend fun withdrawComplaint(complaintId: String, reason: String?): Result<Complaint> =
        withContext(ioDispatcher) {
            val activeUser = resolveActiveUser()
            val ownerId = activeUser?.id?.takeIf { it.isNotBlank() }
                ?: return@withContext Result.failure(Exception("Your session has expired. Please log in again."))
            try {
                val response = apiService.withdrawComplaint(
                    complaintId,
                    WithdrawComplaintRequest(reason)
                )
                if (response.isSuccessful && response.body() != null) {
                    val remoteComplaint = response.body()!!.complaint
                    if (activeUser.role == Role.STUDENT &&
                        remoteComplaint.student.isNotBlank() &&
                        remoteComplaint.student != ownerId
                    ) {
                        return@withContext Result.failure(
                            Exception("You are not authorized to withdraw this complaint.")
                        )
                    }
                    _isOfflineMode.value = false
                    val saved = upsertSingleRemoteComplaint(
                        remote = remoteComplaint,
                        overrideOwnerId = ownerId
                    )
                    Result.success(saved)
                } else {
                    val errBody = runCatching { response.errorBody()?.string() }.getOrNull()
                    val parsedMsg = parseJsonErrorMessage(errBody)
                    val code = response.code()
                    if (code == 401) {
                        sessionMutex.withLock { clearAuthenticatedSession() }
                    }
                    val msg = parsedMsg ?: when (code) {
                        400 -> "Complaint cannot be withdrawn in its current state."
                        401 -> "Your session has expired. Please log in again."
                        403 -> "You are not authorized to withdraw this complaint."
                        404 -> "Complaint not found."
                        else -> "Failed to withdraw complaint ($code)"
                    }
                    Result.failure(Exception(msg))
                }
            } catch (e: Exception) {
                Result.failure(mapNetworkException("Withdraw complaint", "api/complaints/$complaintId/withdraw", e))
            }
        }

    override suspend fun submitComplaint(
        complaint: Complaint,
        photoBytes: ByteArray?,
        mimeType: String?
    ): Result<Complaint> = withContext(ioDispatcher) {
        val activeUser = resolveActiveUser()
        val ownerId = activeUser?.id?.takeIf { it.isNotBlank() }
            ?: return@withContext Result.failure(
                Exception("Your session has expired. Please log in again.")
            )

        val now = System.currentTimeMillis()
        val localId = complaint.localId.ifBlank { UUID.randomUUID().toString() }
        val clientRequestId = complaint.clientRequestId?.takeIf { it.isNotBlank() } ?: UUID.randomUUID().toString()
        val existingDraft = runCatching { complaintDao.getByLocalId(localId, ownerId) }.getOrNull()

        val savedLocalPhotoPath: String? = if (photoBytes != null && photoBytes.isNotEmpty()) {
            photoStorage.saveComplaintPhotoBytes(localId, photoBytes, mimeType)
                ?: return@withContext Result.failure(
                    Exception("Unable to save complaint photo locally. Please choose another image.")
                )
        } else {
            complaint.photoUri
                ?.trim()
                ?.removePrefix("file://")
                ?.takeIf { it.isNotBlank() && !LocalPhotoStorage.isDataUri(it) && java.io.File(it).isFile }
                ?: existingDraft?.localPhotoPath
        }

        val createdAt = when {
            existingDraft != null -> existingDraft.createdAt
            complaint.createdAt > 0L -> complaint.createdAt
            else -> now
        }
        val resolvedTitle = complaint.title.trim()
        val resolvedDescription = complaint.description.trim()
        val resolvedBlock = complaint.hostelBlock.trim()
        val resolvedRoom = complaint.roomNumber.trim()
        val resolvedHostelName = complaint.hostelName.ifBlank { activeUser.hostelName }

        val pendingEntity = ComplaintEntity(
            localId = localId,
            remoteId = existingDraft?.remoteId,
            clientRequestId = existingDraft?.clientRequestId?.takeIf { it.isNotBlank() } ?: clientRequestId,
            ownerUserId = ownerId,
            studentId = ownerId,
            ticketId = existingDraft?.ticketId ?: complaint.ticketId,
            title = resolvedTitle,
            description = resolvedDescription,
            category = complaint.category,
            priority = complaint.priority,
            hostelName = resolvedHostelName,
            hostelBlock = resolvedBlock,
            roomNumber = resolvedRoom,
            localPhotoPath = savedLocalPhotoPath,
            remotePhotoRef = existingDraft?.remotePhotoRef ?: complaint.photoUri?.takeIf {
                it.startsWith("http", ignoreCase = true) || it.startsWith("/") && !java.io.File(it).isFile
            },
            hasRemotePhoto = savedLocalPhotoPath != null,
            completionPhotoRef = existingDraft?.completionPhotoRef,
            aiSummary = complaint.aiSummary,
            aiStatus = complaint.aiStatus,
            aiProvider = complaint.aiProvider,
            status = ComplaintStatus.SUBMITTED,
            assignedStaffId = null,
            assignmentInstructions = null,
            workNotes = null,
            resolutionNote = null,
            feedbackRating = null,
            feedbackNote = null,
            syncStatus = SyncStatus.PENDING,
            syncError = null,
            syncAttempts = existingDraft?.syncAttempts ?: 0,
            createdAt = createdAt,
            updatedAt = now,
            lastSyncedAt = null
        )

        val initialTimeline = TimelineEntity(
            localId = "tl_${localId}_submitted",
            remoteId = null,
            complaintLocalId = localId,
            status = ComplaintStatus.SUBMITTED,
            note = if (networkChecker()) "Complaint saved — submitting..." else "Complaint saved offline — pending sync",
            updatedByName = activeUser.name,
            updatedByRole = activeUser.role.name.lowercase(),
            createdAt = createdAt
        )

        database.withTransaction {
            complaintDao.upsert(pendingEntity)
            timelineDao.replaceTimelineSafely(localId, listOf(initialTimeline))
        }

        val pendingDomain = complaintDao.getWithTimelineById(localId, ownerId)?.toDomain()
            ?: pendingEntity.toDomain(listOf(initialTimeline))

        if (!networkChecker()) {
            _isOfflineMode.value = true
            syncTrigger.scheduleSync()
            return@withContext Result.success(pendingDomain)
        }

        val token = runCatching { tokenManager.getToken.firstOrNull() }.getOrNull()
        if (token.isNullOrBlank()) {
            syncTrigger.scheduleSync()
            return@withContext Result.success(pendingDomain)
        }

        val uploadResult = syncMutex.withLock {
            uploadPendingEntity(
                draft = pendingEntity,
                overridePhotoBytes = photoBytes,
                overrideMimeType = mimeType
            )
        }

        when (uploadResult) {
            is SingleUploadResult.Synced -> {
                Result.success(uploadResult.complaint)
            }
            is SingleUploadResult.TransientFailure -> {
                syncTrigger.scheduleSync()
                val latestPending = runCatching { complaintDao.getWithTimelineById(localId, ownerId)?.toDomain() }
                    .getOrNull() ?: pendingDomain
                Result.success(latestPending)
            }
            is SingleUploadResult.PermanentFailure -> {
                // Online validation/auth rejection before accepting an offline draft: remove clean draft so user can fix input or re-login.
                if (existingDraft == null) {
                    runCatching {
                        database.withTransaction {
                            complaintDao.deleteByLocalId(localId, ownerId)
                        }
                    }
                    photoStorage.deleteComplaintPhoto(localId, savedLocalPhotoPath)
                }
                Result.failure(Exception(uploadResult.message))
            }
        }
    }

    override suspend fun synchronizePendingComplaints(): SyncBatchOutcome = withContext(ioDispatcher) {
        val token = runCatching { tokenManager.getToken.firstOrNull() }.getOrNull()
        if (token.isNullOrBlank()) {
            return@withContext SyncBatchOutcome(
                status = SyncBatchStatus.PERMANENT_OR_AUTH_FAILURE,
                authFailed = true
            )
        }
        val ownerId = resolveActiveOwnerId()
            ?: return@withContext SyncBatchOutcome(
                status = SyncBatchStatus.PERMANENT_OR_AUTH_FAILURE,
                authFailed = true
            )

        if (!networkChecker()) {
            _isOfflineMode.value = true
            return@withContext SyncBatchOutcome(
                status = SyncBatchStatus.RETRY_TRANSIENT,
                transientFailureCount = 1
            )
        }

        var isQueueEmpty = false
        var uploadedCount = 0
        var transientFailureCount = 0
        var permanentFailureCount = 0
        var authFailed = false
        val syncedRemoteIds = mutableListOf<String>()

        syncMutex.withLock {
            val queue = runCatching { complaintDao.getAutoSyncQueue(ownerId) }.getOrDefault(emptyList())
            if (queue.isEmpty()) {
                isQueueEmpty = true
            } else {
                for (draft in queue) {
                    if (!networkChecker()) {
                        _isOfflineMode.value = true
                        transientFailureCount++
                        break
                    }
                    when (val res = uploadPendingEntity(draft)) {
                        is SingleUploadResult.Synced -> {
                            uploadedCount++
                            syncedRemoteIds.add(res.remoteId)
                        }
                        is SingleUploadResult.TransientFailure -> {
                            transientFailureCount++
                        }
                        is SingleUploadResult.PermanentFailure -> {
                            permanentFailureCount++
                            if (res.isAuthFailure) {
                                authFailed = true
                                break
                            }
                        }
                    }
                }
            }
        }

        if (isQueueEmpty) {
            return@withContext SyncBatchOutcome(SyncBatchStatus.NO_PENDING_WORK)
        }

        // Non-fatal post-sync enrichment & refresh; AI unavailability never fails complaint sync.
        for (remoteId in syncedRemoteIds) {
            tryTriggerAiAnalysisBestEffort(remoteId)
        }
        if (uploadedCount > 0 && networkChecker() && !authFailed) {
            runCatching { refreshComplaints() }
        }

        val batchStatus = when {
            authFailed -> SyncBatchStatus.PERMANENT_OR_AUTH_FAILURE
            transientFailureCount > 0 -> SyncBatchStatus.RETRY_TRANSIENT
            permanentFailureCount > 0 -> SyncBatchStatus.PERMANENT_OR_AUTH_FAILURE
            else -> SyncBatchStatus.SUCCESS
        }

        SyncBatchOutcome(
            status = batchStatus,
            uploadedCount = uploadedCount,
            transientFailureCount = transientFailureCount,
            permanentFailureCount = permanentFailureCount,
            authFailed = authFailed
        )
    }

    override suspend fun synchronizePendingComplaintsNow(): SyncBatchOutcome {
        return synchronizePendingComplaints()
    }

    override suspend fun retrySyncComplaint(localId: String): Result<Unit> = withContext(ioDispatcher) {
        val token = runCatching { tokenManager.getToken.firstOrNull() }.getOrNull()
        val ownerId = resolveActiveOwnerId()
        if (token.isNullOrBlank() || ownerId.isNullOrBlank()) {
            return@withContext Result.failure(Exception("Your session has expired. Please log in again."))
        }

        val existing = runCatching { complaintDao.getById(localId, ownerId) }.getOrNull()
            ?: return@withContext Result.failure(Exception("Complaint record not found locally."))

        if (existing.syncStatus == SyncStatus.SYNCED) {
            return@withContext Result.success(Unit)
        }

        val ensureClientId = existing.clientRequestId?.takeIf { it.isNotBlank() } ?: UUID.randomUUID().toString()
        complaintDao.upsert(
            existing.copy(
                clientRequestId = ensureClientId,
                syncStatus = SyncStatus.PENDING,
                syncError = null,
                updatedAt = System.currentTimeMillis()
            )
        )

        if (!networkChecker()) {
            _isOfflineMode.value = true
            syncTrigger.scheduleSync()
            return@withContext Result.success(Unit)
        }

        val outcome = synchronizePendingComplaints()
        val after = runCatching { complaintDao.getByLocalId(existing.localId, ownerId) }.getOrNull()
        return@withContext when {
            after?.syncStatus == SyncStatus.SYNCED -> Result.success(Unit)
            outcome.authFailed -> Result.failure(Exception("Your session has expired. Please log in again."))
            after?.syncStatus == SyncStatus.FAILED -> Result.failure(
                Exception(after.syncError ?: "Sync failed. Please check the complaint details and try again.")
            )
            else -> {
                syncTrigger.scheduleSync()
                Result.failure(Exception(after?.syncError ?: "Still offline. Sync will retry automatically."))
            }
        }
    }

    private suspend fun uploadPendingEntity(
        draft: ComplaintEntity,
        overridePhotoBytes: ByteArray? = null,
        overrideMimeType: String? = null
    ): SingleUploadResult {
        val now = System.currentTimeMillis()
        val ensuredClientRequestId = draft.clientRequestId?.takeIf { it.isNotBlank() }
            ?: UUID.randomUUID().toString()

        val photoPayload: Pair<ByteArray, String>? = when {
            overridePhotoBytes != null && overridePhotoBytes.isNotEmpty() && !overrideMimeType.isNullOrBlank() ->
                overridePhotoBytes to overrideMimeType
            !draft.localPhotoPath.isNullOrBlank() -> {
                val read = photoStorage.readComplaintPhotoBytes(draft.localPhotoPath)
                if (read == null) {
                    val missingMsg = "Attached photo file is missing from device storage. Please reattach or retry."
                    complaintDao.upsert(
                        draft.copy(
                            clientRequestId = ensuredClientRequestId,
                            syncStatus = SyncStatus.FAILED,
                            syncError = missingMsg,
                            syncAttempts = draft.syncAttempts + 1,
                            updatedAt = now
                        )
                    )
                    return SingleUploadResult.PermanentFailure(missingMsg, isAuthFailure = false)
                }
                read
            }
            else -> null
        }

        val syncingDraft = draft.copy(
            clientRequestId = ensuredClientRequestId,
            syncStatus = SyncStatus.SYNCING,
            syncError = null,
            syncAttempts = draft.syncAttempts + 1,
            updatedAt = now
        )
        complaintDao.upsert(syncingDraft)

        return try {
            val response = if (photoPayload != null) {
                val (bytes, mime) = photoPayload
                val textType = "text/plain".toMediaTypeOrNull()
                val titleBody = RequestBody.create(textType, syncingDraft.title)
                val descBody = RequestBody.create(textType, syncingDraft.description)
                val catBody = RequestBody.create(textType, syncingDraft.category.name)
                val prioBody = RequestBody.create(textType, syncingDraft.priority.name)
                val blockBody = RequestBody.create(textType, syncingDraft.hostelBlock)
                val roomBody = RequestBody.create(textType, syncingDraft.roomNumber)
                val aiBody = syncingDraft.aiSummary?.let { RequestBody.create(textType, it) }
                val clientReqBody = RequestBody.create(textType, ensuredClientRequestId)

                val requestFile = RequestBody.create(
                    mime.toMediaTypeOrNull() ?: "image/jpeg".toMediaTypeOrNull(),
                    bytes
                )
                val ext = LocalPhotoStorage.extensionForMimeType(mime)
                val photoPart = MultipartBody.Part.createFormData("photo", "upload.$ext", requestFile)

                apiService.createComplaintWithPhoto(
                    idempotencyKey = ensuredClientRequestId,
                    title = titleBody,
                    description = descBody,
                    category = catBody,
                    priority = prioBody,
                    hostelBlock = blockBody,
                    roomNumber = roomBody,
                    aiSummary = aiBody,
                    clientRequestId = clientReqBody,
                    photo = photoPart
                )
            } else {
                val request = ComplaintRequest(
                    title = syncingDraft.title,
                    description = syncingDraft.description,
                    category = syncingDraft.category.name,
                    priority = syncingDraft.priority.name,
                    hostelBlock = syncingDraft.hostelBlock,
                    roomNumber = syncingDraft.roomNumber,
                    photoUrl = syncingDraft.remotePhotoRef?.takeUnless { LocalPhotoStorage.isDataUri(it) },
                    aiSummary = syncingDraft.aiSummary,
                    clientRequestId = ensuredClientRequestId
                )
                apiService.createComplaint(
                    idempotencyKey = ensuredClientRequestId,
                    request = request
                )
            }

            if (response.isSuccessful && response.body() != null) {
                _isOfflineMode.value = false
                val remote = response.body()!!.complaint
                val saved = upsertSingleRemoteComplaint(
                    remote = remote,
                    overrideLocalId = syncingDraft.localId,
                    overrideOwnerId = syncingDraft.ownerUserId,
                    overrideClientRequestId = ensuredClientRequestId,
                    overrideLocalPhotoBytes = overridePhotoBytes,
                    overridePhotoMimeType = overrideMimeType,
                    seedTimelineIfMissing = true
                )
                SingleUploadResult.Synced(saved, remote.id)
            } else {
                val errBody = runCatching { response.errorBody()?.string() }.getOrNull()
                val parsed = parseJsonErrorMessage(errBody)
                val code = response.code()
                when (code) {
                    401, 403 -> {
                        val msg = parsed ?: if (code == 401) {
                            "Your session has expired. Please log in again."
                        } else {
                            "You are not authorized to submit this complaint."
                        }
                        complaintDao.upsert(
                            syncingDraft.copy(
                                syncStatus = SyncStatus.FAILED,
                                syncError = msg,
                                updatedAt = System.currentTimeMillis()
                            )
                        )
                        if (code == 401) {
                            sessionMutex.withLock { clearAuthenticatedSession() }
                        }
                        SingleUploadResult.PermanentFailure(msg, isAuthFailure = true)
                    }
                    400, 404, 409, 422 -> {
                        val msg = parsed ?: when (code) {
                            400, 422 -> "Please check the complaint details."
                            409 -> "This complaint conflicts with an existing submission."
                            else -> "Failed to submit complaint ($code)."
                        }
                        complaintDao.upsert(
                            syncingDraft.copy(
                                syncStatus = SyncStatus.FAILED,
                                syncError = msg,
                                updatedAt = System.currentTimeMillis()
                            )
                        )
                        SingleUploadResult.PermanentFailure(msg, isAuthFailure = false)
                    }
                    else -> {
                        val msg = parsed ?: "Server error ($code). Will retry automatically."
                        complaintDao.upsert(
                            syncingDraft.copy(
                                syncStatus = SyncStatus.PENDING,
                                syncError = msg,
                                updatedAt = System.currentTimeMillis()
                            )
                        )
                        SingleUploadResult.TransientFailure(msg)
                    }
                }
            }
        } catch (e: CancellationException) {
            complaintDao.upsert(
                syncingDraft.copy(
                    syncStatus = SyncStatus.PENDING,
                    updatedAt = System.currentTimeMillis()
                )
            )
            throw e
        } catch (e: IOException) {
            _isOfflineMode.value = true
            val mapped = mapNetworkException("Sync complaint", "api/complaints", e)
            complaintDao.upsert(
                syncingDraft.copy(
                    syncStatus = SyncStatus.PENDING,
                    syncError = "Waiting for internet connection...",
                    updatedAt = System.currentTimeMillis()
                )
            )
            SingleUploadResult.TransientFailure(mapped.message ?: "Network error", mapped)
        } catch (e: Exception) {
            val mapped = mapNetworkException("Sync complaint", "api/complaints", e)
            complaintDao.upsert(
                syncingDraft.copy(
                    syncStatus = SyncStatus.PENDING,
                    syncError = mapped.message ?: "Sync interrupted. Will retry automatically.",
                    updatedAt = System.currentTimeMillis()
                )
            )
            SingleUploadResult.TransientFailure(mapped.message ?: "Unexpected sync error", mapped)
        }
    }

    private suspend fun tryTriggerAiAnalysisBestEffort(remoteId: String) {
        if (remoteId.isBlank()) return
        try {
            triggerAiAnalysis(remoteId, forceRetry = false)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "Best-effort post-sync AI analysis failed for $remoteId: ${e.message}")
        }
    }

    override suspend fun updateComplaintStatus(
        id: String,
        status: ComplaintStatus,
        resolutionNote: String?
    ): Result<Unit> = withContext(ioDispatcher) {
        val ownerId = resolveActiveOwnerId()
            ?: return@withContext Result.failure(Exception("Your session has expired. Please log in again."))
        val existing = runCatching { complaintDao.getById(id, ownerId) }.getOrNull()
            ?: return@withContext Result.failure(Exception("Complaint record not found."))
        val now = System.currentTimeMillis()
        database.withTransaction {
            complaintDao.upsert(
                existing.copy(
                    status = status,
                    resolutionNote = resolutionNote ?: existing.resolutionNote,
                    updatedAt = now
                )
            )
            timelineDao.upsertEntries(
                listOf(
                    TimelineEntity(
                        localId = "tl_${existing.localId}_${status.name}_$now",
                        complaintLocalId = existing.localId,
                        status = status,
                        note = resolutionNote ?: "",
                        createdAt = now
                    )
                )
            )
        }
        Result.success(Unit)
    }

    override suspend fun assignStaffToComplaint(complaintId: String, staffId: String): Result<Unit> =
        withContext(ioDispatcher) {
            val ownerId = resolveActiveOwnerId()
                ?: return@withContext Result.failure(Exception("Your session has expired. Please log in again."))
            val existing = runCatching { complaintDao.getById(complaintId, ownerId) }.getOrNull()
                ?: return@withContext Result.failure(Exception("Complaint record not found."))
            complaintDao.upsert(
                existing.copy(
                    assignedStaffId = staffId,
                    status = ComplaintStatus.ASSIGNED,
                    updatedAt = System.currentTimeMillis()
                )
            )
            Result.success(Unit)
        }

    override suspend fun submitFeedback(
        complaintId: String,
        rating: Int,
        note: String?
    ): Result<Unit> = withContext(ioDispatcher) {
        val ownerId = resolveActiveOwnerId()
            ?: return@withContext Result.failure(Exception("Your session has expired. Please log in again."))
        val existing = runCatching { complaintDao.getById(complaintId, ownerId) }.getOrNull()
            ?: return@withContext Result.failure(Exception("Complaint record not found."))
        complaintDao.upsert(
            existing.copy(
                feedbackRating = rating,
                feedbackNote = note,
                updatedAt = System.currentTimeMillis()
            )
        )
        Result.success(Unit)
    }

    override fun getAvailableStaff(): Flow<List<Staff>> = MutableStateFlow(staffList)

    override fun getNotificationsForUser(userId: String): Flow<List<Notification>> {
        if (userId.isBlank()) return flowOf(emptyList())
        return notificationDao.observeByOwner(userId)
            .map { rows -> rows.map { with(HostelCareMappers) { it.toDomain() } } }
            .catch { e ->
                Log.e(TAG, "Error observing notifications for $userId: ${e.message}")
                emit(emptyList())
            }
    }

    override suspend fun markNotificationAsRead(id: String) {
        markInAppNotificationRead(id)
    }

    override suspend fun analyzeComplaint(
        title: String,
        description: String,
        category: String?
    ): Result<AiAnalysisResult> = withContext(ioDispatcher) {
        try {
            val req = AiAnalyzeRequest(title = title, description = description, category = category)
            val response = apiService.analyzeComplaint(req)
            if (response.isSuccessful) {
                val data = response.body()?.analysis
                if (data != null) {
                    val catEnum = HostelCareMappers.parseCategory(data.category)
                    val prioEnum = HostelCareMappers.parsePriority(data.priority)
                    Result.success(AiAnalysisResult(catEnum, prioEnum, data.summary))
                } else {
                    Result.failure(Exception("Empty AI analysis result"))
                }
            } else {
                val errorBody = runCatching { response.errorBody()?.string() }.getOrNull()
                Result.failure(Exception(errorBody ?: "AI analysis failed"))
            }
        } catch (e: Exception) {
            Result.failure(mapNetworkException("Analyze complaint", "api/ai/analyze-complaint", e))
        }
    }

    // =====================================================
    // WARDEN & STAFF PORTALS + IN-APP NOTIFICATIONS (REMOTE)
    // =====================================================

    override suspend fun getWardenDashboard(): Result<WardenDashboardResponse> = withContext(ioDispatcher) {
        executeRemote("Failed to load dashboard") { apiService.getWardenDashboard() }
    }

    override suspend fun getWardenComplaints(
        search: String?,
        status: String?,
        category: String?,
        priority: String?
    ): Result<List<WardenRecentComplaint>> = withContext(ioDispatcher) {
        executeRemote("Failed to load complaints") {
            apiService.getWardenComplaints(search, status, category, priority)
        }.map { it.complaints }
    }

    override suspend fun getWardenComplaintDetail(id: String): Result<WardenComplaintDetail> =
        withContext(ioDispatcher) {
            executeRemote("Failed to load complaint details") {
                apiService.getWardenComplaintDetail(id)
            }.map { it.complaint }
        }

    override suspend fun updateWardenComplaintStatus(
        id: String,
        status: String,
        note: String?,
        resolutionNote: String?
    ): Result<Unit> = withContext(ioDispatcher) {
        executeRemote("Failed to update complaint status") {
            apiService.updateWardenComplaintStatus(
                id,
                UpdateComplaintStatusRequest(status = status, note = note, resolutionNote = resolutionNote)
            )
        }.map { }
    }

    override suspend fun assignWardenStaff(
        id: String,
        staffId: String,
        instructions: String?
    ): Result<Unit> = withContext(ioDispatcher) {
        executeRemote("Failed to assign staff") {
            apiService.assignWardenStaff(id, AssignStaffRequest(staffId = staffId, instructions = instructions))
        }.map { }
    }

    override suspend fun getWardenStaff(
        filter: String?,
        search: String?
    ): Result<List<WardenStaffItem>> = withContext(ioDispatcher) {
        executeRemote("Failed to load staff list") {
            apiService.getWardenStaff(filter, search)
        }.map { it.staff }
    }

    override suspend fun createWardenStaff(request: CreateStaffRequest): Result<Unit> =
        withContext(ioDispatcher) {
            executeRemote("Failed to create staff") {
                apiService.createWardenStaff(request)
            }.map { }
        }

    override suspend fun getWardenStaffDetail(id: String): Result<WardenStaffDetail> =
        withContext(ioDispatcher) {
            executeRemote("Failed to load staff details") {
                apiService.getWardenStaffDetail(id)
            }.map { it.staff }
        }

    override suspend fun updateWardenStaff(id: String, request: UpdateStaffRequest): Result<Unit> =
        withContext(ioDispatcher) {
            executeRemote("Failed to update staff") {
                apiService.updateWardenStaff(id, request)
            }.map { }
        }

    override suspend fun toggleWardenStaffStatus(id: String, isActive: Boolean): Result<Unit> =
        withContext(ioDispatcher) {
            executeRemote("Failed to update staff status") {
                apiService.toggleWardenStaffStatus(id, ToggleStaffStatusRequest(isActive))
            }.map { }
        }

    override suspend fun getWardenReports(timeRange: String?): Result<WardenReportsResponse> =
        withContext(ioDispatcher) {
            executeRemote("Failed to load reports") { apiService.getWardenReports(timeRange) }
        }

    override suspend fun getWardenProfile(): Result<WardenProfileData> = withContext(ioDispatcher) {
        executeRemote("Failed to load warden profile") {
            apiService.getWardenProfile()
        }.map { it.warden }
    }

    override suspend fun updateWardenProfile(name: String?, phone: String?): Result<Unit> =
        withContext(ioDispatcher) {
            executeRemote("Failed to update profile") {
                apiService.updateWardenProfile(UpdateWardenProfileRequest(name = name, phone = phone))
            }.onSuccess {
                val current = _currentUser.value
                if (current != null) {
                    val refreshed = current.copy(
                        name = name ?: current.name,
                        phone = phone ?: current.phone
                    )
                    sessionMutex.withLock {
                        val saved = persistAuthenticatedProfile(refreshed)
                        _currentUser.value = saved
                    }
                }
            }.map { }
        }

    override suspend fun changePassword(currentPassword: String, newPassword: String): Result<Unit> =
        withContext(ioDispatcher) {
            executeRemote("Failed to update password") {
                apiService.changePassword(
                    ChangePasswordRequest(currentPassword = currentPassword, newPassword = newPassword)
                )
            }.map { }
        }

    override suspend fun getStaffTasks(status: String?): Result<StaffTasksResponse> =
        withContext(ioDispatcher) {
            executeRemote("Failed to load tasks") { apiService.getStaffTasks(status) }
        }

    override suspend fun getStaffTaskDetail(id: String): Result<StaffTaskDetail> =
        withContext(ioDispatcher) {
            executeRemote("Failed to load task details") { apiService.getStaffTaskDetail(id) }
                .map { it.task }
        }

    override suspend fun updateStaffTaskStatus(
        id: String,
        status: String?,
        workNotes: String?
    ): Result<Unit> = withContext(ioDispatcher) {
        executeRemote("Failed to update task") {
            apiService.updateStaffTaskStatus(id, UpdateStaffTaskStatusRequest(status = status, workNotes = workNotes))
        }.map { }
    }

    override suspend fun completeStaffTask(
        id: String,
        completionNotes: String?,
        completionPhotoUrl: String?
    ): Result<Unit> = withContext(ioDispatcher) {
        executeRemote("Failed to submit completion") {
            apiService.completeStaffTask(
                id,
                CompleteStaffTaskRequest(completionNotes = completionNotes, completionPhotoUrl = completionPhotoUrl)
            )
        }.map { }
    }

    override fun observeInAppNotifications(userId: String): Flow<List<InAppNotificationItem>> {
        if (userId.isBlank()) return flowOf(emptyList())
        return notificationDao.observeByOwner(userId)
            .map { rows -> rows.map { with(HostelCareMappers) { it.toInAppNotificationItem() } } }
            .catch { e ->
                Log.e(TAG, "Error observing Room in-app notifications: ${e.message}")
                emit(emptyList())
            }
    }

    override fun observeUnreadNotificationCount(userId: String): Flow<Int> {
        if (userId.isBlank()) return flowOf(0)
        return notificationDao.observeUnreadCountByOwner(userId)
            .catch { e ->
                Log.e(TAG, "Error observing unread notification count: ${e.message}")
                emit(0)
            }
    }

    override suspend fun refreshNotifications(): Result<Unit> = withContext(ioDispatcher) {
        val activeUser = resolveActiveUser()
        val ownerId = activeUser?.id?.takeIf { it.isNotBlank() }
            ?: return@withContext Result.failure(Exception("Your session has expired. Please log in again."))

        if (!networkChecker()) {
            _isOfflineMode.value = true
            return@withContext Result.failure(
                Exception("Offline mode • Showing cached notifications")
            )
        }

        return@withContext try {
            val response = apiService.getInAppNotifications()
            val body = response.body()
            when {
                response.isSuccessful && body != null -> {
                    _isOfflineMode.value = false
                    if (activeUser.role == Role.STUDENT) {
                        reconcileRemoteNotifications(ownerId, body.notifications)
                    }
                    Result.success(Unit)
                }
                response.code() == 401 || response.code() == 403 -> {
                    sessionMutex.withLock { clearAuthenticatedSession() }
                    Result.failure(Exception("Your session has expired. Please log in again."))
                }
                else -> {
                    val msg = extractErrorMessage(
                        runCatching { response.errorBody()?.string() }.getOrNull(),
                        "Failed to load notifications (${response.code()})"
                    )
                    Result.failure(Exception(msg))
                }
            }
        } catch (_: IOException) {
            _isOfflineMode.value = true
            Result.failure(Exception("Unable to connect to the server. Showing cached notifications."))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    private suspend fun reconcileRemoteNotifications(
        ownerId: String,
        remoteList: List<InAppNotificationItem>
    ) {
        if (remoteList.isEmpty()) {
            // Backend caps GET /api/notifications at latest 50 items and has no delete endpoint;
            // do not prune existing cached rows on an empty or partial response.
            return
        }
        val now = System.currentTimeMillis()
        val existingByRemoteId = runCatching { notificationDao.getAllByOwner(ownerId) }
            .getOrDefault(emptyList())
            .mapNotNull { entity -> entity.remoteId?.takeIf { it.isNotBlank() }?.let { it to entity } }
            .toMap()

        val mapped = remoteList.mapNotNull { item ->
            val cleanRemoteId = item.id.trim()
            if (cleanRemoteId.isBlank()) return@mapNotNull null
            val existing = existingByRemoteId[cleanRemoteId]
                ?: runCatching { notificationDao.findByRemoteIdAndOwner(cleanRemoteId, ownerId) }.getOrNull()
            with(HostelCareMappers) {
                item.toEntity(
                    ownerUserId = ownerId,
                    existingEntity = existing,
                    syncedAt = now
                )
            }
        }

        if (mapped.isNotEmpty()) {
            database.withTransaction {
                notificationDao.upsertAll(mapped)
            }
        }
    }

    override suspend fun getInAppNotifications(): Result<InAppNotificationsResponse> =
        withContext(ioDispatcher) {
            val activeUser = resolveActiveUser()
            executeRemote("Failed to load notifications") { apiService.getInAppNotifications() }
                .onSuccess { body ->
                    if (activeUser != null && activeUser.role == Role.STUDENT && activeUser.id.isNotBlank()) {
                        runCatching { reconcileRemoteNotifications(activeUser.id, body.notifications) }
                            .onFailure { e -> Log.w(TAG, "Failed caching student notifications: ${e.message}") }
                    }
                }
        }

    override suspend fun markInAppNotificationRead(id: String): Result<Unit> =
        withContext(ioDispatcher) {
            val activeUser = resolveActiveUser()
            val isStudent = activeUser?.role == Role.STUDENT && activeUser.id.isNotBlank()
            var remoteTargetId = id

            if (isStudent) {
                val existing = runCatching { notificationDao.findByIdAndOwner(id, activeUser!!.id) }.getOrNull()
                if (existing != null) {
                    remoteTargetId = existing.remoteId?.takeIf { it.isNotBlank() } ?: id
                }
                // Update Room immediately so Student UI and unread count react cleanly.
                runCatching {
                    notificationDao.updateReadStatus(
                        id = id,
                        ownerUserId = activeUser!!.id,
                        isRead = true,
                        updatedAt = System.currentTimeMillis()
                    )
                }
            }

            if (!networkChecker()) {
                _isOfflineMode.value = true
                return@withContext Result.failure(
                    Exception(
                        if (isStudent) {
                            "Marked read locally while offline. Server was not updated yet."
                        } else {
                            "Unable to connect to the server. Please check your connection and try again."
                        }
                    )
                )
            }

            try {
                val response = apiService.markInAppNotificationRead(remoteTargetId)
                when {
                    response.isSuccessful -> {
                        _isOfflineMode.value = false
                        Result.success(Unit)
                    }
                    response.code() == 401 || response.code() == 403 -> {
                        sessionMutex.withLock { clearAuthenticatedSession() }
                        Result.failure(Exception("Your session has expired. Please log in again."))
                    }
                    else -> {
                        val msg = extractErrorMessage(
                            runCatching { response.errorBody()?.string() }.getOrNull(),
                            if (isStudent) {
                                "Marked read locally, but server update failed (${response.code()})."
                            } else {
                                "Failed to mark notification as read"
                            }
                        )
                        Result.failure(Exception(msg))
                    }
                }
            } catch (_: IOException) {
                _isOfflineMode.value = true
                Result.failure(
                    Exception(
                        if (isStudent) {
                            "Marked read locally, but server could not be reached."
                        } else {
                            "Unable to connect to the server. Please check your connection and try again."
                        }
                    )
                )
            } catch (e: Exception) {
                Result.failure(e)
            }
        }

    override suspend fun markAllInAppNotificationsRead(): Result<Unit> =
        withContext(ioDispatcher) {
            val activeUser = resolveActiveUser()
            val isStudent = activeUser?.role == Role.STUDENT && activeUser.id.isNotBlank()

            if (isStudent) {
                // Update Room immediately so all unread items and badges clear reactively.
                runCatching {
                    notificationDao.markAllAsRead(
                        ownerUserId = activeUser!!.id,
                        updatedAt = System.currentTimeMillis()
                    )
                }
            }

            if (!networkChecker()) {
                _isOfflineMode.value = true
                return@withContext Result.failure(
                    Exception(
                        if (isStudent) {
                            "Marked all read locally while offline. Server was not updated yet."
                        } else {
                            "Unable to connect to the server. Please check your connection and try again."
                        }
                    )
                )
            }

            try {
                val response = apiService.markAllInAppNotificationsRead()
                when {
                    response.isSuccessful -> {
                        _isOfflineMode.value = false
                        Result.success(Unit)
                    }
                    response.code() == 401 || response.code() == 403 -> {
                        sessionMutex.withLock { clearAuthenticatedSession() }
                        Result.failure(Exception("Your session has expired. Please log in again."))
                    }
                    else -> {
                        val msg = extractErrorMessage(
                            runCatching { response.errorBody()?.string() }.getOrNull(),
                            if (isStudent) {
                                "Marked all read locally, but server update failed (${response.code()})."
                            } else {
                                "Failed to mark all notifications as read"
                            }
                        )
                        Result.failure(Exception(msg))
                    }
                }
            } catch (_: IOException) {
                _isOfflineMode.value = true
                Result.failure(
                    Exception(
                        if (isStudent) {
                            "Marked all read locally, but server could not be reached."
                        } else {
                            "Unable to connect to the server. Please check your connection and try again."
                        }
                    )
                )
            } catch (e: Exception) {
                Result.failure(e)
            }
        }

    private suspend fun <T> executeRemote(
        errorPrefix: String,
        block: suspend () -> retrofit2.Response<T>
    ): Result<T> {
        return try {
            val response = block()
            val body = response.body()
            if (response.isSuccessful && body != null) {
                Result.success(body)
            } else {
                val errorMsg = extractErrorMessage(
                    runCatching { response.errorBody()?.string() }.getOrNull(),
                    "$errorPrefix: ${response.message()}"
                )
                Result.failure(Exception(errorMsg))
            }
        } catch (_: IOException) {
            Result.failure(
                Exception("Unable to connect to the server. Please check your connection and try again.")
            )
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    private fun parseJsonErrorMessage(errorBody: String?): String? {
        if (errorBody.isNullOrBlank()) return null
        return try {
            val json = JSONObject(errorBody)
            when {
                json.has("message") && !json.isNull("message") ->
                    json.getString("message").takeIf { it.isNotBlank() }
                json.has("error") && !json.isNull("error") ->
                    json.getString("error").takeIf { it.isNotBlank() }
                else -> null
            }
        } catch (_: Exception) {
            null
        }
    }

    private fun extractErrorMessage(errorBody: String?, fallback: String): String {
        return parseJsonErrorMessage(errorBody) ?: fallback
    }
}
