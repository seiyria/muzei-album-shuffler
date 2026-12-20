package app.albumshuffle

import android.content.Context
import androidx.work.Data
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequest
import androidx.work.PeriodicWorkRequest
import androidx.work.WorkManager
import androidx.work.Worker
import androidx.work.WorkerParameters
import java.io.IOException
import java.util.concurrent.TimeUnit

class SyncWorker(context: Context, params: WorkerParameters) : Worker(context, params) {

    override fun doWork(): Result {
        val requested = inputData.getString(LINK)
        val link = requested ?: PhotoStore.get(applicationContext).link ?: return Result.success()
        return try {
            val feed = AlbumFeed(applicationContext)
            feed.sync(link)
            feed.ensureArtwork()
            ensureScheduled(applicationContext)
            Result.success()
        } catch (e: AlbumException) {
            failure(e.message)
        } catch (e: IOException) {
            // The user is waiting on a sync they asked for, so report it instead of retrying.
            if (requested == null && runAttemptCount < 3) Result.retry()
            else failure(applicationContext.getString(R.string.network_error, e.message))
        }
    }

    private fun failure(message: String?) =
        Result.failure(Data.Builder().putString(ERROR, message).build())

    companion object {
        const val SYNC_NOW = "sync-now"
        const val ERROR = "error"
        private const val LINK = "link"
        private const val DAILY = "sync-daily"

        fun syncNow(context: Context, link: String) {
            val request = OneTimeWorkRequest.Builder(SyncWorker::class.java)
                .setInputData(Data.Builder().putString(LINK, link).build())
                .build()
            WorkManager.getInstance(context).enqueueUniqueWork(SYNC_NOW, ExistingWorkPolicy.REPLACE, request)
        }

        /** Schedules the daily sync and the photo timer. */
        fun ensureScheduled(context: Context, update: Boolean = false) {
            val request = PeriodicWorkRequest.Builder(SyncWorker::class.java, 1, TimeUnit.DAYS)
                .setInitialDelay(1, TimeUnit.DAYS)
                .setConstraints(ShuffleWorker.networkConstraints(context))
                .build()
            WorkManager.getInstance(context).enqueueUniquePeriodicWork(
                DAILY, if (update) ExistingPeriodicWorkPolicy.UPDATE else ExistingPeriodicWorkPolicy.KEEP, request
            )
            ShuffleWorker.schedule(context, update)
        }
    }
}
