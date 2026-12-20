package app.albumshuffle

import kotlin.random.Random

/** An artwork row currently in Muzei's provider table. */
data class FeedRow(val rowId: Long, val photoId: String)

/** @property newCycle every photo has been seen, so the seen marks should be cleared. */
data class Pick(val photoId: String, val newCycle: Boolean)

/**
 * Chooses the next photo to show. Photos are drawn at random from those not yet seen, so nothing
 * repeats until all have been. Photos Muzei already holds are never picked, so the one on screen
 * sits out the start of the next cycle.
 *
 * @param seenAt photo ID to the time it was first opened in this cycle
 * @param exclude the photos Muzei holds now
 * @return null when there is nothing else to show
 */
fun pickNext(
    photoIds: Set<String>,
    seenAt: Map<String, Long>,
    exclude: Set<String>,
    random: Random = Random,
): Pick? {
    val others = photoIds - exclude
    val unseen = others - seenAt.keys
    if (unseen.isNotEmpty()) return Pick(unseen.random(random), newCycle = false)
    return others.randomOrNull(random)?.let { Pick(it, newCycle = true) }
}
