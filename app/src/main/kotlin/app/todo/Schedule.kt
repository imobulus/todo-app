package app.todo

import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.temporal.ChronoUnit

enum class Repeat { ONCE, DATES, DAYS, WEEKDAYS, MONTHDAYS, MONTHS }

/** From this bit on, a MONTHDAYS mask counts from the end of the month; this one is its last day. */
const val LAST_DAY_BIT = 31

/**
 * [every] is the interval for DAYS and MONTHS and a bit mask for the others:
 * WEEKDAYS has Monday as bit 0, MONTHDAYS has the 1st as bit 0 and the end of the month from [LAST_DAY_BIT] on.
 */
data class Schedule(
    /** Each day gets one task per time, which counts in the notification from then on. Sorted, never empty, and only one for ONCE. */
    val times: List<LocalTime>,
    val start: LocalDate,
    val repeat: Repeat = Repeat.ONCE,
    val every: Long = 1,
    /** Only for DATES, which has its own times for each day; [start] and [times] are those of the first. */
    val dates: Map<LocalDate, List<LocalTime>> = emptyMap(),
    /** If there are any, this schedule is all of them together, see [together]. Each has its own days and times. */
    val parts: List<Schedule> = emptyList(),
) {
    fun timesOn(date: LocalDate) = when {
        parts.isNotEmpty() -> parts.filter { it.lastOn(date) == date }.flatMap { it.times }.distinct().sorted()
        repeat == Repeat.DATES -> dates[date].orEmpty()
        else -> times
    }
}

/** For flexible timing: one schedule out of simple ones that have the same [Repeat]. */
fun together(parts: List<Schedule>) = parts.singleOrNull() ?: parts.first().copy(start = parts.minOf { it.start }, parts = parts)

fun onDates(dates: Map<LocalDate, List<LocalTime>>): Schedule {
    val first = dates.keys.min()
    return Schedule(dates.getValue(first), first, Repeat.DATES, dates = dates)
}

/** Groups threads. Its schedule is the one that new threads in it start with. */
data class Block(val id: Long = 0, val name: String, val schedule: Schedule)

/** Generates [Task]s on its schedule, which start with its [comment]. A one-time task has a thread too, with [Repeat.ONCE]. */
data class TaskThread(val id: Long = 0, val name: String, val blockId: Long? = null, val schedule: Schedule, val comment: String = "")

/** Once, right away. */
fun onceAt(now: LocalDateTime) = Schedule(listOf(now.toLocalTime().withSecond(0).withNano(0)), now.toLocalDate())

/** What a new thread takes over from its block. A one-time date that has passed becomes [today]. */
fun Schedule.forNewThread(today: LocalDate) = if (repeat == Repeat.ONCE) copy(start = maxOf(start, today)) else this

/** Whether both fall on the same days. When a schedule without an interval started does not matter once it has. */
fun Schedule.sameDays(other: Schedule, today: LocalDate): Boolean {
    if (parts.isNotEmpty() || other.parts.isNotEmpty()) return repeat == other.repeat && parts.size == other.parts.size &&
        parts.zip(other.parts).all { (a, b) -> a.times == b.times && a.sameDays(b, today) }
    val anyStart = picksDays || repeat == Repeat.DAYS && every == 1L
    return repeat == other.repeat && every == other.every && dates == other.dates &&
        (start == other.start || anyStart && start <= today && other.start <= today)
}

/** This schedule after its block's changed from [old] to [new]: whatever was the same as in the block follows. With flexible timing that is all or nothing. */
fun Schedule.follow(old: Schedule, new: Schedule, today: LocalDate): Schedule {
    if (listOf(this, old, new).any { it.parts.isNotEmpty() })
        return if (sameDays(old, today) && times == old.times) new.forNewThread(today) else this
    val days = if (sameDays(old, today)) new.forNewThread(today) else this
    val all = if (times == old.times) new.times else times
    return days.copy(times = if (days.repeat == Repeat.ONCE) all.take(1) else all)
}

/** Days run from this hour, so an evening task ticked after midnight still counts for the evening. */
val DAY_START: LocalTime = LocalTime.of(4, 0)

/** When the day that [now] belongs to began. */
fun dayStart(now: LocalDateTime): LocalDateTime =
    now.toLocalDate().atTime(DAY_START).let { if (it <= now) it else it.minusDays(1) }

/** From when on finished tasks and deletions count as recent: today and the hour before, so that a late tick does not vanish at once. */
fun recentSince(now: LocalDateTime): LocalDateTime = dayStart(now).minusHours(1)

fun appearsAt(date: LocalDate, time: LocalTime): LocalDateTime = date.atTime(minOf(time, DAY_START))

/** The latest scheduled date on or before [day], or null if there is none. */
fun Schedule.lastOn(day: LocalDate): LocalDate? {
    if (parts.isNotEmpty()) return parts.mapNotNull { it.lastOn(day) }.maxOrNull()
    if (day < start) return null
    return when (repeat) {
        Repeat.ONCE -> start
        Repeat.DATES -> dates.keys.filter { it <= day }.maxOrNull()
        Repeat.DAYS -> day.minusDays(ChronoUnit.DAYS.between(start, day) % every)
        Repeat.WEEKDAYS, Repeat.MONTHDAYS -> (0L..LONGEST_GAP).map(day::minusDays).firstOrNull { it >= start && isPicked(it) }
        Repeat.MONTHS -> {
            // Counted from the start so that the 31st comes back after a shorter month.
            val n = ChronoUnit.MONTHS.between(start.withDayOfMonth(1), day) / every * every
            start.plusMonths(n).takeIf { it <= day } ?: start.plusMonths(n - every)
        }
    }
}

/** The first scheduled date after [day], or null if there is none. */
fun Schedule.nextAfter(day: LocalDate): LocalDate? {
    if (parts.isNotEmpty()) return parts.mapNotNull { it.nextAfter(day) }.minOrNull()
    if (day < start && (!picksDays || isPicked(start))) return start
    return when (repeat) {
        Repeat.ONCE -> null
        Repeat.DATES -> dates.keys.filter { it > day }.minOrNull()
        Repeat.DAYS -> lastOn(day)!!.plusDays(every)
        Repeat.WEEKDAYS, Repeat.MONTHDAYS -> maxOf(day.plusDays(1), start).let { from -> (0L..LONGEST_GAP).map(from::plusDays).first(::isPicked) }
        Repeat.MONTHS -> {
            val done = ChronoUnit.MONTHS.between(start.withDayOfMonth(1), lastOn(day)!!.withDayOfMonth(1))
            start.plusMonths(done + every)
        }
    }
}

/** Whether [Schedule.every] is a set of days. */
val Schedule.picksDays get() = repeat == Repeat.WEEKDAYS || repeat == Repeat.MONTHDAYS

/** In days, between two picked days: from one 31st to the next. */
private const val LONGEST_GAP = 62L

private fun Schedule.isPicked(date: LocalDate): Boolean {
    if (repeat == Repeat.WEEKDAYS) return every.hasBit(date.dayOfWeek.ordinal)
    return every.hasBit(date.dayOfMonth - 1) || every.hasBit(LAST_DAY_BIT + date.lengthOfMonth() - date.dayOfMonth)
}

fun Long.hasBit(bit: Int) = this shr bit and 1L == 1L

/** The occurrence that is current at [now]: the newest one that has appeared. It expires when the next one appears. */
fun Schedule.current(now: LocalDateTime): LocalDate? {
    val today = lastOn(now.toLocalDate()) ?: return null
    return if (appearsAt(today, timesOn(today).first()) <= now) today else lastOn(today.minusDays(1))
}
