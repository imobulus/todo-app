package app.todo

import org.junit.Assert.assertEquals
import org.junit.Test

class FloatingButtonsTest {
    private val buttons = FloatingButtons()
    private fun shown() = buttons.row to buttons.ticks

    @Test fun actionsWinOverATick() {
        buttons.tick("a", setOf(1))
        buttons.tick("b", setOf(2))
        buttons.show("a", setOf(1))
        assertEquals("a" to listOf(setOf(2L)), shown())
        buttons.untick(setOf(1))
        buttons.tick("a", setOf(1))
        assertEquals("a" to listOf(setOf(2L)), shown())
        buttons.clear()
        assertEquals(null to emptyList<Set<Long>>(), shown())
    }

    @Test fun actionsOfABlockWinOverATickOfAllItsTasks() {
        buttons.tick(null, setOf(1, 2))
        buttons.tick("c", setOf(3))
        buttons.show("block", setOf(1, 2))
        assertEquals("block" to listOf(setOf(3L)), shown())
        // Its checkmark is one of the actions, which make room first.
        buttons.show(null)
        buttons.tick(null, setOf(1, 2))
        assertEquals(null to listOf(setOf(3L), setOf(1L, 2L)), shown())
    }
}
