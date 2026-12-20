package app.albumshuffle

import kotlin.random.Random

/** An artwork row currently in Muzei's provider table. Muzei walks new rows in [rowId] order. */
data class FeedRow(val rowId: Long, val photoId: String)

/** @property newCycle every photo has been seen, so the seen marks should be cleared. */
data class FeedPlan(
    val deleteRows: List<Long> = emptyList(),
    val addPhotos: List<String> = emptyList(),
    val newCycle: Boolean = false,
)

/**
 * Decides what to hand Muzei next. Only a small window is queued at a time, because Muzei tries
 * every queued row in turn when downloads fail, which would be thousands of attempts offline.
 *
 * Photos are drawn at random from those not yet seen, so nothing repeats until all have been.
 *
 * @param seenAt photo ID to the time it was first opened in this cycle
 */
fun planFeed(
    rows: List<FeedRow>,
    photoIds: Set<String>,
    seenAt: Map<String, Long>,
    window: Int = 25,
    random: Random = Random,
): FeedPlan {
    val (live, gone) = rows.partition { it.photoId in photoIds }
    if (photoIds.isEmpty()) return FeedPlan(deleteRows = gone.map { it.rowId })

    val (seen, pending) = live.partition { it.photoId in seenAt }
    val target = minOf(window, photoIds.size)
    val pendingIds = pending.map { it.photoId }.toSet()
    val drawn = (photoIds - seenAt.keys - pendingIds).shuffled(random)
        .take((target - pendingIds.size).coerceAtLeast(0))

    if (pending.isEmpty() && drawn.isEmpty()) {
        // Everything has been seen. Keep the latest photo, which is on screen now, and redraw.
        val current = seenAt.filterKeys { it in photoIds }.maxByOrNull { it.value }?.key
        val candidates = photoIds - setOfNotNull(current)
        if (candidates.isEmpty()) {
            return FeedPlan(gone.map { it.rowId }, if (live.isEmpty()) photoIds.toList() else emptyList())
        }
        return FeedPlan(
            deleteRows = rows.filter { it.photoId != current }.map { it.rowId },
            addPhotos = candidates.shuffled(random).take(target),
            newCycle = true,
        )
    }

    // Muzei never goes back to a row it skipped, e.g. because the download failed. Once nothing
    // is left ahead of it, re-add the skipped photos so they get new, higher row IDs.
    val newestSeen = seen.maxOfOrNull { it.rowId } ?: 0L
    val skipped = if (pending.any { it.rowId > newestSeen }) emptyList() else pending

    val oldSeen = seen.sortedByDescending { seenAt.getValue(it.photoId) }.drop(window)
    return FeedPlan(
        deleteRows = (gone + skipped + oldSeen).map { it.rowId },
        addPhotos = (skipped.map { it.photoId } + drawn).shuffled(random),
    )
}
