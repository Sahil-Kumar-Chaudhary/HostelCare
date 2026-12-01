package com.hostelcare.app.data.sync

import android.content.Context
import android.util.Log
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import com.hostelcare.app.HostelCareApp

/**
 * WorkManager CoroutineWorker responsible for uploading offline pending complaints for the
 * currently authenticated user when network connectivity is available.
 */
class ComplaintSyncWorker(
    appContext: Context,
    workerParams: WorkerParameters
) : CoroutineWorker(appContext, workerParams) {

    companion object {
        private const val TAG = "ComplaintSyncWorker"
        const val MAX_TRANSIENT_RETRY_ATTEMPTS = 8

        internal var testExecutorProvider: ((Context) -> SyncExecutor)? = null
    }

    override suspend fun doWork(): Result {
        val executor: SyncExecutor = testExecutorProvider?.invoke(applicationContext)
            ?: (applicationContext as? HostelCareApp)?.repository as? SyncExecutor
            ?: run {
                Log.w(TAG, "No SyncExecutor available; stopping worker cleanly.")
                return Result.failure()
            }

        return try {
            val outcome = executor.synchronizePendingComplaints()
            Log.i(
                TAG,
                "Sync finished: status=${outcome.status}, uploaded=${outcome.uploadedCount}, " +
                    "transient=${outcome.transientFailureCount}, permanent=${outcome.permanentFailureCount}, " +
                    "authFailed=${outcome.authFailed}, attempt=$runAttemptCount"
            )
            when (outcome.status) {
                SyncBatchStatus.NO_PENDING_WORK,
                SyncBatchStatus.SUCCESS -> Result.success()

                SyncBatchStatus.RETRY_TRANSIENT -> {
                    if (runAttemptCount >= MAX_TRANSIENT_RETRY_ATTEMPTS) {
                        Log.w(TAG, "Reached max retry attempts ($MAX_TRANSIENT_RETRY_ATTEMPTS); stopping backoff loop.")
                        Result.failure()
                    } else {
                        Result.retry()
                    }
                }

                SyncBatchStatus.PERMANENT_OR_AUTH_FAILURE -> {
                    if (!outcome.authFailed &&
                        outcome.transientFailureCount > 0 &&
                        runAttemptCount < MAX_TRANSIENT_RETRY_ATTEMPTS
                    ) {
                        Result.retry()
                    } else {
                        Result.failure()
                    }
                }
            }
        } catch (e: Exception) {
            Log.e(TAG, "Unexpected worker error (${e.javaClass.simpleName}): ${e.message}")
            if (runAttemptCount >= MAX_TRANSIENT_RETRY_ATTEMPTS) Result.failure() else Result.retry()
        }
    }
}
