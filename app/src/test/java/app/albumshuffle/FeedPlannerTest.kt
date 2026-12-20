package app.albumshuffle

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

class FeedPlannerTest {
    /** Stands in for Muzei and the two databases. */
    private class Sim(size: Int) {
        val random = Random(1)
        var photos = (1..size).map { "p$it" }.toSet()
        var rows = listOf<FeedRow>()
        val seenAt = mutableMapOf<String, Long>()
        var clock = 1L
        var nextId = 1L
        var maxLoaded = 0L

        fun refill() {
            val plan = planFeed(rows, photos, seenAt, random = random)
            if (plan.newCycle) {
                val last = seenAt.maxByOrNull { it.value }!!.key
                seenAt.keys.retainAll { it == last }
            }
            rows = rows + plan.addPhotos.map { FeedRow(nextId++, it) }
            rows = rows.filter { it.rowId !in plan.deleteRows }
            assertEquals("duplicate rows", rows.size, rows.map { it.photoId }.toSet().size)
            assertTrue("window too big: ${rows.size}", rows.size <= 51)
        }

        fun show(row: FeedRow): String {
            seenAt.putIfAbsent(row.photoId, ++clock)
            maxLoaded = maxOf(maxLoaded, row.rowId)
            return row.photoId
        }

        /** Muzei's default order: new rows by ID, asking for more after the last one. */
        fun next(fails: (String) -> Boolean = { false }): String? {
            val fresh = rows.filter { it.rowId > maxLoaded }
            val row = fresh.firstOrNull { !fails(it.photoId) }
            val shown = row?.let(::show)
            if (row == null || row == fresh.last()) refill()
            return shown
        }

        /** Muzei's random order: any row not shown recently, asking for more every time. */
        fun nextRandom(): String {
            refill()
            val (recent, other) = rows.partition { it.photoId in seenAt }
            return show(other.ifEmpty { recent }.random(random))
        }
    }

    @Test
    fun showsEveryPhotoOnceBeforeRepeating() {
        for (size in listOf(2, 3, 24, 25, 26, 60, 3455)) {
            val sim = Sim(size).apply { refill() }
            val first = List(size) { sim.next()!! }
            assertEquals("size $size", sim.photos, first.toSet())
            // The photo on screen sits out the start of the next cycle.
            val second = List(size - 1) { sim.next()!! }
            assertEquals("size $size", sim.photos - first.last(), second.toSet())
            if (size > 20) assertNotEquals(first.take(size - 1), second)
        }
    }

    @Test
    fun noRepeatsInRandomOrderEither() {
        val sim = Sim(200)
        assertEquals(sim.photos, List(200) { sim.nextRandom() }.toSet())
    }

    @Test
    fun skippedPhotosComeBack() {
        val sim = Sim(60).apply { refill() }
        val failing = sim.rows.take(10).map { it.photoId }.toSet()
        val shown = mutableSetOf<String>()
        repeat(15) { sim.next { it in failing }?.let(shown::add) }
        assertTrue(shown.none { it in failing })
        repeat(45) { sim.next()?.let(shown::add) }
        assertEquals(sim.photos, shown)
    }

    @Test
    fun recoversWhenEverythingFails() {
        val sim = Sim(60).apply { refill() }
        repeat(5) { sim.next { true } }
        assertEquals(25, sim.rows.size)
        assertNotNull(sim.next())
    }

    @Test
    fun followsAlbumChanges() {
        val sim = Sim(60).apply { refill() }
        repeat(5) { sim.next() }
        val removed = sim.rows.last().photoId
        sim.photos = sim.photos - removed + "new"
        sim.refill()
        assertFalse(sim.rows.any { it.photoId == removed })
        assertTrue("new" in List(55) { sim.next() })
    }

    @Test
    fun handlesTinyAlbums() {
        assertEquals(FeedPlan(), planFeed(emptyList(), emptySet(), emptyMap()))
        val sim = Sim(1).apply { refill() }
        assertEquals("p1", sim.next())
        assertEquals(1, sim.rows.size)
        assertFalse(planFeed(sim.rows, sim.photos, sim.seenAt).newCycle)
    }
}
