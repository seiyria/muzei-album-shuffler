package app.albumshuffle

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import kotlin.concurrent.thread

/** Runs the Shuffle action shown in Muzei. */
class ShuffleReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val pending = goAsync()
        thread {
            try {
                AlbumFeed(context.applicationContext).reshuffle()
            } finally {
                pending.finish()
            }
        }
    }
}
