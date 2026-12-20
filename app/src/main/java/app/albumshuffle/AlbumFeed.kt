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

    /** Tops up Muzei's queue from the cache. No network access. */
    fun refill() = synchronized(LOCK) {
        val seenAt = store.seenAt()
        val plan = planFeed(rows(), store.photoIds(), seenAt)
        if (plan.newCycle) store.clearSeen(except = seenAt.maxByOrNull { it.value }?.key)
        add(plan)
        plan.deleteRows.forEach(::deleteRow)
    }

    /** Starts over in a new order. Removing the photo on screen makes Muzei show another. */
    fun reshuffle() = synchronized(LOCK) {
        store.clearSeen()
        val old = rows()
        // Add first, so Muzei never finds the queue empty.
        add(planFeed(emptyList(), store.photoIds(), emptyMap()))
        old.forEach { deleteRow(it.rowId) }
    }

    fun rows(): List<FeedRow> = context.contentResolver.query(
        client.contentUri,
        arrayOf(BaseColumns._ID, ProviderContract.Artwork.METADATA),
        null, null, BaseColumns._ID
    )?.use { c ->
        buildList { while (c.moveToNext()) add(FeedRow(c.getLong(0), c.getString(1).orEmpty())) }
    }.orEmpty()

    private fun add(plan: FeedPlan) {
        val artwork = plan.addPhotos.mapNotNull { store.photo(it) }.map(::toArtwork)
        if (artwork.isNotEmpty()) client.addArtwork(artwork)
    }

    private fun deleteRow(id: Long) {
        context.contentResolver.delete(ContentUris.withAppendedId(client.contentUri, id), null, null)
    }

    // There is deliberately no token: Muzei would update the old row instead of adding a new one.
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
