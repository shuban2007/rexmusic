package com.rexmusic.app.service

import android.content.Context
import androidx.hilt.work.HiltWorker
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.rexmusic.app.data.spotify.MutationDrainOutcome
import com.rexmusic.app.data.spotify.SpotifyMutationCacheEngine
import com.rexmusic.app.data.spotify.SpotifySyncRepository
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import java.util.concurrent.TimeUnit

@HiltWorker
class SpotifyPendingMutationWorker @AssistedInject constructor(
    @Assisted appContext: Context,
    @Assisted params: WorkerParameters,
    private val syncRepository: SpotifySyncRepository
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        return when (val outcome = syncRepository.drainPendingMutations()) {
            is MutationDrainOutcome.Success -> Result.success()
            is MutationDrainOutcome.HasMore -> {
                enqueue(applicationContext, delayMs = outcome.nextDelayMs, replaceExisting = true)
                Result.success()
            }
            is MutationDrainOutcome.RateLimited -> {
                enqueue(
                    applicationContext,
                    delayMs = outcome.retryAfterMs.coerceAtLeast(SpotifyMutationCacheEngine.POST_COOLDOWN_BUFFER_MS),
                    replaceExisting = true
                )
                Result.success()
            }
            is MutationDrainOutcome.NeedsRetry -> Result.retry()
        }
    }

    companion object {
        const val WORK_NAME = "rexmusic_spotify_pending_mutations"

        fun enqueue(
            context: Context,
            delayMs: Long? = null,
            replaceExisting: Boolean = false
        ) {
            val constraints = Constraints.Builder()
                .setRequiredNetworkType(NetworkType.CONNECTED)
                .build()
            val builder = OneTimeWorkRequestBuilder<SpotifyPendingMutationWorker>()
                .setConstraints(constraints)
                .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS)
            if (delayMs != null && delayMs > 0L) {
                builder.setInitialDelay(delayMs, TimeUnit.MILLISECONDS)
            }
            val policy = if (replaceExisting) {
                ExistingWorkPolicy.REPLACE
            } else {
                ExistingWorkPolicy.APPEND_OR_REPLACE
            }
            runCatching {
                WorkManager.getInstance(context).enqueueUniqueWork(
                    WORK_NAME,
                    policy,
                    builder.build()
                )
            }
        }

        fun scheduleAfterCooldown(context: Context, cooldownUntilMs: Long) {
            val remMs = (cooldownUntilMs - System.currentTimeMillis()).coerceAtLeast(0L)
            val delayMs = remMs + SpotifyMutationCacheEngine.POST_COOLDOWN_BUFFER_MS
            enqueue(context, delayMs = delayMs, replaceExisting = true)
        }
    }
}

@HiltWorker
class SpotifyInboundSyncWorker @AssistedInject constructor(
    @Assisted appContext: Context,
    @Assisted params: WorkerParameters,
    private val syncRepository: SpotifySyncRepository
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        val res = syncRepository.pullInboundSync(forceFullReconcile = false)
        return if (res.isSuccess) Result.success() else Result.retry()
    }

    companion object {
        const val PERIODIC_WORK_NAME = "rexmusic_spotify_inbound_periodic_sync"

        fun schedulePeriodic(context: Context) {
            val constraints = Constraints.Builder()
                .setRequiredNetworkType(NetworkType.CONNECTED)
                .build()
            val req = PeriodicWorkRequestBuilder<SpotifyInboundSyncWorker>(6, TimeUnit.HOURS)
                .setConstraints(constraints)
                .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS)
                .build()
            WorkManager.getInstance(context).enqueueUniquePeriodicWork(
                PERIODIC_WORK_NAME,
                ExistingPeriodicWorkPolicy.KEEP,
                req
            )
        }

        fun cancelPeriodic(context: Context) {
            runCatching {
                WorkManager.getInstance(context).cancelUniqueWork(PERIODIC_WORK_NAME)
            }
        }
    }
}
