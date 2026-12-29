package com.example.data

import android.content.Context
import android.util.Log
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.example.AlynApplication
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.TimeUnit

private const val TAG = "PendingSyncWorker"
private const val UNIQUE_WORK_NAME = "alynpos_pending_sync"

/**
 * Guaranteed background flush for offline POS writes (transactions, cash-outs,
 * borrows, operational expenses, and Google Sheet mirror rows).
 *
 * Scheduled whenever a write enters the Room queue or on startup if unsynced
 * items remain, so closing or backgrounding the app never strands sales.
 */
class PendingSyncWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        val app = applicationContext as? AlynApplication ?: return Result.success()
        val repository = app.repository

        val authState = withTimeoutOrNull(10_000L) {
            repository.authManager.state.first { it !is AuthState.Loading }
        }
        if (authState !is AuthState.SignedIn) {
            Log.d(TAG, "Skipping background sync — not signed in ($authState)")
            return Result.success()
        }

        return try {
            val pushed = repository.syncAllNow()
            Log.i(TAG, "Background sync pushed $pushed item(s)")
            if (repository.hasRetryablePendingWork()) {
                Result.retry()
            } else {
                Result.success()
            }
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "Background sync failed; scheduling retry", e)
            Result.retry()
        }
    }

    companion object {
        fun schedule(context: Context) {
            val constraints = Constraints.Builder()
                .setRequiredNetworkType(NetworkType.CONNECTED)
                .build()

            val request = OneTimeWorkRequestBuilder<PendingSyncWorker>()
                .setConstraints(constraints)
                .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS)
                .build()

            WorkManager.getInstance(context.applicationContext)
                .enqueueUniqueWork(UNIQUE_WORK_NAME, ExistingWorkPolicy.KEEP, request)
        }
    }
}
