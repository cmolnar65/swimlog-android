package com.cmolnar65.swimlog.upload

import android.content.Context
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.cmolnar65.swimlog.account.AppApiClient
import com.cmolnar65.swimlog.account.AppApiNetworkException
import com.cmolnar65.swimlog.account.AppApiRequestException
import com.cmolnar65.swimlog.account.WorkoutFileUploadResult
import com.cmolnar65.swimlog.security.SecretStore

class WorkoutUploadWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val store = SecretStore(applicationContext)
        val site = store.endpoint() ?: return Result.success()
        val token = store.token() ?: return Result.success()
        if (!store.isAppToken() || "workouts:write" !in store.appScopes()) return Result.success()
        val accountKey = store.workoutUploadAccountKey() ?: return Result.success()
        val queue = WorkoutUploadQueue(applicationContext)
        return try {
            queue.recoverInterruptedUploads()
            while (true) {
                val item = queue.nextQueued(accountKey) ?: break
                queue.setState(item.id, WorkoutUploadState.UPLOADING)
                try {
                    val outcome = AppApiClient().uploadWorkoutFile(
                        site = site,
                        token = token,
                        fileName = item.fileName,
                        sizeBytes = item.sizeBytes,
                        input = queue.openDecrypted(item.id),
                    )
                    val state = when (outcome) {
                        WorkoutFileUploadResult.IMPORTED -> WorkoutUploadState.IMPORTED
                        WorkoutFileUploadResult.DUPLICATE -> WorkoutUploadState.DUPLICATE
                        WorkoutFileUploadResult.REVIEW_REQUIRED -> WorkoutUploadState.REVIEW_REQUIRED
                    }
                    val message = when (state) {
                        WorkoutUploadState.IMPORTED -> "Imported to Swim Log."
                        WorkoutUploadState.DUPLICATE -> "This workout was already imported."
                        WorkoutUploadState.REVIEW_REQUIRED -> "Uploaded; it is waiting for review in Swim Log."
                        else -> null
                    }
                    queue.finish(item.id, state, message)
                } catch (network: AppApiNetworkException) {
                    queue.setState(item.id, WorkoutUploadState.QUEUED, "Waiting for a secure connection; Android will retry.")
                    return Result.retry()
                } catch (request: AppApiRequestException) {
                    if (request.status == null || request.status == 408 || request.status == 429 || request.status >= 500) {
                        queue.setState(item.id, WorkoutUploadState.QUEUED, "Temporary server issue; Android will retry.")
                        return Result.retry()
                    }
                    val message = when (request.status) {
                        401, 403 -> "Check Swim Log REST API access and workout upload permission in Settings, then retry."
                        413 -> "This file is larger than the server's upload limit."
                        else -> "Swim Log could not import this file. Check its format, then retry or remove it."
                    }
                    queue.setState(item.id, WorkoutUploadState.FAILED, message)
                }
            }
            Result.success()
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            Result.retry()
        }
    }

    companion object {
        private const val UNIQUE_NAME = "swimlog-workout-file-uploads"

        fun enqueue(context: Context) {
            val request = OneTimeWorkRequestBuilder<WorkoutUploadWorker>()
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                .build()
            WorkManager.getInstance(context).enqueueUniqueWork(UNIQUE_NAME, ExistingWorkPolicy.APPEND_OR_REPLACE, request)
        }
    }
}
