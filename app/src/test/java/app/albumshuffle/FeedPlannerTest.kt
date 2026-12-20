package app.albumshuffle

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

class FeedPlannerTest {
    /** Stands in for Muzei and the photo database. */
    private class Sim(size: Int) {
        val random = Random(1)
        var photos = (1..size).map { "p$it" }.toSet()
        val seenAt = mutableMapOf<String, Long>()
        var current: String? = null
        var clock = 1L

        /** The timer fires, then Muzei opens the new photo unless [fails]. */
        fun next(fails: (String) -> Boolean = { false }): String? {
            val pick = pickNext(photos, seenAt, setOfNotNull(current), random) ?: return null
            if (pick.newCycle) seenAt.keys.retainAll { it == current }
            current = pick.photoId
            if (fails(pick.photoId)) return null
            seenAt.putIfAbsent(pick.photoId, ++clock)
            return pick.photoId
        }
    }

    @Test
    fun showsEveryPhotoOnceBeforeRepeating() {
        for (size in listOf(2, 3, 24, 25, 26, 60, 3455)) {
            val sim = Sim(size)
            val first = List(size) { sim.next()!! }
            assertEquals("size $size", sim.photos, first.toSet())
            // The photo on screen sits out the start of the next cycle.
            val second = List(size - 1) { sim.next()!! }
            assertEquals("size $size", sim.photos - first.last(), second.toSet())
            if (size > 20) assertNotEquals(first.take(size - 1), second)
        }
    }

    @Test
    fun failedPhotosComeBack() {
        val sim = Sim(60)
        repeat(10) { assertNull(sim.next { true }) }
        assertEquals(sim.photos, List(60) { sim.next() }.toSet())
    }

    @Test
    fun followsAlbumChanges() {
        val sim = Sim(60)
        repeat(5) { sim.next() }
        val removed = sim.current!!
        sim.photos = sim.photos - removed + "new"
        assertTrue("new" in List(55) { sim.next() })
        assertTrue(List(200) { sim.next() }.none { it == removed })
    }

    @Test
    fun handlesTinyAlbums() {
        assertNull(pickNext(emptySet(), emptyMap(), emptySet()))
        val sim = Sim(1)
        assertEquals("p1", sim.next())
        assertNull(sim.next()) // Nothing else to show, so the photo stays.
        assertEquals(Pick("p1", newCycle = true), pickNext(setOf("p1"), mapOf("p1" to 2L), emptySet()))
    }
}
