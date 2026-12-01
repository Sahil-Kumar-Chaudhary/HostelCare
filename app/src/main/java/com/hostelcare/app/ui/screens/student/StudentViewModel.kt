package com.hostelcare.app.ui.screens.student

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.hostelcare.app.ai.AiComplaintAnalyzer
import com.hostelcare.app.data.model.Complaint
import com.hostelcare.app.data.model.Notification
import com.hostelcare.app.data.model.SyncStatus
import com.hostelcare.app.data.model.TimelineItem
import com.hostelcare.app.data.remote.InAppNotificationItem
import com.hostelcare.app.data.repository.HostelRepository
import com.hostelcare.app.data.sync.SyncBatchStatus
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.distinctUntilChangedBy
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.util.UUID

class StudentViewModel(
    private val repository: HostelRepository,
    private val aiAnalyzer: AiComplaintAnalyzer
) : ViewModel() {

    val currentUser = repository.currentUserFlow()

    val isOfflineMode: StateFlow<Boolean> = repository.isOfflineModeFlow()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), false)

    @OptIn(ExperimentalCoroutinesApi::class)
    val complaints: StateFlow<List<Complaint>> = currentUser
        .flatMapLatest { user ->
            if (user != null) {
                repository.getComplaintsForStudent(user.id)
            } else {
                flowOf(emptyList())
            }
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), emptyList())

    @OptIn(ExperimentalCoroutinesApi::class)
    val pendingSyncCount: StateFlow<Int> = currentUser
        .flatMapLatest { user ->
            if (user != null) {
                repository.observePendingSyncCount(user.id)
            } else {
                flowOf(0)
            }
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), 0)

    private val _isSyncingPending = MutableStateFlow(false)
    val isSyncingPending: StateFlow<Boolean> = _isSyncingPending.asStateFlow()

    private val _selectedComplaintId = MutableStateFlow<String?>(null)
    private val _isDetailsRefreshing = MutableStateFlow(false)
    private val _detailsError = MutableStateFlow<String?>(null)

    @OptIn(ExperimentalCoroutinesApi::class)
    val observedComplaint: StateFlow<Complaint?> = combine(
        currentUser.map { it?.id }.distinctUntilChanged(),
        _selectedComplaintId
    ) { userId, id -> userId to id }
        .flatMapLatest { (userId, id) ->
            if (userId.isNullOrBlank() || id.isNullOrBlank()) {
                flowOf(null)
            } else {
                repository.getComplaint(id)
            }
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), null)

    @OptIn(ExperimentalCoroutinesApi::class)
    val observedTimeline: StateFlow<List<TimelineItem>> = combine(
        currentUser.map { it?.id }.distinctUntilChanged(),
        _selectedComplaintId
    ) { userId, id -> userId to id }
        .flatMapLatest { (userId, id) ->
            if (userId.isNullOrBlank() || id.isNullOrBlank()) {
                flowOf(emptyList())
            } else {
                repository.getComplaintTimeline(id)
            }
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), emptyList())

    val complaintDetailsState: StateFlow<ComplaintDetailsState> = combine(
        observedComplaint,
        _isDetailsRefreshing,
        _detailsError
    ) { cached, isRefreshing, error ->
        when {
            cached != null -> ComplaintDetailsState.Success(cached)
            isRefreshing -> ComplaintDetailsState.Loading
            error != null -> ComplaintDetailsState.Error(error)
            else -> ComplaintDetailsState.Loading
        }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), ComplaintDetailsState.Loading)

    @OptIn(ExperimentalCoroutinesApi::class)
    val notifications: StateFlow<List<Notification>> = currentUser
        .flatMapLatest { user ->
            if (user != null) repository.getNotificationsForUser(user.id) else flowOf(emptyList())
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), emptyList())

    @OptIn(ExperimentalCoroutinesApi::class)
    private val cachedInAppNotifications: StateFlow<List<InAppNotificationItem>> = currentUser
        .flatMapLatest { user ->
            if (user != null) repository.observeInAppNotifications(user.id) else flowOf(emptyList())
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), emptyList())

    @OptIn(ExperimentalCoroutinesApi::class)
    val unreadCount: StateFlow<Int> = currentUser
        .flatMapLatest { user ->
            if (user != null) repository.observeUnreadNotificationCount(user.id) else flowOf(0)
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), 0)

    private val _isNotificationsLoading = MutableStateFlow(false)
    val isNotificationsRefreshing: StateFlow<Boolean> = _isNotificationsLoading.asStateFlow()

    private val _notificationsSyncError = MutableStateFlow<String?>(null)
    val notificationsError: StateFlow<String?> = _notificationsSyncError.asStateFlow()

    val notificationsState: StateFlow<StudentNotificationsUiState> = combine(
        cachedInAppNotifications,
        unreadCount,
        _isNotificationsLoading,
        _notificationsSyncError,
        isOfflineMode
    ) { cached, unread, isLoading, error, offline ->
        when {
            cached.isNotEmpty() -> StudentNotificationsUiState.Success(cached, unread)
            isLoading -> StudentNotificationsUiState.Loading
            error != null && !offline -> StudentNotificationsUiState.Error(error)
            else -> StudentNotificationsUiState.Empty
        }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), StudentNotificationsUiState.Loading)

    private val _newComplaintState = MutableStateFlow<NewComplaintState>(NewComplaintState.Idle)
    val newComplaintState: StateFlow<NewComplaintState> = _newComplaintState.asStateFlow()

    private val _draftComplaint = MutableStateFlow<Complaint?>(null)
    val draftComplaint: StateFlow<Complaint?> = _draftComplaint.asStateFlow()

    private var activeSubmissionClientRequestId: String? = null
    private var activeSubmissionLocalId: String? = null

    val staffList = repository.getAvailableStaff()
    var selectedPhotoBytes: ByteArray? = null
    var selectedPhotoMimeType: String? = null

    init {
        var previousUserId: String? = null
        viewModelScope.launch {
            currentUser
                .distinctUntilChangedBy { it?.id }
                .collectLatest { user ->
                    val nextUserId = user?.id
                    if (previousUserId != null && previousUserId != nextUserId) {
                        _selectedComplaintId.value = null
                        _detailsError.value = null
                        _isDetailsRefreshing.value = false
                        resetComplaintState()
                    }
                    previousUserId = nextUserId
                    if (user != null) {
                        launch { repository.refreshComplaints() }
                        launch { loadNotifications() }
                    } else {
                        _selectedComplaintId.value = null
                        _detailsError.value = null
                        _isDetailsRefreshing.value = false
                        _notificationsSyncError.value = null
                    }
                }
        }
    }

    fun refreshComplaints() {
        viewModelScope.launch {
            repository.refreshComplaints()
        }
    }

    fun logout() {
        viewModelScope.launch {
            repository.logout()
            resetComplaintState()
        }
    }

    fun startNewComplaint(complaint: Complaint) {
        val stableRequestId = activeSubmissionClientRequestId ?: UUID.randomUUID().toString().also {
            activeSubmissionClientRequestId = it
        }
        val stableLocalId = activeSubmissionLocalId ?: UUID.randomUUID().toString().also {
            activeSubmissionLocalId = it
        }
        _draftComplaint.value = complaint.copy(
            localId = stableLocalId,
            clientRequestId = stableRequestId
        )
        _newComplaintState.value = NewComplaintState.Idle
    }

    fun analyzeComplaint() {
        val draft = _draftComplaint.value ?: return
        viewModelScope.launch {
            _newComplaintState.value = NewComplaintState.Analyzing
            val result = repository.analyzeComplaint(draft.title, draft.description, draft.category.name)
            if (result.isSuccess) {
                val analysis = result.getOrNull()!!
                _draftComplaint.value = draft.copy(
                    category = analysis.category,
                    priority = analysis.priority,
                    aiSummary = analysis.summary
                )
                _newComplaintState.value = NewComplaintState.AnalysisComplete(analysis)
            } else {
                _newComplaintState.value = NewComplaintState.Error(
                    result.exceptionOrNull()?.message ?: "AI analysis is currently unavailable. Please try again."
                )
            }
        }
    }

    fun submitComplaint() {
        val draft = _draftComplaint.value ?: return
        viewModelScope.launch {
            _newComplaintState.value = NewComplaintState.Submitting
            val result = repository.submitComplaint(draft, selectedPhotoBytes, selectedPhotoMimeType)
            if (result.isSuccess) {
                selectedPhotoBytes = null
                selectedPhotoMimeType = null
                activeSubmissionClientRequestId = null
                activeSubmissionLocalId = null
                val createdComplaint = result.getOrNull()
                if (createdComplaint != null) {
                    val queuedOffline = createdComplaint.syncStatus != SyncStatus.SYNCED
                    _draftComplaint.value = null
                    _newComplaintState.value = NewComplaintState.Success(
                        complaintId = createdComplaint.id,
                        isQueuedOffline = queuedOffline
                    )
                    if (!queuedOffline) {
                        repository.refreshComplaints()
                        loadNotifications()
                        triggerAiAnalysis(createdComplaint.id)
                    }
                } else {
                    _newComplaintState.value = NewComplaintState.Error("Submission failed")
                }
            } else {
                // Keep _draftComplaint and activeSubmissionClientRequestId intact so user can retry safely.
                _newComplaintState.value = NewComplaintState.Error(
                    result.exceptionOrNull()?.message ?: "Submission failed"
                )
            }
        }
    }

    fun clearSubmissionError() {
        if (_newComplaintState.value is NewComplaintState.Error) {
            _newComplaintState.value = NewComplaintState.Idle
        }
    }

    fun triggerAiAnalysis(complaintId: String, forceRetry: Boolean = false) {
        viewModelScope.launch {
            val result = repository.triggerAiAnalysis(complaintId, forceRetry)
            if (result.isSuccess) {
                repository.refreshComplaints()
            }
        }
    }

    fun fetchComplaintDetails(id: String) {
        _selectedComplaintId.value = id
        _detailsError.value = null
        viewModelScope.launch {
            _isDetailsRefreshing.value = true
            val result = repository.fetchComplaint(id)
            _isDetailsRefreshing.value = false
            if (result.isFailure && observedComplaint.value == null) {
                _detailsError.value = result.exceptionOrNull()?.message ?: "Failed to load complaint"
            }
        }
    }

    suspend fun refreshComplaintDetails(id: String): Boolean {
        _selectedComplaintId.value = id
        _detailsError.value = null
        _isDetailsRefreshing.value = true
        val result = repository.fetchComplaint(id)
        _isDetailsRefreshing.value = false
        if (result.isSuccess) {
            repository.refreshComplaints()
            return true
        }
        return false
    }

    fun withdrawComplaint(
        complaintId: String,
        reason: String? = null,
        onResult: (Boolean, String?) -> Unit
    ) {
        viewModelScope.launch {
            val result = repository.withdrawComplaint(complaintId, reason)
            if (result.isSuccess) {
                repository.refreshComplaints()
                onResult(true, "Complaint withdrawn successfully")
            } else {
                val msg = result.exceptionOrNull()?.message ?: "Failed to withdraw complaint"
                onResult(false, msg)
            }
        }
    }

    fun resetComplaintState() {
        _newComplaintState.value = NewComplaintState.Idle
        _draftComplaint.value = null
        activeSubmissionClientRequestId = null
        activeSubmissionLocalId = null
        _selectedComplaintId.value = null
        _detailsError.value = null
        _isDetailsRefreshing.value = false
    }

    fun markNotificationRead(id: String) {
        markInAppNotificationRead(id)
    }

    fun markInAppNotificationRead(
        id: String,
        onResult: ((Boolean, String?) -> Unit)? = null
    ) {
        viewModelScope.launch {
            val res = repository.markInAppNotificationRead(id)
            if (res.isSuccess) {
                _notificationsSyncError.value = null
                onResult?.invoke(true, null)
            } else {
                val msg = res.exceptionOrNull()?.message
                    ?: "Marked read locally, but server sync failed."
                _notificationsSyncError.value = msg
                onResult?.invoke(false, msg)
            }
        }
    }

    fun markAllInAppNotificationsRead(
        onResult: ((Boolean, String?) -> Unit)? = null
    ) {
        viewModelScope.launch {
            val res = repository.markAllInAppNotificationsRead()
            if (res.isSuccess) {
                _notificationsSyncError.value = null
                onResult?.invoke(true, null)
            } else {
                val msg = res.exceptionOrNull()?.message
                    ?: "Marked all read locally, but server sync failed."
                _notificationsSyncError.value = msg
                onResult?.invoke(false, msg)
            }
        }
    }

    fun loadNotifications() {
        viewModelScope.launch {
            _isNotificationsLoading.value = true
            _notificationsSyncError.value = null
            val result = repository.refreshNotifications()
            _isNotificationsLoading.value = false
            if (result.isFailure) {
                _notificationsSyncError.value =
                    result.exceptionOrNull()?.message ?: "Failed to load notifications"
            }
        }
    }

    fun submitFeedback(complaintId: String, rating: Int, note: String) {
        viewModelScope.launch {
            repository.submitFeedback(complaintId, rating, note)
        }
    }

    private val _updateProfileState = MutableStateFlow<UpdateProfileState>(UpdateProfileState.Idle)
    val updateProfileState: StateFlow<UpdateProfileState> = _updateProfileState.asStateFlow()

    var profilePhotoBytes: ByteArray? = null
    var profilePhotoMimeType: String? = null
    var removeProfilePhoto: Boolean = false

    fun updateProfile(
        name: String,
        email: String,
        hostelBlock: String,
        roomNumber: String,
        phone: String = "",
        collegeName: String? = null,
        course: String? = null,
        currentYear: String? = null,
        semester: String? = null,
        hostelName: String? = null
    ) {
        viewModelScope.launch {
            _updateProfileState.value = UpdateProfileState.Loading
            val current = repository.getCurrentUser() ?: repository.getCachedUser()
            if (current == null) {
                _updateProfileState.value = UpdateProfileState.Error("Session expired")
                return@launch
            }
            val updated = current.copy(
                name = name,
                email = email,
                hostelBlock = hostelBlock,
                roomNumber = roomNumber,
                phone = phone,
                collegeName = collegeName ?: current.collegeName,
                course = course ?: current.course,
                currentYear = currentYear ?: current.currentYear,
                semester = semester ?: current.semester,
                hostelName = hostelName ?: current.hostelName
            )
            val result = repository.updateUser(updated)

            if (result.isSuccess) {
                var photoError: String? = null
                if (removeProfilePhoto) {
                    val r = repository.deleteProfilePhoto()
                    if (r.isFailure) photoError = r.exceptionOrNull()?.message
                } else if (profilePhotoBytes != null && profilePhotoMimeType != null) {
                    val r = repository.updateProfilePhoto(profilePhotoBytes!!, profilePhotoMimeType!!)
                    if (r.isFailure) photoError = r.exceptionOrNull()?.message
                }

                profilePhotoBytes = null
                profilePhotoMimeType = null
                removeProfilePhoto = false

                if (photoError == null) {
                    _updateProfileState.value = UpdateProfileState.Success
                } else {
                    _updateProfileState.value = UpdateProfileState.Error("Profile updated, but photo failed: $photoError")
                }
            } else {
                _updateProfileState.value = UpdateProfileState.Error(result.exceptionOrNull()?.message ?: "Update failed")
            }
        }
    }

    fun uploadProfilePhotoDirect(bytes: ByteArray, mimeType: String) {
        viewModelScope.launch {
            _updateProfileState.value = UpdateProfileState.Loading
            val r = repository.updateProfilePhoto(bytes, mimeType)
            if (r.isSuccess) {
                _updateProfileState.value = UpdateProfileState.Success
            } else {
                _updateProfileState.value = UpdateProfileState.Error(r.exceptionOrNull()?.message ?: "Failed to upload photo")
            }
        }
    }

    fun deleteProfilePhotoDirect() {
        viewModelScope.launch {
            _updateProfileState.value = UpdateProfileState.Loading
            val r = repository.deleteProfilePhoto()
            if (r.isSuccess) {
                _updateProfileState.value = UpdateProfileState.Success
            } else {
                _updateProfileState.value = UpdateProfileState.Error(r.exceptionOrNull()?.message ?: "Failed to remove photo")
            }
        }
    }

    fun resetUpdateState() {
        _updateProfileState.value = UpdateProfileState.Idle
    }

    fun syncPendingComplaints(onResult: ((Boolean, String) -> Unit)? = null) {
        if (_isSyncingPending.value) return
        viewModelScope.launch {
            _isSyncingPending.value = true
            val outcome = repository.synchronizePendingComplaintsNow()
            _isSyncingPending.value = false
            val (ok, msg) = when (outcome.status) {
                SyncBatchStatus.NO_PENDING_WORK ->
                    true to "All complaints are up to date."
                SyncBatchStatus.SUCCESS ->
                    true to "Synced ${outcome.uploadedCount} complaint${if (outcome.uploadedCount == 1) "" else "s"}."
                SyncBatchStatus.RETRY_TRANSIENT ->
                    false to "Waiting for internet connection. Will retry automatically."
                SyncBatchStatus.PERMANENT_OR_AUTH_FAILURE ->
                    if (outcome.authFailed) false to "Your session has expired. Please log in again."
                    else false to "Some complaints could not sync. Open a complaint to retry."
            }
            if (ok && outcome.uploadedCount > 0) {
                loadNotifications()
            }
            onResult?.invoke(ok, msg)
        }
    }

    fun retryComplaintSync(localId: String, onResult: (Boolean, String) -> Unit) {
        if (_isSyncingPending.value) return
        viewModelScope.launch {
            _isSyncingPending.value = true
            val result = repository.retrySyncComplaint(localId)
            _isSyncingPending.value = false
            if (result.isSuccess) {
                loadNotifications()
                onResult(true, "Complaint synced or queued for upload")
            } else {
                onResult(false, result.exceptionOrNull()?.message ?: "Sync retry queued")
            }
        }
    }
}

sealed class UpdateProfileState {
    object Idle : UpdateProfileState()
    object Loading : UpdateProfileState()
    object Success : UpdateProfileState()
    data class Error(val message: String) : UpdateProfileState()
}

sealed class NewComplaintState {
    object Idle : NewComplaintState()
    object Analyzing : NewComplaintState()
    data class AnalysisComplete(val result: com.hostelcare.app.data.model.AiAnalysisResult) : NewComplaintState()
    object Submitting : NewComplaintState()
    data class Success(val complaintId: String, val isQueuedOffline: Boolean = false) : NewComplaintState()
    data class Error(val message: String) : NewComplaintState()
}

sealed class ComplaintDetailsState {
    object Loading : ComplaintDetailsState()
    data class Success(val complaint: com.hostelcare.app.data.model.Complaint) : ComplaintDetailsState()
    data class Error(val message: String) : ComplaintDetailsState()
}

sealed class StudentNotificationsUiState {
    object Loading : StudentNotificationsUiState()
    data class Success(val notifications: List<InAppNotificationItem>, val unreadCount: Int) : StudentNotificationsUiState()
    object Empty : StudentNotificationsUiState()
    data class Error(val message: String) : StudentNotificationsUiState()
}
