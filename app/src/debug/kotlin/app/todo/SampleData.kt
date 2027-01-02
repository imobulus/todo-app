package app.todo

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.core.content.edit
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.MonthDay
import kotlin.random.Random

/** Replaces everything in the test app with sample data and opens it. Not part of the release. */
class SampleActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        getSharedPreferences("notifier", Context.MODE_PRIVATE).edit { clear() }
        fillWithSamples(Db.get(this), LocalDateTime.now())
        startActivity(Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK))
        finish()
    }
}

private const val PAST_DAYS = 70L

/** Lives through the last [PAST_DAYS] days in fast motion, so that the tasks come about as they really do. */
fun fillWithSamples(db: Db, now: LocalDateTime) = db.writableDatabase.run {
    beginTransaction()
    try {
        for (table in listOf("task", "thread", "block")) delete(table, null, null)
        fill(db, now)
        setTransactionSuccessful()
    } finally {
        endTransaction()
    }
}

private fun fill(db: Db, now: LocalDateTime) {
    val today = dayStart(now).toLocalDate()
    val first = today.minusDays(PAST_DAYS)
    val created = first.atTime(DAY_START)
    fun at(vararg hours: Int) = hours.map { LocalTime.of(it, 0) }
    fun bits(vararg bits: Int) = bits.fold(0L) { mask, bit -> mask or (1L shl bit) }
    fun block(name: String, schedule: Schedule) = Block(db.save(Block(name = name, schedule = schedule), created), name, schedule)
    fun thread(name: String, schedule: Schedule, block: Block? = null, comment: String = "") =
        db.save(TaskThread(name = name, blockId = block?.id, schedule = FullSchedule(schedule, linked = schedule == block?.schedule), comment = comment), created)
    fun once(date: LocalDate, hour: Int) = Schedule(at(hour), date)

    val workdays = Schedule(at(9), first, Repeat.WEEKDAYS, bits(*(DayOfWeek.MONDAY.ordinal..DayOfWeek.FRIDAY.ordinal).toList().toIntArray()))
    val morning = block("Morning", Schedule(at(8), first, Repeat.DAYS))
    val work = block("Work", workdays)
    val later = block("Later", once(today.plusDays(5), 10))
    block("Empty block", Schedule(at(12), first, Repeat.DAYS))
    val oldBlock = block("Deleted block", Schedule(at(12), first, Repeat.DAYS))

    thread("Stretch", morning.schedule, morning)
    thread("Medicine twice a day", Schedule(at(8, 20), first, Repeat.DAYS), morning, "One pill, with food")
    thread("Water plants every 3 days", Schedule(at(8), first, Repeat.DAYS, 3), morning)
    thread("Check mail on workdays", workdays, work)
    thread("Report on Mon and Thu", Schedule(at(16), first, Repeat.WEEKDAYS, bits(0, 3)), work, "Send it to the team")
    thread("Pay rent on the 1st, 15th and last day", Schedule(at(10), first, Repeat.MONTHDAYS, bits(0, 14, LAST_DAY_BIT)))
    thread("Backup monthly", Schedule(at(18), first, Repeat.MONTHS))
    thread("Change filter every 2 months", Schedule(at(11), first, Repeat.MONTHS, 2), comment = "The spare ones are in the cupboard")
    thread(
        "Vet on several dates",
        onDates(mapOf(today.minusDays(20) to at(15), today.minusDays(6) to at(9, 17), today.plusDays(1) to at(11), today.plusDays(14) to at(9, 17))),
    )
    thread("Last day of every 3 months", Schedule(at(17), first, Repeat.MONTHS, 3, monthDays = bits(LAST_DAY_BIT)))
    val holidays = setOf(MonthDay.of(1, 1), MonthDay.of(2, 29), MonthDay.from(today), MonthDay.from(today.plusDays(3)))
    thread("Some days of the year", Schedule(at(9), first, Repeat.YEARDAYS, yearDays = holidays))
    fun part(repeat: Repeat, every: Long, hour: Int, start: LocalDate = first) = Schedule(at(hour), start, repeat, every)
    thread("Flexible: workdays early, weekend late", together(listOf(part(Repeat.WEEKDAYS, 0b0011111, 7), part(Repeat.WEEKDAYS, 0b1100000, 10))))
    thread("Flexible: two days out of three", together(listOf(part(Repeat.DAYS, 3, 8), part(Repeat.DAYS, 3, 20, first.plusDays(1)))))
    thread("Flexible: 1st and last day", together(listOf(part(Repeat.MONTHDAYS, bits(0), 9), part(Repeat.MONTHDAYS, bits(LAST_DAY_BIT), 18))))
    thread("Starts next week", Schedule(at(7), today.plusDays(7), Repeat.DAYS))
    thread("Once, a month ago", once(today.minusDays(30), 12))
    thread("Once, yesterday", once(today.minusDays(1), 12), oldBlock)
    val overdue = thread("Once, overdue for 4 days", once(today.minusDays(4), 9), comment = "Never ticked")
    thread("Once, next week", once(today.plusDays(7), 13), later)
    thread("Once, next year", once(today.plusYears(1), 13), later)
    val deleted = thread("Deleted habit", Schedule(at(19), first, Repeat.DAYS))

    val random = Random(1) // the same every time
    val moments = generateSequence(first) { it.plusDays(1) }.takeWhile { it < today }.flatMap { day -> listOf(4, 9, 13, 18, 22).map { day.atTime(it, 30) } }
    for (moment in moments) {
        if (moment == today.minusDays(3).atTime(9, 30)) {
            db.deleteThread(deleted, moment)
            db.deleteBlock(oldBlock.id, moment)
        }
        db.generate(moment)
        for (item in db.items(moment)) {
            val thread = item.thread ?: continue
            if (item.done || item.due > moment || thread.id == overdue) continue
            if (item.task.id % 8 == 0L && thread.schedule.base.repeat != Repeat.ONCE) continue // to be missed later on
            val state = if (random.nextInt(8) == 0) State.SKIPPED else State.DONE
            db.setState(listOf(item.task.id), state, moment)
            if (random.nextInt(8) == 0) db.setComment(listOf(item.task.id), if (state == State.SKIPPED) "Not feeling well" else "Took a while")
        }
    }

    // Whatever the time is now, something is due, finished, and about to be due.
    val open = now.minusHours(1).withSecond(0).withNano(0)
    fun today(name: String, time: LocalDateTime, comment: String = "") = db.save(TaskThread(name = name, schedule = FullSchedule(onceAt(time)), comment = comment), open)
    today("Once, due now", open)
    val done = today("Once, done today", open)
    val skipped = today("Once, skipped today", open)
    today("Once, due in 2 minutes", now.plusMinutes(2), "To see the notification")
    db.save(TaskThread(name = "Paused for a week", schedule = FullSchedule(Schedule(listOf(LocalTime.of(0, 1)), today, Repeat.DAYS), pausedUntil = today.plusDays(7))), open)
    val stretch = db.threads().single { it.name == "Stretch" }
    val other = today.plusDays(2)
    db.save(stretch.copy(schedule = stretch.schedule.copy(exceptions = mapOf(other to listOf(newTask(other, LocalTime.of(7, 0), now), newTask(other, LocalTime.of(18, 0), now, "With the new mat")), today.plusDays(4) to emptyList()))), now)
    db.generate(now)
    db.setState(db.tasksOf(done).map { it.id }, State.DONE, now)
    db.setState(db.tasksOf(skipped).map { it.id }, State.SKIPPED, now)
    db.setComment(db.tasksOf(skipped).map { it.id }, "Shop was closed")
}
