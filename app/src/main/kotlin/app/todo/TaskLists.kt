package app.todo

import java.time.LocalDateTime

enum class Place { CURRENT, UPCOMING, FINISHED }

/** How long a block without due tasks stays in the current tasks. */
private const val EMPTY_BLOCK_MINUTES = 30L

/**
 * The lists of the current tasks. Ticks do not move a task to another one and blocks do not go away until the app is
 * loaded again, so that nothing moves under a finger.
 */
class TaskLists {
    private var loadedAt = LocalDateTime.MIN
    private val places = linkedMapOf<Long, Place>()
    private val shownBlocks = mutableMapOf<Long, Boolean>()

    /** What was deleted after [loadedAt] is gone at once. */
    fun arrange(items: List<Item>, loadedAt: LocalDateTime, now: LocalDateTime): Map<Place, List<Item>> {
        if (loadedAt != this.loadedAt) {
            this.loadedAt = loadedAt
            places.clear()
            shownBlocks.clear()
        }
        val shown = items.filter { it.task.state != State.MISSED && (it.deletedAt == null || it.deletedAt < loadedAt) }
        for (item in shown.sortedByDescending { it.task.finalAt ?: LocalDateTime.MIN }) {
            val new = if (item.done) Place.FINISHED else if (item.due > now) Place.UPCOMING else Place.CURRENT
            val old = places[item.task.id]
            // Becoming due does move it.
            if (old == null || old != Place.FINISHED && new != Place.FINISHED) places[item.task.id] = new
        }
        val order = places.keys.withIndex().associate { it.value to it.index }
        return Place.entries.associateWith { place ->
            val list = shown.filter { places[it.task.id] == place }
            if (place == Place.FINISHED) list.sortedBy { order[it.task.id] } else list.sortedBy { it.due }
        }
    }

    /** Whether to show [block] in the current tasks. Call after [arrange]. */
    fun shows(block: Block, hasTasks: Boolean): Boolean {
        val shown = hasTasks || shownBlocks[block.id] ?: (block.emptySince == null || block.emptySince >= loadedAt.minusMinutes(EMPTY_BLOCK_MINUTES))
        shownBlocks[block.id] = shown
        return shown
    }
}
