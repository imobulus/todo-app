package app.todo

import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.temporal.ChronoUnit

enum class Repeat { ONCE, DAYS, WEEKDAYS, MONTHS }

/** [every] is the interval for DAYS and MONTHS; for WEEKDAYS it is a bit mask with Monday as bit 0. */
data class Schedule(
    /** From when the tasks count in the notification. */
    val time: LocalTime,
    val start: LocalDate,
    val repeat: Repeat = Repeat.ONCE,
    val every: Int = 1,
)

/** Groups threads. Its schedule is the one that new threads in it start with. */
data class Block(val id: Long = 0, val name: String, val schedule: Schedule)

/** Generates [Task]s on its schedule. A one-time task has a thread too, with [Repeat.ONCE]. */
data class TaskThread(val id: Long = 0, val name: String, val blockId: Long? = null, val schedule: Schedule)

/** Once, right away. */
fun onceAt(now: LocalDateTime) = Schedule(now.toLocalTime().withSecond(0).withNano(0), now.toLocalDate())

/** What a new thread takes over from its block. A one-time date that has passed becomes [today]. */
fun Schedule.forNewThread(today: LocalDate) = if (repeat == Repeat.ONCE) copy(start = maxOf(start, today)) else this

/** Whether both fall on the same days. When daily and weekly schedules started does not matter once they have. */
fun Schedule.sameDays(other: Schedule, today: LocalDate): Boolean {
    val anyStart = repeat == Repeat.WEEKDAYS || repeat == Repeat.DAYS && every == 1
    return repeat == other.repeat && every == other.every &&
        (start == other.start || anyStart && start <= today && other.start <= today)
}

/** This schedule after its block's changed from [old] to [new]: whatever was the same as in the block follows. */
fun Schedule.follow(old: Schedule, new: Schedule, today: LocalDate): Schedule {
    val days = if (sameDays(old, today)) new.forNewThread(today) else this
    return days.copy(time = if (time == old.time) new.time else time)
}

/** An occurrence shows up at this hour of its day, so an evening task can still be ticked after midnight. */
val DAY_START: LocalTime = LocalTime.of(4, 0)

/** When the day that [now] belongs to began. */
fun dayStart(now: LocalDateTime): LocalDateTime =
    now.toLocalDate().atTime(DAY_START).let { if (it <= now) it else it.minusDays(1) }

fun appearsAt(date: LocalDate, time: LocalTime): LocalDateTime = date.atTime(minOf(time, DAY_START))

/** The latest scheduled date on or before [day], or null if there is none. */
fun Schedule.lastOn(day: LocalDate): LocalDate? {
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
fun Schedule.nextAfter(day: LocalDate): LocalDate? {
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

private fun Schedule.onWeekday(date: LocalDate) = every shr (date.dayOfWeek.value - 1) and 1 == 1

/** The occurrence that is current at [now]: the newest one that has appeared. It expires when the next one appears. */
fun Schedule.current(now: LocalDateTime): LocalDate? {
    val today = lastOn(now.toLocalDate()) ?: return null
    return if (appearsAt(today, time) <= now) today else lastOn(today.minusDays(1))
}
