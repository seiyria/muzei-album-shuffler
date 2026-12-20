package app.albumshuffle

import android.content.ContentUris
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

    // Muzei holds the photo on screen plus one queued behind it, for its own next button and
    // double-tap. Muzei downloads a photo as soon as it's added, so the queued one is ready.

    /** Moves on to the queued photo, which Muzei has already downloaded. No network access. */
    fun next() = synchronized(LOCK) {
        val rows = rows()
        if (rows.size < 2 || rows.last().photoId !in store.photoIds()) return@synchronized replace()
        // Removing the photo on screen makes Muzei switch to the queued one, then ask for more.
        rows.dropLast(1).forEach { deleteRow(it.rowId) }
    }

    /** Muzei asks for more once it shows the last photo: queue one more behind it. */
    fun queueNext() = synchronized(LOCK) {
        val rows = rows()
        val last = rows.lastOrNull()
        if (last == null || last.photoId !in store.photoIds()) return@synchronized replace()
        rows.dropLast(1).forEach { deleteRow(it.rowId) }
        pick(exclude = setOf(last.photoId), shown = last.photoId)?.let { client.addArtwork(toArtwork(it)) }
    }

    /** Queues a photo if none is, e.g. after an update, without changing the one on screen. */
    fun ensureArtwork() = synchronized(LOCK) {
        if (rows().size < 2) queueNext()
    }

    /** Replaces everything with a new photo. Muzei then asks for one to queue behind it. */
    private fun replace() {
        val rows = rows()
        val photo = pick(exclude = rows.mapTo(HashSet()) { it.photoId }, rows.lastOrNull()?.photoId) ?: return
        client.setArtwork(toArtwork(photo))
    }

    private fun pick(exclude: Set<String>, shown: String?): Photo? {
        val pick = pickNext(store.photoIds(), store.seenAt(), exclude) ?: return null
        if (pick.newCycle) store.clearSeen(except = shown)
        return store.photo(pick.photoId)
    }

    private fun deleteRow(id: Long) {
        context.contentResolver.delete(ContentUris.withAppendedId(client.contentUri, id), null, null)
    }

    /** Starts over in a new order, and moves on from the photo on screen. */
    fun reshuffle() = synchronized(LOCK) {
        store.clearSeen()
        replace()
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
