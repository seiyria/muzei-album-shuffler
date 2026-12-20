package app.albumshuffle

import android.content.Context
import android.net.Uri
import android.provider.BaseColumns
import com.google.android.apps.muzei.api.provider.Artwork
import com.google.android.apps.muzei.api.provider.ProviderContract
import java.text.DateFormat
import java.util.Date

/** Connects the cached album to the rows Muzei reads. */
class AlbumFeed(private val context: Context) {
    private val store = PhotoStore.get(context)
    private val client = ProviderContract.getProviderClient(context, AUTHORITY)

    /** Downloads the photo list. The cache is untouched if this throws. */
    fun sync(link: String, http: Http = UrlHttp) {
        val album = AlbumFetcher(http).fetch(link)
        if (album.photos.isEmpty()) throw AlbumException("That album has no photos.")
        synchronized(LOCK) { store.save(link, album) }
    }

    /**
     * Replaces the photo on screen with the next one. No network access: Muzei downloads it.
     * Muzei is only ever given this one photo, so it changes only when this is called.
     */
    fun next() = synchronized(LOCK) {
        val current = rows().lastOrNull()?.photoId
        val pick = pickNext(store.photoIds(), store.seenAt(), current) ?: return@synchronized
        if (pick.newCycle) store.clearSeen(except = current)
        store.photo(pick.photoId)?.let { client.setArtwork(toArtwork(it)) }
    }

    /** Makes sure Muzei has a photo from the album, keeping the one on screen if it still is. */
    fun ensureArtwork() = synchronized(LOCK) {
        val rows = rows()
        if (rows.size != 1 || rows.single().photoId !in store.photoIds()) next()
    }

    /** Starts over in a new order, and moves on from the photo on screen. */
    fun reshuffle() = synchronized(LOCK) {
        store.clearSeen()
        next()
    }

    fun rows(): List<FeedRow> = context.contentResolver.query(
        client.contentUri,
        arrayOf(BaseColumns._ID, ProviderContract.Artwork.METADATA),
        null, null, BaseColumns._ID
    )?.use { c ->
        buildList { while (c.moveToNext()) add(FeedRow(c.getLong(0), c.getString(1).orEmpty())) }
    }.orEmpty()

    // There is deliberately no token: Muzei would update the old row instead of switching to a new one.
    private fun toArtwork(photo: Photo) = Artwork(
        title = store.title,
        byline = if (photo.takenAt > 0) DateFormat.getDateInstance().format(Date(photo.takenAt)) else null,
        persistentUri = Uri.parse(photo.url), // Marks the file as a re-downloadable cache entry
        webUri = store.webUrl(photo.id)?.let(Uri::parse),
        metadata = photo.id,
    )

    companion object {
        const val AUTHORITY = "app.albumshuffle.art"
        private val LOCK = Any()
    }
}
