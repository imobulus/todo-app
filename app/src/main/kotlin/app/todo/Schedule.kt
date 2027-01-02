package app.todo

import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.MonthDay
import java.time.YearMonth
import java.time.temporal.ChronoUnit
import java.time.temporal.TemporalAdjusters

enum class Repeat { ONCE, DATES, DAYS, WEEKDAYS, MONTHDAYS, MONTHS, YEARDAYS }

/** From this bit on, a mask of days of the month counts from the end of the month; this one is its last day. */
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
    /** Only for MONTHS: a mask like that of MONTHDAYS, or 0 for the day of [start]. The month of [start] is the first one. */
    val monthDays: Long = 0,
    /** Only for YEARDAYS. February 29 is the 28th in years without it. */
    val yearDays: Set<MonthDay> = emptySet(),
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

/** Groups threads. Its schedule is the base that new threads in it start with and share. */
data class Block(val id: Long = 0, val name: String, val schedule: Schedule)

/** Generates [Task]s on its schedule, which start with its [comment]. A one-time task has a thread too, with [Repeat.ONCE]. */
data class TaskThread(val id: Long = 0, val name: String, val blockId: Long? = null, val schedule: FullSchedule, val comment: String = "")

/** The [base], which a thread can share with its block, and what is always its own: exceptions and a pause. */
data class FullSchedule(
    val base: Schedule,
    /** Whether [base] is that of the block and follows it. */
    val linked: Boolean = false,
    /**
     * Days with their own tasks in place of those of [base], maybe none. These exist in advance; new ones have the id 0.
     * ONCE has none. For DATES they have the times of [base], and are there because of a comment.
     */
    val exceptions: Map<LocalDate, List<Task>> = emptyMap(),
    /** The tasks of days before this one are skipped when they appear. ONCE has no pause. */
    val pausedUntil: LocalDate? = null,
) {
    /** For a day that it has, see [lastOn]. */
    fun timesOn(date: LocalDate) = exceptions[date]?.run { map { it.time }.distinct().sorted() } ?: base.timesOn(date)

    /** The latest date with tasks on or before [day], or null if there is none. */
    fun lastOn(day: LocalDate): LocalDate? {
        val regular = generateSequence(base.lastOn(day)) { base.lastOn(it.minusDays(1)) }.firstOrNull { it !in exceptions }
        return (exceptions.filterValues { it.isNotEmpty() }.keys.filter { it <= day } + listOfNotNull(regular)).maxOrNull()
    }

    /** The first date with tasks after [day], or null if there is none. */
    fun nextAfter(day: LocalDate): LocalDate? {
        val regular = generateSequence(base.nextAfter(day), base::nextAfter).firstOrNull { it !in exceptions }
        return (exceptions.filterValues { it.isNotEmpty() }.keys.filter { it > day } + listOfNotNull(regular)).minOrNull()
    }

    /** The occurrence that is current at [now]: the newest one that has appeared. It expires when the next one appears. */
    fun current(now: LocalDateTime): LocalDate? {
        val today = lastOn(now.toLocalDate()) ?: return null
        return if (appearsAt(today, timesOn(today).first()) <= now) today else lastOn(today.minusDays(1))
    }
}

/** One to be saved with a thread, whose name and comment it gets. */
fun newTask(date: LocalDate, time: LocalTime, now: LocalDateTime = LocalDateTime.now(), comment: String? = null) =
    Task(0, "", date, time, State.ACTIVE, comment.orEmpty(), now, finalAt = null, commentSynced = comment == null)

/** Without those that a later one has already replaced. */
fun List<LocalTime>.notReplaced(date: LocalDate, now: LocalDateTime) = filterNot { time -> any { it > time && date.atTime(it) <= now } }

/** Once, right away. */
fun onceAt(now: LocalDateTime) = Schedule(listOf(now.toLocalTime().withSecond(0).withNano(0)), now.toLocalDate())

/**
 * This schedule of a block as that of a thread linked to it, which has nothing from before the thread began [since] then.
 * A one-time date that has passed becomes [today].
 */
fun Schedule.forThread(today: LocalDate, since: LocalDate = today): Schedule {
    val from = minOf(since, today)
    if (parts.isNotEmpty()) return together(
        // The offsets of intervals count from the first part.
        parts.map { it.forThread(today, since) }.let { if (repeat == Repeat.DAYS) it.sortedBy(Schedule::start) else it },
    )
    return when (repeat) {
        Repeat.ONCE -> copy(start = maxOf(start, today))
        Repeat.DATES -> dates.filterKeys { it >= from }.let { if (it.isEmpty()) this else onDates(it) }
        // On a day of the schedule, which keeps the interval in step.
        Repeat.DAYS -> copy(start = nextAfter(from.minusDays(1))!!)
        Repeat.MONTHS -> copy(start = nextAfter(from.minusDays(1))!!, monthDays = daysOfMonth)
        Repeat.WEEKDAYS, Repeat.MONTHDAYS, Repeat.YEARDAYS -> copy(start = maxOf(start, from))
    }
}

