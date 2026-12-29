package app.todo

import java.time.LocalDate
import java.time.LocalTime
import java.time.MonthDay
import org.junit.Assert.assertEquals
import org.junit.Test

class ScheduleDraftTest {
    private val nine = listOf(LocalTime.of(9, 0))
    private fun d(s: String) = LocalDate.parse(s)
    private val third = Schedule(nine, d("2026-01-10"), Repeat.DAYS, 3)

    /** Leaving the window saves the draft, so one that was not touched must not change anything. */
    @Test fun untouchedDraftIsTheSameSchedule() {
        val dates = mapOf(d("2026-01-10") to nine, d("2026-01-12") to listOf(LocalTime.NOON))
        for (schedule in listOf(
            Schedule(nine, d("2026-01-10")), onDates(dates), onDates(dates.mapValues { nine }), third,
            Schedule(nine, d("2026-01-10"), Repeat.WEEKDAYS, 0b101), Schedule(nine, d("2026-01-10"), Repeat.MONTHDAYS, 1L shl LAST_DAY_BIT),
            Schedule(nine, d("2026-01-10"), Repeat.MONTHS, 2, monthDays = 0b11), Schedule(nine, d("2026-01-10"), Repeat.YEARDAYS, yearDays = setOf(MonthDay.of(2, 29))),
            together(listOf(third, third.copy(start = d("2026-01-11"), times = listOf(LocalTime.NOON)))),
        )) assertEquals(schedule, ScheduleDraft(schedule).result)
    }

    @Test fun removingTheFirstPartKeepsTheDaysOfTheOthers() {
        val draft = ScheduleDraft(together(listOf(third, third.copy(start = d("2026-01-12")), third.copy(start = d("2026-01-11")))))
        draft.parts = draft.parts.drop(1)
        // The one of the 11th now begins on its next day, as none may begin before the first part.
        assertEquals(listOf(d("2026-01-12"), d("2026-01-14")), draft.result.parts.map { it.start })
        draft.startOn(d("2026-01-13"))
        assertEquals(listOf(d("2026-01-13"), d("2026-01-15")), draft.result.parts.map { it.start })
    }

    @Test fun flexibleTimingCanBeTurnedOffAndOnAgain() {
        val both = together(listOf(third, third.copy(start = d("2026-01-11"))))
        val draft = ScheduleDraft(both)
        draft.makeFlexible(false)
        assertEquals(third, draft.result)
        draft.makeFlexible(true)
        assertEquals(both, draft.result)
        draft.number = "" // while typing
        assertEquals(1L, draft.result.parts.first().every)
    }
}
