package app.todo

import java.time.LocalDateTime

enum class Place { CURRENT, UPCOMING, FINISHED }

/**
 * The lists of the current tasks. They are made when the screen is loaded. After that only what the user adds or deletes
 * changes them: a task that is ticked, becomes due or is missed stays where it is, so that nothing moves under a finger.
 */
class TaskLists {
    private var loadedAt = LocalDateTime.MIN
    private val places = linkedMapOf<Long, Place>()
    private var blocksAtLoad = emptySet<Long>()

    /** Those with current tasks when the screen was loaded, even if they are gone now, and those that got one or were added since. */
    var shownBlocks = emptySet<Long>()
        private set

    /** Threads that the user added after [loadedAt], whose tasks are to show at once. */
    val added = mutableSetOf<Long>()

    fun arrange(items: List<Item>, blocks: Collection<Long>, loadedAt: LocalDateTime, now: LocalDateTime): Map<Place, List<Item>> {
        val loads = loadedAt != this.loadedAt
        if (loads) {
            this.loadedAt = loadedAt
            places.clear()
            blocksAtLoad = blocks.toSet()
            shownBlocks = emptySet()
            added.clear()
        }
        for (item in items.sortedByDescending { it.task.finalAt ?: LocalDateTime.MIN }) {
            if (item.task.id !in places && item.task.state != State.MISSED && (loads || item.thread?.id in added))
                places[item.task.id] = if (item.done) Place.FINISHED else if (item.due > now) Place.UPCOMING else Place.CURRENT
        }
        val order = places.keys.withIndex().associate { it.value to it.index }
        val shown = items.filter { it.deletedAt == null || it.deletedAt < loadedAt }
        shownBlocks = shownBlocks + (blocks - blocksAtLoad) + shown.filter { places[it.task.id] == Place.CURRENT }.mapNotNull { it.block?.id }
        return Place.entries.associateWith { place ->
            val list = shown.filter { places[it.task.id] == place }
            if (place == Place.FINISHED) list.sortedBy { order[it.task.id] } else list.sortedBy { it.due }
        }
    }
}