/** Whether both fall on the same days from [today] on. */
fun Schedule.sameDays(other: Schedule, today: LocalDate): Boolean {
    if (parts.isNotEmpty() || other.parts.isNotEmpty()) return repeat == other.repeat && parts.size == other.parts.size &&
        parts.zip(other.parts).all { (a, b) -> a.times == b.times && a.sameDays(b, today) }
    return repeat == other.repeat && every == other.every && dates == other.dates &&
        yearDays == other.yearDays && (repeat != Repeat.MONTHS || daysOfMonth == other.daysOfMonth) &&
        (start == other.start || repeat != Repeat.ONCE && today.minusDays(1).let { nextAfter(it) == other.nextAfter(it) })
}

/** Days run from this hour, so an evening task ticked after midnight still counts for the evening. */
val DAY_START: LocalTime = LocalTime.of(4, 0)

/** When the day that [now] belongs to began. */
fun dayStart(now: LocalDateTime): LocalDateTime =
    now.toLocalDate().atTime(DAY_START).let { if (it <= now) it else it.minusDays(1) }

/** What a task can be snoozed until: an hour from [now], and its time of day tomorrow and on the next Saturday after today. */
fun Task.snoozes(now: LocalDateTime): List<LocalDateTime> {
    val tomorrow = dayStart(now).toLocalDate().plusDays(1).atTime(time).let { if (it > now) it else it.plusDays(1) }
    return listOf(now.plusHours(1).truncatedTo(ChronoUnit.MINUTES), tomorrow, tomorrow.with(TemporalAdjusters.nextOrSame(DayOfWeek.SATURDAY)))
}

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
            val months = monthsUntil(day) / every * every
            listOf(months, months - every).filter { it >= 0 }.flatMap(::daysAfterMonths).filter { it <= day }.maxOrNull()
        }
        Repeat.YEARDAYS -> (day.year - 1..day.year).flatMap(::daysOfYear).filter { it <= day }.maxOrNull()
    }
}

/** The first scheduled date after [day], or null if there is none. */
fun Schedule.nextAfter(day: LocalDate): LocalDate? {
    if (parts.isNotEmpty()) return parts.mapNotNull { it.nextAfter(day) }.minOrNull()
    if (repeat == Repeat.MONTHS || repeat == Repeat.YEARDAYS) {
        val from = maxOf(day, start.minusDays(1))
        val months = maxOf(monthsUntil(from), 0) / every * every
        val days = if (repeat == Repeat.MONTHS) (0..2).flatMap { daysAfterMonths(months + it * every) } else (from.year..from.year + 1).flatMap(::daysOfYear)
        return days.filter { it > from }.min()
    }
    if (day < start && (!picksDays || isPicked(start))) return start
    return when (repeat) {
        Repeat.ONCE -> null
        Repeat.DATES -> dates.keys.filter { it > day }.minOrNull()
        Repeat.DAYS -> lastOn(day)!!.plusDays(every)
        Repeat.WEEKDAYS, Repeat.MONTHDAYS -> maxOf(day.plusDays(1), start).let { from -> (0L..LONGEST_GAP).map(from::plusDays).first(::isPicked) }
        Repeat.MONTHS, Repeat.YEARDAYS -> error("done above")
    }
}

private fun Schedule.monthsUntil(day: LocalDate) = ChronoUnit.MONTHS.between(YearMonth.from(start), YearMonth.from(day))

/** For MONTHS: its days in the month that is [months] after the first. Those that month does not have are on its last day. */
private fun Schedule.daysAfterMonths(months: Long): List<LocalDate> {
    val month = YearMonth.from(start).plusMonths(months)
    val length = month.lengthOfMonth()
    return (0..LAST_DAY_BIT + 6).filter(daysOfMonth::hasBit)
        .map { month.atDay(if (it < LAST_DAY_BIT) minOf(it + 1, length) else length - (it - LAST_DAY_BIT)) }.filter { it >= start }
}

private fun Schedule.daysOfYear(year: Int) = yearDays.map { it.atYear(year) }.filter { it >= start }

/** [Schedule.monthDays] with what 0 stands for. */
val Schedule.daysOfMonth get() = if (monthDays != 0L) monthDays else 1L shl start.dayOfMonth - 1

/** Whether [Schedule.every] is a set of days. */
val Schedule.picksDays get() = repeat == Repeat.WEEKDAYS || repeat == Repeat.MONTHDAYS

/** In days, between two picked days: from one 31st to the next. */
private const val LONGEST_GAP = 62L

private fun Schedule.isPicked(date: LocalDate): Boolean {
    if (repeat == Repeat.WEEKDAYS) return every.hasBit(date.dayOfWeek.ordinal)
    return every.hasBit(date.dayOfMonth - 1) || every.hasBit(LAST_DAY_BIT + date.lengthOfMonth() - date.dayOfMonth)
}

fun Long.hasBit(bit: Int) = this shr bit and 1L == 1L
