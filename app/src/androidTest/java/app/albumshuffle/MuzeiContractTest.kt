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
        assertEquals(1, feed.rows().size)

        // Muzei running out keeps the photo on screen; the timer moves on.
        val first = feed.rows().single()
        open(first)
        assertEquals(setOf(first.photoId), store.seenAt().keys)
        requestLoad()
        assertEquals(listOf(first), feed.rows())
        feed.next()
        val second = feed.rows().single()
        assertTrue(second.photoId != first.photoId)

        // A dead URL is repaired by syncing again.
        val deadUrl = "https://lh3.googleusercontent.com/pw/broken"
        store.lastRepair = 0
        store.writableDatabase.execSQL(
            "UPDATE photos SET url = ? WHERE id = ?", arrayOf(deadUrl, second.photoId)
        )
        open(second)
        assertTrue(store.photo(second.photoId)!!.url != deadUrl)

        // Shuffling moves on and forgets what was seen.
        feed.reshuffle()
        assertTrue(feed.rows().single().rowId > second.rowId)
        assertTrue(store.seenAt().isEmpty())
    }
}
