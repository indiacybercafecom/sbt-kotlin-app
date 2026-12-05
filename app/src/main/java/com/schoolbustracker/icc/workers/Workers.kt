package com.schoolbustracker.icc.workers

import android.content.Context
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.schoolbustracker.icc.data.local.PendingOpEntity
import com.schoolbustracker.icc.data.local.PendingOpsImpl
import com.schoolbustracker.icc.di.appContainer
import com.schoolbustracker.icc.domain.models.TripStatus
import java.util.concurrent.TimeUnit

object SyncScheduler {
    private val online = Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()

    fun scheduleTokenSync(context: Context) {
        WorkManager.getInstance(context).enqueueUniqueWork(
            "fcm_token_sync", ExistingWorkPolicy.KEEP,
            OneTimeWorkRequestBuilder<TokenSyncWorker>().setConstraints(online)
                .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS).build(),
        )
    }

    fun scheduleFinalize(context: Context) {
        WorkManager.getInstance(context).enqueueUniqueWork(
            "trip_finalize", ExistingWorkPolicy.REPLACE,
            OneTimeWorkRequestBuilder<TripFinalizeWorker>().setConstraints(online)
                .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS).build(),
        )
    }
}

/** Registers the FCM token once connectivity returns. */
class TokenSyncWorker(ctx: Context, params: WorkerParameters) : CoroutineWorker(ctx, params) {
    override suspend fun doWork(): Result = try {
        applicationContext.appContainer.pushTokens.register(); Result.success()
    } catch (_: Exception) {
        if (runAttemptCount < 5) Result.retry() else Result.failure()
    }
}

/**
 * Re-checks trips that were ended while offline. Idempotent and revalidated: only the signed-in driver's
 * own ops are processed, and the update is applied only if the trip is still active on the server.
 */
class TripFinalizeWorker(ctx: Context, params: WorkerParameters) : CoroutineWorker(ctx, params) {
    override suspend fun doWork(): Result {
        val c = applicationContext.appContainer
        val uid = c.auth.currentUser?.uid ?: return Result.success()
        val dao = c.database.pendingOpDao()
        dao.deleteOthers(uid)
        var retry = false
        for (op in dao.forOwner(uid)) {
            if (op.type != PendingOpEntity.TYPE_END_TRIP) { dao.delete(op.id); continue }
            val decoded = PendingOpsImpl.decode(op.payload)
            if (decoded == null) { dao.delete(op.id); continue }
            try {
                when (c.tripRepository.getTripStatus(op.targetId)) {
                    TripStatus.ACTIVE -> c.tripRepository.completeTrip(op.targetId, decoded.end, decoded.distanceKm, decoded.path)
                    null -> { dao.bumpAttempts(op.id); if (op.attempts < 10) retry = true else dao.delete(op.id); continue }
                    else -> Unit
                }
                runCatching { c.trackingRemote.publishTripEnd(decoded.session) }
                dao.delete(op.id)
            } catch (_: Exception) {
                dao.bumpAttempts(op.id)
                if (op.attempts < 10) retry = true else dao.delete(op.id)
            }
        }
        return if (retry) Result.retry() else Result.success()
    }
}
