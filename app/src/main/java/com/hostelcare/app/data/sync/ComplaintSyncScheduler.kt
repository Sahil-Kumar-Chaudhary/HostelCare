package com.hostelcare.app.data.sync

import android.content.Context
import android.os.Looper
import android.util.Log
import androidx.core.content.ContextCompat
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequest
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkInfo
import androidx.work.WorkManager
import com.hostelcare.app.data.local.HostelCareDatabase
import java.util.concurrent.TimeUnit

/**
 * Schedules unique WorkManager synchronization for pending offline complaints.
 */
object ComplaintSyncScheduler {
    private const val TAG = "ComplaintSyncScheduler"
    const val UNIQUE_SYNC_WORK_NAME = "hostelcare_pending_complaint_sync"
    const val SYNC_WORK_TAG = "complaint_sync"
    const val BACKOFF_SECONDS = 30L

    fun buildSyncRequest(): OneTimeWorkRequest {
        val constraints = Constraints.Builder()
            .setRequiredNetworkType(NetworkType.CONNECTED)
            .build()

        return OneTimeWorkRequestBuilder<ComplaintSyncWorker>()
            .setConstraints(constraints)
            .setBackoffCriteria(
                BackoffPolicy.EXPONENTIAL,
                BACKOFF_SECONDS,
                TimeUnit.SECONDS
            )
            .addTag(SYNC_WORK_TAG)
            .build()
    }

    fun scheduleSync(context: Context) {
        val appContext = context.applicationContext
        val workManager = WorkManager.getInstance(appContext)
        val request = buildSyncRequest()
        val future = workManager.getWorkInfosForUniqueWork(UNIQUE_SYNC_WORK_NAME)

        val enqueueFromInfos: (List<WorkInfo>) -> Unit = { existingInfos ->
            val hasQueued = existingInfos.any {
                it.state == WorkInfo.State.ENQUEUED || it.state == WorkInfo.State.BLOCKED
            }
            if (!hasQueued) {
                val hasRunning = existingInfos.any { it.state == WorkInfo.State.RUNNING }
                val policy = if (hasRunning) {
                    ExistingWorkPolicy.APPEND_OR_REPLACE
                } else {
                    ExistingWorkPolicy.REPLACE
                }
                workManager.enqueueUniqueWork(UNIQUE_SYNC_WORK_NAME, policy, request)
                Log.i(TAG, "Scheduled unique complaint sync work with policy=$policy")
            }
        }

        if (Looper.myLooper() == Looper.getMainLooper()) {
            future.addListener(
                {
                    val existingInfos = runCatching { future.get() }.getOrNull().orEmpty()
                    enqueueFromInfos(existingInfos)
                },
                ContextCompat.getMainExecutor(appContext)
            )
            return
        }

        val existingInfos = runCatching { future.get() }.getOrNull().orEmpty()
        enqueueFromInfos(existingInfos)
    }

    suspend fun scheduleSyncIfPending(
        context: Context,
        database: HostelCareDatabase,
        ownerUserId: String? = null
    ): Boolean {
        val resolvedOwnerId = ownerUserId?.takeIf { it.isNotBlank() }
            ?: runCatching { database.userProfileDao().getActiveProfile()?.userId }
                .getOrNull()
                ?.takeIf { it.isNotBlank() }
            ?: return false

        val pendingCount = runCatching {
            database.complaintDao().getAutoSyncQueueCount(resolvedOwnerId)
        }.getOrDefault(0)

        if (pendingCount > 0) {
            scheduleSync(context)
            return true
        }
        return false
    }

    fun createTrigger(context: Context): ComplaintSyncTrigger {
        val appContext = context.applicationContext
        return object : ComplaintSyncTrigger {
            override fun scheduleSync() {
                ComplaintSyncScheduler.scheduleSync(appContext)
            }

            override fun scheduleSyncIfPending(hasPending: Boolean) {
                if (hasPending) {
                    ComplaintSyncScheduler.scheduleSync(appContext)
                }
            }
        }
    }
}
