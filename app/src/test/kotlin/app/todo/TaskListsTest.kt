package app.todo

import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import org.junit.Assert.assertEquals
import org.junit.Test

class TaskListsTest {
    private val lists = TaskLists()
    private val ten = LocalDateTime.parse("2026-01-05T10:00")
    private fun item(id: Long, hour: Int, state: State = State.ACTIVE, finalAt: LocalDateTime? = null, deletedAt: LocalDateTime? = null) =
        Item(Task(id, "", LocalDate.parse("2026-01-05"), LocalTime.of(hour, 0), state, "", ten, finalAt, true), null, null, deletedAt)
    private fun done(id: Long, hour: Int, finalAt: LocalDateTime, deletedAt: LocalDateTime? = null) = item(id, hour, State.DONE, finalAt, deletedAt)
    private fun arrange(loadedAt: LocalDateTime, now: LocalDateTime, vararg items: Item) =
        lists.arrange(items.toList(), emptyList(), loadedAt, now).values.map { list -> list.map { it.task.id } }

    @Test fun ticksMoveNothingUntilTheNextLoad() {
        val (a, b) = listOf(ten.minusHours(2), ten.minusHours(1))
        assertEquals(listOf(listOf(1L, 2L), listOf(3L), listOf(5L, 4L)), arrange(ten, ten, item(1, 8), item(2, 9), item(3, 12), done(4, 7, a), done(5, 7, b)))
        // One ticked in each list, and the later of the finished ones unticked, then ticked again
        val later = ten.plusMinutes(1)
        assertEquals(listOf(listOf(1L, 2L), listOf(3L), listOf(5L, 4L)), arrange(ten, later, done(1, 8, later), item(2, 9), done(3, 12, later), done(4, 7, a), item(5, 7)))
        val items = arrayOf(done(1, 8, later), item(2, 9), done(3, 12, later), done(4, 7, later.plusMinutes(1)), item(5, 7))
        assertEquals(listOf(listOf(1L, 2L), listOf(3L), listOf(5L, 4L)), arrange(ten, later, *items))
        assertEquals(listOf(listOf(5L, 2L), listOf(), listOf(4L, 1L, 3L)), arrange(later, later, *items))
    }

    @Test fun onlyWhatTheUserAddsOrDeletesShowsAtOnce() {
        arrange(ten, ten, item(1, 8), item(2, 11), done(3, 7, ten.minusHours(1)))
        // 2 is due and replaced 1; 4 was generated.
        val eleven = ten.plusHours(1)
        val items = arrayOf(item(1, 8, State.MISSED, eleven), item(2, 11), done(3, 7, ten.minusHours(1)), item(4, 15))
        assertEquals(listOf(listOf(1L), listOf(2L), listOf(3L)), arrange(ten, eleven, *items))
        lists.added += 9
        val new = item(5, 11).copy(thread = TaskThread(9, "", schedule = FullSchedule(onceAt(eleven))))
        assertEquals(listOf(listOf(1L, 5L), listOf(2L), listOf(3L)), arrange(ten, eleven, *items, new))
        val deleted = done(3, 7, ten.minusHours(1), deletedAt = eleven)
        assertEquals(listOf(listOf(1L), listOf(2L), listOf<Long>()), arrange(ten, eleven, items[0], items[1], deleted))
        assertEquals(listOf(listOf(2L), listOf(4L), listOf(3L)), arrange(eleven.plusMinutes(1), eleven, items[0], items[1], deleted, items[3]))
    }

    @Test fun emptiedAndNewBlocksStayUntilTheNextLoad() {
        fun block(id: Long) = Block(id, "", onceAt(ten))
        fun shown(loadedAt: LocalDateTime, vararg blocks: Long, item: Item? = null): Set<Long> {
            lists.arrange(listOfNotNull(item), blocks.toList(), loadedAt, ten)
            return lists.shownBlocks
        }
        assertEquals(setOf(1L), shown(ten, 1, 2, item = item(1, 8).copy(block = block(1))))
        assertEquals(setOf(1L, 3L), shown(ten, 1, 2, 3)) // the task was deleted and 3 was added
        assertEquals(emptySet<Long>(), shown(ten.plusMinutes(1), 1, 2, 3))
    }
}
