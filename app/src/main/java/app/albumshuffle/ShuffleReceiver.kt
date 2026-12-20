package app.albumshuffle

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import kotlin.concurrent.thread

/** Runs the Next photo and Shuffle actions shown in Muzei. These ignore the Wi-Fi setting. */
class ShuffleReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val pending = goAsync()
        thread {
            try {
                val feed = AlbumFeed(context.applicationContext)
                if (intent.action == SHUFFLE) feed.reshuffle() else feed.next()
            } finally {
                pending.finish()
            }
        }
    }

    companion object {
        const val NEXT = "app.albumshuffle.NEXT"
        const val SHUFFLE = "app.albumshuffle.SHUFFLE"
    }
}
