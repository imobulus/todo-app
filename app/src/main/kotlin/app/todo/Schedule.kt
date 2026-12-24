package app.todo

import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.temporal.ChronoUnit

enum class Repeat { ONCE, DAYS, WEEKDAYS, MONTHS }

/** Only groups threads on screen. */
data class Block(val id: Long = 0, val name: String)

/**
 * A schedule that generates [Task]s. A one-time task has one too, with [Repeat.ONCE].
 * [every] is the interval for DAYS and MONTHS; for WEEKDAYS it is a bit mask with Monday as bit 0.
 */
data class TaskThread(
    val id: Long = 0,
    val name: String,
    val blockId: Long? = null,
    /** From when its tasks count in the notification. */
    val time: LocalTime,
    val start: LocalDate,
    val repeat: Repeat = Repeat.ONCE,
    val every: Int = 1,
)

/** An occurrence shows up at this hour of its day, so an evening task can still be ticked after midnight. */
val DAY_START: LocalTime = LocalTime.of(4, 0)

/** When the day that [now] belongs to began. */
fun dayStart(now: LocalDateTime): LocalDateTime =
    now.toLocalDate().atTime(DAY_START).let { if (it <= now) it else it.minusDays(1) }

fun appearsAt(date: LocalDate, time: LocalTime): LocalDateTime = date.atTime(minOf(time, DAY_START))

/** The latest scheduled date on or before [day], or null if there is none. */
fun TaskThread.lastOn(day: LocalDate): LocalDate? {
    if (day < start) return null
    return when (repeat) {
        Repeat.ONCE -> start
        Repeat.DAYS -> day.minusDays(ChronoUnit.DAYS.between(start, day) % every)
        Repeat.WEEKDAYS -> (0L..6L).map(day::minusDays).firstOrNull { it >= start && onWeekday(it) }
        Repeat.MONTHS -> {
            // Counted from the start so that the 31st comes back after a shorter month.
            val n = ChronoUnit.MONTHS.between(start.withDayOfMonth(1), day) / every * every
            start.plusMonths(n).takeIf { it <= day } ?: start.plusMonths(n - every)
        }
    }
}

/** The first scheduled date after [day], or null if there is none. */
fun TaskThread.nextAfter(day: LocalDate): LocalDate? {
    if (day < start && (repeat != Repeat.WEEKDAYS || onWeekday(start))) return start
    return when (repeat) {
        Repeat.ONCE -> null
        Repeat.DAYS -> lastOn(day)!!.plusDays(every.toLong())
        Repeat.WEEKDAYS -> maxOf(day.plusDays(1), start).let { from -> (0L..6L).map(from::plusDays).first(::onWeekday) }
        Repeat.MONTHS -> {
            val done = ChronoUnit.MONTHS.between(start.withDayOfMonth(1), lastOn(day)!!.withDayOfMonth(1))
            start.plusMonths(done + every)
        }
    }
}

private fun TaskThread.onWeekday(date: LocalDate) = every shr (date.dayOfWeek.value - 1) and 1 == 1

/** The occurrence that is current at [now]: the newest one that has appeared. It expires when the next one appears. */
fun TaskThread.current(now: LocalDateTime): LocalDate? {
    val today = lastOn(now.toLocalDate()) ?: return null
    return if (appearsAt(today, time) <= now) today else lastOn(today.minusDays(1))
}
