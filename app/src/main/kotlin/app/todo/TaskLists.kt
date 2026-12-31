package app.todo

import java.time.LocalDateTime

enum class Place { CURRENT, UPCOMING, FINISHED }

/** How long a block without due tasks stays in the current tasks. */
private const val EMPTY_BLOCK_MINUTES = 30L

/**
 * The lists of the current tasks. They are made when the screen is loaded. After that only what the user adds or deletes
 * changes them: a task that is ticked, becomes due or is missed stays where it is, so that nothing moves under a finger.
 */
class TaskLists {
    private var loadedAt = LocalDateTime.MIN
    private val places = linkedMapOf<Long, Place>()
    private val shownBlocks = mutableMapOf<Long, Boolean>()

    /** Threads that the user added after [loadedAt], whose tasks are to show at once. */
    val added = mutableSetOf<Long>()

    fun arrange(items: List<Item>, loadedAt: LocalDateTime, now: LocalDateTime): Map<Place, List<Item>> {
        val loads = loadedAt != this.loadedAt
        if (loads) {
            this.loadedAt = loadedAt
            places.clear()
            shownBlocks.clear()
            added.clear()
        }
        for (item in items.sortedByDescending { it.task.finalAt ?: LocalDateTime.MIN }) {
            if (item.task.id !in places && item.task.state != State.MISSED && (loads || item.thread?.id in added))
                places[item.task.id] = if (item.done) Place.FINISHED else if (item.due > now) Place.UPCOMING else Place.CURRENT
        }
        val order = places.keys.withIndex().associate { it.value to it.index }
        val shown = items.filter { it.deletedAt == null || it.deletedAt < loadedAt }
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
