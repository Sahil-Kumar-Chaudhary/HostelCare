package com.hostelcare.app.data.sync

enum class SyncBatchStatus {
    NO_PENDING_WORK,
    SUCCESS,
    RETRY_TRANSIENT,
    PERMANENT_OR_AUTH_FAILURE
}

data class SyncBatchOutcome(
    val status: SyncBatchStatus,
    val uploadedCount: Int = 0,
    val transientFailureCount: Int = 0,
    val permanentFailureCount: Int = 0,
    val authFailed: Boolean = false
)

fun interface SyncExecutor {
    suspend fun synchronizePendingComplaints(): SyncBatchOutcome
}

interface ComplaintSyncTrigger {
    fun scheduleSync()
    fun scheduleSyncIfPending(hasPending: Boolean)
}
