package org.nina.app.sync

import android.content.Context
import androidx.work.*
import com.google.android.gms.auth.api.identity.Identity
import com.google.android.gms.auth.api.identity.ClearTokenRequest
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException
import org.nina.app.NinaApplication

/** A connected-network work request supplies network-return retries without opening consent in the background. */
class DriveSyncWorker(context: Context, parameters: WorkerParameters) : CoroutineWorker(context, parameters) {
    override suspend fun doWork(): Result {
        val store = DriveStore(applicationContext)
        if (!store.connected) return Result.success()
        val generation = DriveStore.generation
        store.attempt()
        try {
            val authorization = Identity.getAuthorizationClient(applicationContext)
            val result = authorization.authorize(driveAuthorizationRequest()).awaitResult()
            if (!store.connected || generation != DriveStore.generation) return Result.success()
            if (result.hasResolution() || result.accessToken.isNullOrBlank() || DRIVE_SCOPE !in result.grantedScopes) {
                store.error("הסנכרון מושהה, יש לפתוח את ההגדרות ולחבר Drive מחדש")
                return Result.failure()
            }
            val token = result.accessToken!!
            try {
                DriveSyncEngine(applicationContext, (applicationContext as NinaApplication).repository).run(token)
            } catch (error: DriveHttpException) {
                if (error.status == 401) {
                    runCatching { authorization.clearToken(ClearTokenRequest.builder().setToken(token).build()).awaitResult() }
                }
                throw error
            }
            return Result.success()
        } catch (cancelled: CancellationException) { throw cancelled }
        catch (error: Exception) {
            store.error(if (error is com.google.android.gms.common.api.ApiException) authorizationError(error) else driveError(error))
            return if ((error is java.io.IOException && (error !is DriveHttpException || error.retryable || error.status == 401)) && runAttemptCount < 6)
                Result.retry() else Result.failure()
        }
    }

    companion object {
        private const val ONCE = "nina-drive-sync"
        private const val PERIODIC = "nina-drive-periodic"
        fun schedule(context: Context) {
            if (!DriveStore(context).connected) return
            val constraints = Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()
            val work = OneTimeWorkRequestBuilder<DriveSyncWorker>().setConstraints(constraints)
                .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS).build()
            WorkManager.getInstance(context).enqueueUniqueWork(ONCE, ExistingWorkPolicy.KEEP, work)
            val periodic = PeriodicWorkRequestBuilder<DriveSyncWorker>(6, TimeUnit.HOURS).setConstraints(constraints)
                .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS).build()
            WorkManager.getInstance(context).enqueueUniquePeriodicWork(PERIODIC, ExistingPeriodicWorkPolicy.KEEP, periodic)
        }
        fun cancel(context: Context) {
            WorkManager.getInstance(context).cancelUniqueWork(ONCE)
            WorkManager.getInstance(context).cancelUniqueWork(PERIODIC)
        }
    }
}
