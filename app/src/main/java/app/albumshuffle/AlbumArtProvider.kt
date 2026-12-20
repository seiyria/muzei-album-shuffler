package app.albumshuffle

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.hardware.display.DisplayManager
import android.net.Uri
import android.util.DisplayMetrics
import android.view.Display
import androidx.core.app.RemoteActionCompat
import androidx.core.graphics.drawable.IconCompat
import com.google.android.apps.muzei.api.provider.Artwork
import com.google.android.apps.muzei.api.provider.MuzeiArtProvider
import java.io.IOException
import java.io.InputStream
import kotlin.math.ceil

class AlbumArtProvider : MuzeiArtProvider() {

    override fun onLoadRequested(initial: Boolean) {
        val context = context ?: return
        if (PhotoStore.get(context).link == null) return
        // Muzei asks when its own timer runs out of photos, but the photo only changes on ours.
        AlbumFeed(context).ensureArtwork()
        SyncWorker.ensureScheduled(context)
    }

    override fun getDescription(): String {
        val context = context ?: return super.getDescription()
        val store = PhotoStore.get(context)
        if (store.link == null) return super.getDescription()
        val count = store.photoIds().size
        return context.resources.getQuantityString(R.plurals.provider_status, count, store.title, count)
    }

    override fun openFile(artwork: Artwork): InputStream {
        val context = context ?: throw IOException("Provider isn't ready")
        val store = PhotoStore.get(context)
        val id = artwork.metadata.orEmpty()
        // Muzei drops the artwork on anything other than an IOException.
        val photo = store.photo(id) ?: throw IllegalStateException("No longer in the album")
        val stream = try {
            UrlHttp.openImage(sizedUrl(context, photo))
        } catch (e: HttpStatusException) {
            if (e.code !in EXPIRED) throw e
            try {
                val fresh = refreshedPhoto(context, store, photo) ?: throw e
                UrlHttp.openImage(sizedUrl(context, fresh))
            } catch (again: HttpStatusException) {
                if (again.code in EXPIRED && store.addFailure(id) >= MAX_FAILURES) {
                    store.skip(id)
                    throw IllegalStateException("Photo can't be downloaded", again)
                }
                throw again
            }
        }
        store.markSeen(id)
        return stream
    }

    override fun onInvalidArtwork(artwork: Artwork) {
        context?.let { PhotoStore.get(it).skip(artwork.metadata.orEmpty()) }
        super.onInvalidArtwork(artwork)
    }

    override fun getCommandActions(artwork: Artwork): List<RemoteActionCompat> {
        val context = context ?: return emptyList()
        fun action(icon: Int, label: Int, intent: PendingIntent) = context.getString(label).let {
            RemoteActionCompat(IconCompat.createWithResource(context, icon), it, it, intent)
        }
        fun shuffle(action: String) = PendingIntent.getBroadcast(
            context, 0, Intent(action, null, context, ShuffleReceiver::class.java), PendingIntent.FLAG_IMMUTABLE
        )
        return listOfNotNull(
            action(R.drawable.ic_next, R.string.next_photo, shuffle(ShuffleReceiver.NEXT)),
            action(R.drawable.ic_shuffle, R.string.shuffle, shuffle(ShuffleReceiver.SHUFFLE)),
            getArtworkInfo(artwork)?.let { action(R.drawable.ic_open_photo, R.string.open_photo, it) },
            artwork.webUri?.let { page ->
                val copy = Intent(Intent.ACTION_VIEW, page, context, CopyLinkReceiver::class.java)
                action(
                    R.drawable.ic_copy_link, R.string.copy_link,
                    PendingIntent.getBroadcast(context, 0, copy, PendingIntent.FLAG_IMMUTABLE)
                )
            },
        )
    }

    /**
     * Opens the photo's own page, where the album's owner can remove it. This has to be a browser:
     * the Google Photos app takes over these links but only opens the album, not the photo.
     */
    override fun getArtworkInfo(artwork: Artwork): PendingIntent? {
        val context = context ?: return null
        val page = artwork.webUri ?: return null
        // Only browsers claim a web address without a host.
        val anyPage = Intent(Intent.ACTION_VIEW, Uri.parse("https:")).addCategory(Intent.CATEGORY_BROWSABLE)
        val packages = context.packageManager
        val default = packages.resolveActivity(anyPage, PackageManager.MATCH_DEFAULT_ONLY)
        val browsers = packages.queryIntentActivities(anyPage, 0).map { it.activityInfo.packageName }
        // With no default set, Android resolves to its own chooser, which isn't in the list.
        val browser = default?.activityInfo?.packageName?.takeIf { it in browsers } ?: browsers.firstOrNull()
        val intent = Intent(Intent.ACTION_VIEW, page).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK).setPackage(browser)
        return PendingIntent.getActivity(context, 0, intent, PendingIntent.FLAG_IMMUTABLE)
    }

    /** Image URLs aren't guaranteed to last, so re-read the album, but not for every failure. */
    private fun refreshedPhoto(context: Context, store: PhotoStore, photo: Photo): Photo? {
        synchronized(REPAIR_LOCK) {
            val now = System.currentTimeMillis()
            if (now - store.lastRepair > REPAIR_INTERVAL_MS) {
                store.lastRepair = now
                try {
                    AlbumFeed(context).sync(store.link ?: return null)
                } catch (e: AlbumException) {
                    throw IOException(e)
                }
            }
        }
        return store.photo(photo.id)?.takeIf { it.url != photo.url }
    }

    /** Asks for just enough pixels to cover the screen, and never upscales. */
    private fun sizedUrl(context: Context, photo: Photo): String {
        val screen = DisplayMetrics()
        @Suppress("DEPRECATION")
        context.getSystemService(DisplayManager::class.java)
            .getDisplay(Display.DEFAULT_DISPLAY).getRealMetrics(screen)
        return photo.url + coverSize(photo, screen.widthPixels, screen.heightPixels)
    }

    companion object {
        private val EXPIRED = setOf(400, 403, 404, 410)
        private const val MAX_FAILURES = 3
        private const val REPAIR_INTERVAL_MS = 60 * 60 * 1000L
        private val REPAIR_LOCK = Any()
    }
}

fun coverSize(photo: Photo, screenWidth: Int, screenHeight: Int): String {
    if (photo.width <= 0 || photo.height <= 0) return "=s0" // Original size
    val scale = maxOf(
        screenWidth.toDouble() / photo.width, screenHeight.toDouble() / photo.height
    ).coerceAtMost(1.0)
    return "=w${ceil(photo.width * scale).toInt()}-h${ceil(photo.height * scale).toInt()}"
}
