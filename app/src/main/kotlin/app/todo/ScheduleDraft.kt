package app.todo

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import java.time.LocalDate
import java.time.LocalTime
import java.time.MonthDay
import java.time.temporal.ChronoUnit

fun String.toInterval() = toLongOrNull()?.coerceAtLeast(1) ?: 1

/** A schedule while it is being edited. Always complete, as leaving the window saves it. */
class ScheduleDraft(initial: Schedule, comments: Map<LocalDate, Map<LocalTime, String>> = emptyMap()) {
    /** The simple settings. With flexible timing they are the first part. */
    var schedule by mutableStateOf(initial.parts.firstOrNull() ?: initial)
    var number by mutableStateOf(if (schedule.picksDays) "1" else "${schedule.every}")
    var weekdays by mutableLongStateOf(if (schedule.repeat == Repeat.WEEKDAYS) schedule.every else 1L shl schedule.start.dayOfWeek.ordinal)
    var monthDays by mutableLongStateOf(if (schedule.repeat == Repeat.MONTHDAYS) schedule.every else schedule.daysOfMonth)
    var yearDays by mutableStateOf(schedule.yearDays.ifEmpty { setOf(MonthDay.from(schedule.start)) })

    /** For DATES. Begins with one line for the other settings. */
    var dates by mutableStateOf(initial.dates.ifEmpty { mapOf(maxOf(initial.start, LocalDate.now()) to initial.times) })

    /** For DATES: those of single tasks, which show only with flexible timing. */
    var comments by mutableStateOf(comments)

    var flexible by mutableStateOf(
        initial.parts.isNotEmpty() || initial.dates.values.distinct().size > 1 || initial.dates.keys.any { it >= LocalDate.now() && !comments[it].isNullOrEmpty() },
    )
        private set

    /** The parts after the first, which stay for when flexible timing is turned off and on again. */
    private val more = mutableStateMapOf(initial.repeat to initial.parts.drop(1))

    fun makeFlexible(on: Boolean) {
        flexible = on
        if (on) dates = dates.mapValues { schedule.times }
        else if (schedule.repeat == Repeat.DATES) schedule = schedule.copy(times = dates.values.first())
    }

    private val simple
        get() = schedule.copy(
            dates = emptyMap(),
            times = if (schedule.repeat == Repeat.ONCE) schedule.times.take(1) else schedule.times,
            every = when (schedule.repeat) {
                Repeat.ONCE, Repeat.DATES, Repeat.YEARDAYS -> 1
                Repeat.WEEKDAYS -> weekdays
                Repeat.MONTHDAYS -> monthDays
                Repeat.DAYS, Repeat.MONTHS -> number.toInterval()
            },
            monthDays = if (schedule.repeat == Repeat.MONTHS) monthDays else 0,
            yearDays = if (schedule.repeat == Repeat.YEARDAYS) yearDays else emptySet(),
        )

    var parts: List<Schedule>
        get() = listOf(simple) + more[schedule.repeat].orEmpty()
        set(parts) {
            val first = parts.first()
            schedule = first
            when (first.repeat) {
                Repeat.WEEKDAYS -> weekdays = first.every
                Repeat.MONTHDAYS -> monthDays = first.every
                Repeat.YEARDAYS -> yearDays = first.yearDays
                else -> number = "${first.every}"
            }
            if (first.repeat == Repeat.MONTHS) monthDays = first.daysOfMonth
            // Offsets count from the first part, so after it was removed the others must not begin before the new one.
            more[first.repeat] = parts.drop(1).map {
                if (it.repeat == Repeat.DAYS && it.start < first.start) it.copy(start = it.nextAfter(first.start.minusDays(1))!!) else it
            }
        }

    /** Takes the other parts along, except that those of MONTHS have a month of their own. */
    fun startOn(date: LocalDate) {
        val days = ChronoUnit.DAYS.between(schedule.start, date)
        if (schedule.repeat != Repeat.MONTHS) more[schedule.repeat] = more[schedule.repeat].orEmpty().map { it.copy(start = it.start.plusDays(days)) }
        schedule = schedule.copy(start = date)
    }

    /** Days with comments of single tasks, which need these tasks in advance. Takes over those that are in [existing]. */
    fun commentedDates(existing: Map<LocalDate, List<Task>>): Map<LocalDate, List<Task>> {
        if (!flexible) return emptyMap()
        return dates.filter { (date, times) -> date >= LocalDate.now() && times.any { it in comments[date].orEmpty() } }.mapValues { (date, times) ->
            times.map { time ->
                val comment = comments.getValue(date)[time]
                val task = existing[date]?.find { it.time == time } ?: newTask(date, time)
                task.copy(comment = comment ?: task.comment, commentSynced = comment == null)
            }
        }
    }

    val result: Schedule
        get() = when {
            schedule.repeat == Repeat.DATES -> onDates(if (flexible) dates else dates.mapValues { schedule.times })
            flexible && schedule.repeat != Repeat.ONCE -> together(parts)
            else -> simple
        }
}
