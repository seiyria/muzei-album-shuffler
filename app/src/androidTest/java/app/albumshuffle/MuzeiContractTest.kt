package app.albumshuffle

import android.content.ContentUris
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Makes the same provider calls Muzei does. Pass a real album with `-e albumUrl <link>`. */
@RunWith(AndroidJUnit4::class)
class MuzeiContractTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val art = Uri.parse("content://${AlbumFeed.AUTHORITY}")
    private val store = PhotoStore.get(context)
    private val feed = AlbumFeed(context)

    private fun requestLoad() =
        context.contentResolver.call(art, "com.google.android.apps.muzei.api.REQUEST_LOAD", null, null)

    private fun open(row: FeedRow) {
        val bytes = context.contentResolver.openInputStream(ContentUris.withAppendedId(art, row.rowId))!!
            .use { it.readBytes() }
        assertNotNull(BitmapFactory.decodeByteArray(bytes, 0, bytes.size))
    }

    @Test
    fun servesAndShufflesARealAlbum() {
        val link = InstrumentationRegistry.getArguments().getString("albumUrl")
        assumeTrue(link != null)
        feed.sync(link!!)
        feed.reshuffle()
        assertTrue(store.photoIds().size > 50)
        assertEquals(25, feed.rows().size)

        // Work through the first window, opening a few for real.
        val first = feed.rows()
        first.take(3).forEach(::open)
        assertEquals(first.take(3).map { it.photoId }.toSet(), store.seenAt().keys)
        first.drop(3).forEach { store.markSeen(it.photoId) }
        requestLoad()
        val second = feed.rows().filter { it.rowId > first.last().rowId }
        assertEquals(25, second.size)
        assertTrue(second.none { row -> first.any { it.photoId == row.photoId } })

        // A dead URL is repaired by syncing again.
        val broken = second.first()
        val deadUrl = "https://lh3.googleusercontent.com/pw/broken"
        store.lastRepair = 0
        store.writableDatabase.execSQL(
            "UPDATE photos SET url = ? WHERE id = ?", arrayOf(deadUrl, broken.photoId)
        )
        open(broken)
        assertTrue(store.photo(broken.photoId)!!.url != deadUrl)

        // Shuffling replaces the whole queue and forgets what was seen.
        val before = feed.rows()
        feed.reshuffle()
        assertEquals(25, feed.rows().size)
        assertTrue(feed.rows().first().rowId > before.last().rowId)
        assertTrue(store.seenAt().isEmpty())
    }
}
