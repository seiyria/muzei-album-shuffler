package app.albumshuffle

import android.content.Context
import androidx.work.Constraints
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequest
import androidx.work.WorkManager
import androidx.work.Worker
import androidx.work.WorkerParameters
import java.util.concurrent.TimeUnit

/**
 * Changes the photo on the user's chosen interval. Muzei only ever holds the one photo on screen,
 * so its own timer has nothing to move on to, and only downloads when this runs.
 */
class ShuffleWorker(context: Context, params: WorkerParameters) : Worker(context, params) {

    override fun doWork(): Result {
        if (PhotoStore.get(applicationContext).link != null) AlbumFeed(applicationContext).next()
        return Result.success()
    }

    companion object {
        private const val NAME = "shuffle-timer"

        /** The choices offered in settings, in the order of R.array.intervals. */
        val INTERVALS = listOf(15, 60, 3 * 60, 6 * 60, 24 * 60)

        /** @param update also applies changed settings to a timer that's already running */
        fun schedule(context: Context, update: Boolean = false) {
            val minutes = PhotoStore.get(context).intervalMinutes.toLong()
            val request = PeriodicWorkRequest.Builder(ShuffleWorker::class.java, minutes, TimeUnit.MINUTES)
                .setInitialDelay(minutes, TimeUnit.MINUTES)
                .setConstraints(networkConstraints(context))
                .build()
            WorkManager.getInstance(context).enqueueUniquePeriodicWork(
                NAME, if (update) ExistingPeriodicWorkPolicy.UPDATE else ExistingPeriodicWorkPolicy.KEEP, request
            )
        }

        /** Any connection, or only unmetered ones (Wi-Fi, Ethernet) when the user asked for that. */
        fun networkConstraints(context: Context): Constraints = Constraints.Builder().setRequiredNetworkType(
            if (PhotoStore.get(context).wifiOnly) NetworkType.UNMETERED else NetworkType.CONNECTED
        ).build()
    }
}
