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
import com.cmolnar65.swimlog.account.WorkoutFileUploadStatus
import com.cmolnar65.swimlog.security.SecretStore
import com.cmolnar65.swimlog.sync.HealthConnectExportWorker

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
                    val client = AppApiClient()
                    val alreadyImportedId = item.importedWorkoutId
                    val outcome = if (alreadyImportedId != null) null else client.uploadWorkoutFile(
                        site = site,
                        token = token,
                        fileName = item.fileName,
                        sizeBytes = item.sizeBytes,
                        input = queue.openDecrypted(item.id),
                    )
                    val importedId = outcome?.workoutId ?: alreadyImportedId
                    if ((outcome?.status == WorkoutFileUploadStatus.IMPORTED || alreadyImportedId != null) && importedId != null && item.locationId != null) {
                        if (alreadyImportedId == null) queue.setImportedWorkoutId(item.id, importedId)
                        try {
                            client.patchJson(site, token, "workouts/$importedId", "{\"location_id\":${item.locationId}}")
                        } catch (network: AppApiNetworkException) {
                            queue.setState(item.id, WorkoutUploadState.QUEUED, "Workout imported; waiting to save its selected location.")
                            return Result.retry()
                        } catch (request: AppApiRequestException) {
                            if (request.status == null || request.status == 408 || request.status == 429 || request.status >= 500) {
                                queue.setState(item.id, WorkoutUploadState.QUEUED, "Workout imported; waiting to save its selected location.")
                                return Result.retry()
                            }
                            queue.finish(item.id, WorkoutUploadState.IMPORTED, "Imported, but Swim Log could not assign the selected location. Edit the workout in Swim Log to add it.")
                            continue
                        }
                    }
                    val state = when (outcome?.status) {
                        WorkoutFileUploadStatus.IMPORTED -> WorkoutUploadState.IMPORTED
                        WorkoutFileUploadStatus.DUPLICATE -> WorkoutUploadState.DUPLICATE
                        WorkoutFileUploadStatus.REVIEW_REQUIRED -> WorkoutUploadState.REVIEW_REQUIRED
                        null -> WorkoutUploadState.IMPORTED
                    }
                    val message = when (state) {
                        WorkoutUploadState.IMPORTED -> when {
                            item.locationId == null -> "Imported to Swim Log."
                            importedId == null -> "Imported, but the selected location was not assigned. Edit the workout in Swim Log to add it."
                            else -> item.locationName?.let { "Imported to Swim Log at $it." } ?: "Imported to Swim Log."
                        }
                        WorkoutUploadState.DUPLICATE -> when {
                            importedId != null -> "This workout was already imported. Its existing record was queued for Health Connect export."
                            item.locationId != null -> "This workout was already imported; the selected location was not applied, and its existing record could not be identified."
                            else -> "This workout was already imported, but its existing record could not be identified for Health Connect export."
                        }
                        WorkoutUploadState.REVIEW_REQUIRED -> item.locationName?.let { "Uploaded for review; location $it will need to be added after review." }
                            ?: "Uploaded; it is waiting for review in Swim Log."
                        else -> null
                    }
                    if ((outcome?.status in setOf(WorkoutFileUploadStatus.IMPORTED, WorkoutFileUploadStatus.DUPLICATE) || alreadyImportedId != null) && importedId != null) {
                        HealthConnectExportWorker.enqueueWorkout(applicationContext, importedId)
                    }
                    queue.finish(item.id, state, message, outcome?.reviewImportId)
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
