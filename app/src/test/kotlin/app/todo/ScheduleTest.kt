package app.todo

import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.MonthDay
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ScheduleTest {
    private val evening = LocalTime.of(21, 0)
    private fun d(s: String) = LocalDate.parse(s)
    private fun at(s: String) = LocalDateTime.parse(s)
    private fun task(start: String, repeat: Repeat, every: Long = 1) =
        Schedule(times = listOf(evening), start = d(start), repeat = repeat, every = every)

    @Test fun flexibleTimingIsAllPartsTogether() {
        val morning = LocalTime.of(8, 0)
        val week = together(listOf(task("2026-01-05", Repeat.WEEKDAYS, 0b0011111).copy(times = listOf(morning)), task("2026-01-05", Repeat.WEEKDAYS, 0b1010000)))
        assertEquals(listOf(morning, evening), week.timesOn(d("2026-01-09"))) // Friday is in both
        assertEquals(listOf(evening), week.timesOn(d("2026-01-11")))
        assertEquals(emptyList<LocalTime>(), week.timesOn(d("2026-01-10")))
        assertEquals(d("2026-01-11"), week.nextAfter(d("2026-01-09")))
        assertEquals(d("2026-01-09"), week.lastOn(d("2026-01-10")))

        // Two days out of three
        val days = together(listOf(task("2026-01-10", Repeat.DAYS, 3), task("2026-01-11", Repeat.DAYS, 3)))
        assertEquals(listOf(10, 11, 13, 14, 16), generateSequence(days.nextAfter(d("2026-01-01"))) { days.nextAfter(it) }.take(5).map { it.dayOfMonth }.toList())

        val simple = task("2026-01-05", Repeat.WEEKDAYS, 0b1)
        assertEquals(simple, together(listOf(simple)))

        // The first part, from the 10th on, is next on the 22nd, and the other one on the 20th.
        assertEquals(listOf(d("2026-01-20"), d("2026-01-22")), days.forThread(d("2026-01-20")).parts.map { it.start })
    }

    private fun Schedule.next(day: String, n: Int) = generateSequence(nextAfter(d(day))) { nextAfter(it) }.take(n).joinToString(" ")

    @Test fun daysOfEveryNthMonth() {
        // The 5th and the last day of every second month, begun after the 5th
        val t = task("2025-12-20", Repeat.MONTHS, 2).copy(monthDays = (1L shl 4) or (1L shl LAST_DAY_BIT))
        assertEquals("2025-12-31 2026-02-05 2026-02-28 2026-04-05 2026-04-30", t.next("2025-01-01", 5))
        assertNull(t.lastOn(d("2025-12-30")))
        assertEquals(d("2025-12-31"), t.lastOn(d("2026-02-04")))
        assertEquals(d("2026-02-28"), t.lastOn(d("2026-04-01")))
        assertEquals("2026-04-05", t.next("2026-02-28", 1))
        // A month without the 30th and 31st has its last day once
        val ends = task("2026-01-01", Repeat.MONTHS).copy(monthDays = 3L shl 29)
        assertEquals("2026-01-30 2026-01-31 2026-02-28 2026-03-30", ends.next("2026-01-01", 4))
    }

    @Test fun daysOfYear() {
        val t = task("2026-06-01", Repeat.YEARDAYS).copy(yearDays = setOf(MonthDay.of(2, 29), MonthDay.of(12, 24)))
        assertEquals("2026-12-24 2027-02-28 2027-12-24 2028-02-29", t.next("2026-01-01", 4))
        assertNull(t.lastOn(d("2026-12-23")))
        assertEquals(d("2026-12-24"), t.lastOn(d("2027-02-27")))
        assertEquals(d("2027-02-28"), t.lastOn(d("2027-12-23")))
    }

    @Test fun singleTaskNeverExpires() {
        val t = task("2026-01-10", Repeat.ONCE)
        assertNull(t.current(at("2026-01-10T03:59")))
        assertEquals(d("2026-01-10"), t.current(at("2026-01-10T04:00")))
        assertEquals(d("2026-01-10"), t.current(at("2027-06-01T12:00")))
        assertNull(t.nextAfter(d("2026-01-10")))
    }

    @Test fun dailyTaskExpiresAtNextRepeat() {
        val t = task("2026-01-10", Repeat.DAYS)
        assertEquals(d("2026-01-10"), t.current(at("2026-01-11T00:30")))
        assertEquals(d("2026-01-11"), t.current(at("2026-01-11T04:00")))
    }

    @Test fun timeBeforeDayStartAppearsAtThatTime() {
        val t = task("2026-01-10", Repeat.DAYS)
        assertEquals(d("2026-01-11"), t.copy(times = listOf(LocalTime.of(2, 0), evening)).current(at("2026-01-11T02:00")))
    }

    @Test fun dayRunsFromFourToFour() {
        assertEquals(at("2026-01-10T04:00"), dayStart(at("2026-01-11T03:59")))
        assertEquals(at("2026-01-11T04:00"), dayStart(at("2026-01-11T04:00")))
    }

    @Test fun linkedThreadsBeginWhenTheyAreAdded() {
        val today = d("2026-01-21") // a Wednesday
        fun first(block: Schedule) = block.forThread(today).let { it.lastOn(today) ?: it.nextAfter(today) }
        assertEquals(d("2026-01-26"), first(task("2026-01-05", Repeat.WEEKDAYS, 0b1)))
        assertEquals(d("2026-02-01"), first(task("2026-01-05", Repeat.MONTHDAYS, 0b1)))
        assertEquals(d("2026-02-05"), first(task("2026-01-05", Repeat.MONTHS)))
        assertEquals(d("2026-03-05"), first(task("2026-01-05", Repeat.MONTHS, 2)))
        assertEquals(d("2026-01-23"), first(task("2026-01-05", Repeat.DAYS, 3)))
        assertEquals(today, first(task("2026-01-05", Repeat.DAYS)))
        assertEquals(today, first(task("2026-01-05", Repeat.ONCE)))
        assertEquals(d("2026-01-25"), first(onDates(listOf("2026-01-05", "2026-01-25").associate { d(it) to listOf(evening) })))
        assertEquals(d("2026-02-02"), first(task("2026-02-01", Repeat.WEEKDAYS, 0b1))) // the block begins later

        // The 31st is not lost by beginning in a shorter month.
        assertEquals("2026-02-28 2026-03-31", task("2026-01-31", Repeat.MONTHS).forThread(d("2026-02-10")).next("2026-02-10", 2))
        // One that has begun keeps its open task when only the time changes.
        assertEquals(d("2026-01-19"), task("2026-01-05", Repeat.WEEKDAYS, 0b1).forThread(today, since = d("2026-01-12")).lastOn(today))
    }

    @Test fun sameDaysWhateverTheStart() {
        val today = d("2026-01-20")
        for (block in listOf(task("2026-01-05", Repeat.WEEKDAYS, 0b1), task("2026-01-31", Repeat.MONTHS, 2), task("2026-01-05", Repeat.DAYS, 3)))
            assertEquals(true, block.sameDays(block.forThread(today), today))
        val third = task("2026-01-05", Repeat.DAYS, 3)
        assertEquals(false, third.sameDays(third.copy(start = d("2026-01-06")), today))
        assertEquals(false, third.sameDays(third.copy(start = d("2026-02-04")), today))
        assertEquals(false, task("2026-01-05", Repeat.ONCE).sameDays(task("2026-01-06", Repeat.ONCE), today))
    }

    @Test fun everyThreeDays() {
        val t = task("2026-01-10", Repeat.DAYS, 3)
        assertEquals(d("2026-01-13"), t.lastOn(d("2026-01-15")))
        assertEquals(d("2026-01-16"), t.nextAfter(d("2026-01-13")))
    }

    @Test fun weekdays() {
        val t = task("2026-01-06", Repeat.WEEKDAYS, 0b10001) // Mon and Fri, starting on a Tuesday
        assertNull(t.lastOn(d("2026-01-08")))
        assertEquals(d("2026-01-09"), t.nextAfter(d("2026-01-01")))
        assertEquals(d("2026-01-12"), t.nextAfter(d("2026-01-09")))
        assertEquals(d("2026-01-09"), t.lastOn(d("2026-01-11")))
    }

    @Test fun severalDatesHaveTheirOwnTimes() {
        val t = onDates(mapOf(d("2026-01-10") to listOf(LocalTime.of(2, 0), evening), d("2026-01-13") to listOf(evening)))
        assertNull(t.current(at("2026-01-10T01:59")))
        assertEquals(d("2026-01-10"), t.current(at("2026-01-10T02:00")))
        assertEquals(d("2026-01-10"), t.current(at("2026-01-13T03:59")))
        assertEquals(d("2026-01-13"), t.current(at("2026-01-13T04:00")))
        assertEquals(d("2026-01-13"), t.nextAfter(d("2026-01-10")))
        assertNull(t.nextAfter(d("2026-01-13")))
        assertEquals(false, t.sameDays(onDates(t.dates - d("2026-01-13")), d("2026-01-01")))
    }

    @Test fun daysOfMonthFromBothEnds() {
        val t = task("2026-01-10", Repeat.MONTHDAYS, 1L or (1L shl LAST_DAY_BIT) or (1L shl LAST_DAY_BIT + 2)) // 1st, last and third last
        val days = generateSequence(t.nextAfter(d("2026-01-01"))) { t.nextAfter(it) }.take(7).map { "$it".drop(5) }.toList()
        assertEquals(listOf("01-29", "01-31", "02-01", "02-26", "02-28", "03-01", "03-29"), days)
        assertNull(t.lastOn(d("2026-01-28")))
    }

    @Test fun dayThatAMonthLacksIsSkipped() {
        val t = task("2026-01-01", Repeat.MONTHDAYS, 1L shl 30)
        assertEquals(d("2026-03-31"), t.nextAfter(d("2026-01-31")))
        assertEquals(d("2026-01-31"), t.lastOn(d("2026-03-30")))
        assertEquals(true, t.sameDays(t.copy(start = d("2026-01-05")), d("2026-01-20")))
    }

    @Test fun monthEndIsClampedAndRecovers() {
        val t = task("2026-01-31", Repeat.MONTHS)
        assertEquals(d("2026-01-31"), t.lastOn(d("2026-02-27")))
        assertEquals(d("2026-02-28"), t.lastOn(d("2026-02-28")))
        assertEquals(d("2026-03-31"), t.nextAfter(d("2026-02-28")))
        assertEquals(d("2026-02-28"), t.lastOn(d("2026-03-30")))
    }

    /** lastOn and nextAfter must agree for every rule, or tasks would expire at the wrong time. */
    @Test fun lastAndNextAgree() {
        val rules = listOf(
            task("2026-01-31", Repeat.MONTHS), task("2026-01-30", Repeat.MONTHS, 5),
            task("2026-01-06", Repeat.WEEKDAYS, 0b0100100), task("2026-01-06", Repeat.DAYS, 4),
            task("2026-01-06", Repeat.MONTHDAYS, 1L shl 30), task("2026-01-06", Repeat.MONTHDAYS, 1L shl 14 or (1L shl LAST_DAY_BIT + 6)),
        )
        for (t in rules) {
            var last: LocalDate? = null
            for (i in 0L..1500L) {
                val day = d("2026-01-01").plusDays(i)
                if (t.nextAfter(day.minusDays(1)) == day) last = day
                assertEquals("$t on $day", last, t.lastOn(day))
            }
        }
    }

    private fun Schedule.current(now: LocalDateTime) = TaskThread(name = "", schedule = this).current(now)

    @Test fun exceptions() {
        fun tasks(date: String, vararg hours: Int) = d(date) to
            hours.map { Task(0, "", d(date), LocalTime.of(it, 0), State.ACTIVE, "", at("2026-01-01T00:00"), null, true) }
        // Mondays; one is moved to the Sunday before, the next one is left out.
        val weekly = Schedule(listOf(LocalTime.of(9, 0)), d("2026-01-05"), Repeat.DAYS, 7)
        val t = TaskThread(name = "", schedule = weekly, exceptions = mapOf(tasks("2026-01-11", 20, 7), tasks("2026-01-12"), tasks("2026-01-19")))
        assertEquals(d("2026-01-11"), t.nextAfter(d("2026-01-05")))
        assertEquals(listOf(LocalTime.of(7, 0), LocalTime.of(20, 0)), t.timesOn(d("2026-01-11")))
        assertEquals(d("2026-01-26"), t.nextAfter(d("2026-01-11")))
        assertEquals(d("2026-01-11"), t.lastOn(d("2026-01-25")))
        assertEquals(d("2026-01-05"), t.current(at("2026-01-11T03:59")))
        assertEquals(d("2026-01-11"), t.current(at("2026-01-20T12:00")))
        // Before the schedule starts, and nothing but exceptions
        assertEquals(d("2026-01-02"), t.copy(exceptions = mapOf(tasks("2026-01-02", 9))).lastOn(d("2026-01-04")))
        assertNull(TaskThread(name = "", schedule = onDates(mapOf(d("2026-01-05") to weekly.times)), exceptions = mapOf(tasks("2026-01-05"))).nextAfter(d("2026-01-01")))
    }

    @Test fun snoozes() {
        fun of(now: String, hour: Int = 9) = Task(0, "", d("2026-01-05"), LocalTime.of(hour, 0), State.ACTIVE, "", at(now), null, true).snoozes(at(now)).map { "$it" }
        assertEquals(listOf("2026-01-07T13:30", "2026-01-08T09:00", "2026-01-10T09:00"), of("2026-01-07T12:30:45")) // a Wednesday
        assertEquals(listOf("2026-01-10T13:00", "2026-01-11T09:00", "2026-01-17T09:00"), of("2026-01-10T12:00")) // a Saturday
        assertEquals("2026-01-08T09:00", of("2026-01-08T01:00")[1]) // still Wednesday's day
        assertEquals("2026-01-09T00:00", of("2026-01-08T01:00", 0)[1])
    }
}
