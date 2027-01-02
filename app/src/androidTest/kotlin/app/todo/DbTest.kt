package app.todo

import android.content.Context
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.MonthDay
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class DbTest {
    private val context: Context = InstrumentationRegistry.getInstrumentation().targetContext
    private val db = Db(context, null)
    private fun d(s: String) = LocalDate.parse(s)
    private fun at(s: String) = LocalDateTime.parse(s)
    private val nine = listOf(LocalTime.of(9, 0))
    private fun add(repeat: Repeat, start: String = "2026-01-05", every: Long = 1, times: List<LocalTime> = nine): TaskThread {
        db.save(TaskThread(name = "t", schedule = FullSchedule(Schedule(times, d(start), repeat, every))), at("2026-01-05T08:00"))
        return db.threads().last()
    }
    private fun TaskThread.on(base: Schedule) = copy(schedule = schedule.copy(base = base))
    private fun TaskThread.with(exceptions: Map<LocalDate, List<Task>>) = copy(schedule = schedule.copy(exceptions = exceptions))
    private fun TaskThread.pausedUntil(date: String?) = copy(schedule = schedule.copy(pausedUntil = date?.let(::d)))
    private fun addBlock(name: String): Block {
        db.save(Block(name = name, schedule = Schedule(nine, d("2026-01-05"), Repeat.DAYS)), at("2026-01-05T08:00"))
        return db.blocks().last()
    }
    private fun states(threadId: Long) = db.tasksOf(threadId).map { "${it.date} ${it.state}" }

    @Test fun activeTaskIsMissedWhenTheNextOneBecomesDue() {
        val t = add(Repeat.DAYS)
        db.generate(at("2026-01-05T08:00"))
        db.generate(at("2026-01-05T23:00")) // nothing new on the same day
        assertEquals(listOf("2026-01-05 ACTIVE"), states(t.id))
        db.generate(at("2026-01-06T08:59"))
        assertEquals(listOf("2026-01-06 ACTIVE", "2026-01-05 ACTIVE"), states(t.id))
        db.generate(at("2026-01-06T09:00"))
        db.setState(listOf(db.tasksOf(t.id).first().id), State.DONE, at("2026-01-06T10:00"))
        db.generate(at("2026-01-07T09:00"))
        assertEquals(listOf("2026-01-07 ACTIVE", "2026-01-06 DONE", "2026-01-05 MISSED"), states(t.id))
    }

    @Test fun tickingTheNextTaskEarlyDoesNotSaveTheOldOne() {
        val t = add(Repeat.DAYS)
        db.generate(at("2026-01-05T08:00"))
        db.generate(at("2026-01-06T04:00"))
        db.setState(listOf(db.tasksOf(t.id).first().id), State.DONE, at("2026-01-06T05:00"))
        db.generate(at("2026-01-06T09:00"))
        assertEquals(listOf("2026-01-06 DONE", "2026-01-05 MISSED"), states(t.id))
    }

    @Test fun weeklyTaskStaysActiveWithItsThreadUntilReplaced() {
        val t = add(Repeat.DAYS, every = 7)
        db.generate(at("2026-01-05T08:00"))
        db.generate(at("2026-01-09T08:00"))
        assertNotNull(db.items(at("2026-01-09T08:00")).single().thread)
        db.generate(at("2026-01-12T09:00"))
        assertEquals(listOf("2026-01-12 ACTIVE", "2026-01-05 MISSED"), states(t.id))
    }

    @Test fun finishedTaskLosesThreadAtEndOfDay() {
        add(Repeat.DAYS, every = 7)
        db.generate(at("2026-01-05T08:00"))
        db.setState(db.items(at("2026-01-05T08:00")).map { it.task.id }, State.DONE, at("2026-01-05T10:00"))
        assertNotNull(db.items(at("2026-01-06T03:59")).single().thread)
        assertEquals(emptyList<Item>(), db.items(at("2026-01-06T04:00")))
    }

    @Test fun missedTaskHasNoThread() {
        add(Repeat.DAYS)
        db.generate(at("2026-01-05T08:00"))
        db.generate(at("2026-01-06T09:00"))
        val missed = db.items(at("2026-01-06T09:00")).single { it.task.state == State.MISSED }
        assertNull(missed.thread)
    }

    @Test fun singleTaskStaysActiveAndItsThreadGoesTheDayAfterItIsDone() {
        add(Repeat.ONCE)
        db.generate(at("2026-01-05T08:00"))
        db.generate(at("2026-03-01T08:00"))
        val item = db.items(at("2026-03-01T08:00")).single()
        assertEquals(State.ACTIVE, item.task.state)
        db.setState(listOf(item.task.id), State.DONE, at("2026-03-01T10:00"))
        db.generate(at("2026-03-01T11:00"))
        assertEquals(1, db.threads().size)
        db.generate(at("2026-03-02T04:00"))
        assertEquals(emptyList<TaskThread>(), db.threads())
        assertEquals(listOf(item.task.id), db.history().map { it.id })
    }

    @Test fun editingAThreadThatIsGoneBringsItBack() {
        val t = add(Repeat.ONCE)
        val other = add(Repeat.DAYS, start = "2026-02-01") // or the database would use the id again
        fun back() = db.threads().filter { it.id != other.id }
        db.generate(at("2026-01-05T08:00"))
        db.setState(db.tasksOf(t.id).map { it.id }, State.DONE, at("2026-01-05T10:00"))
        val now = at("2026-01-06T10:00")
        db.generate(now) // while its window is open
        db.saveEdited(t, t.copy(name = "new"), now)
        assertEquals(emptyList<TaskThread>(), back())
        db.saveEdited(t, t.on(t.schedule.base.copy(start = d("2026-01-08"))), now)
        assertEquals(d("2026-01-08"), back().single().schedule.base.start)
        db.saveEdited(t, t.on(t.schedule.base.copy(times = listOf(LocalTime.NOON))), now) // a new time is meant for today
        assertEquals(d("2026-01-06"), back().last().schedule.base.start)
        assertEquals(1, db.history().size)
        db.saveEdited(TaskThread(name = "", schedule = t.schedule), TaskThread(name = "", schedule = t.schedule, comment = "c"), now)
        assertEquals(2, back().size)
    }

    @Test fun movingSingleTaskWithdrawsItUntilTheNewDay() {
        val t = add(Repeat.ONCE)
        val now = at("2026-01-05T08:00")
        db.generate(now)
        db.save(t.on(t.schedule.base.copy(start = d("2026-01-08"))), now)
        db.generate(now)
        assertEquals(emptyList<String>(), states(t.id))
        db.generate(at("2026-01-08T04:00"))
        assertEquals(listOf("2026-01-08 ACTIVE"), states(t.id))
    }

    @Test fun movingCommentedTaskKeepsTheComment() {
        val t = add(Repeat.ONCE)
        val now = at("2026-01-05T08:00")
        db.generate(now)
        db.setComment(db.items(now).map { it.task.id }, "line busy")
        db.save(t.on(t.schedule.base.copy(start = d("2026-01-04"))), now) // also covers moving to an earlier day
        db.generate(now)
        assertEquals(listOf("2026-01-05 SKIPPED", "2026-01-04 ACTIVE"), states(t.id))
        assertEquals("line busy", db.tasksOf(t.id).first().comment)
    }

    @Test fun renamingChangesTodaysTaskOnly() {
        val t = add(Repeat.DAYS)
        db.generate(at("2026-01-05T08:00"))
        db.generate(at("2026-01-06T09:00"))
        db.save(t.copy(name = "new"), at("2026-01-06T09:00"))
        assertEquals(listOf("new", "t"), db.tasksOf(t.id).map { it.name })
    }

    @Test fun deletingThreadKeepsItsPastTasks() {
        val t = add(Repeat.DAYS)
        db.generate(at("2026-01-05T08:00"))
        db.generate(at("2026-01-06T09:00"))
        db.deleteThread(t.id, at("2026-01-07T12:00"))
        assertEquals(listOf(State.MISSED), db.history().map { it.state })
        assertEquals(emptyList<Item>(), db.items(at("2026-01-06T09:00")).filter { !it.done })
    }

    @Test fun recoversFromClockSetAhead() {
        val t = add(Repeat.DAYS)
        db.generate(at("2030-01-01T08:00"))
        db.generate(at("2026-01-05T08:00"))
        assertEquals(listOf("2026-01-05 ACTIVE"), states(t.id))

        // What was missed only by the wrong clock is active again, and a tick on a day to come does not stop the days until then.
        db.generate(at("2026-01-08T10:00"))
        db.setState(listOf(db.tasksOf(t.id).first().id), State.DONE, at("2026-01-08T10:00"))
        assertEquals(listOf("2026-01-08 DONE", "2026-01-05 MISSED"), states(t.id))
        db.generate(at("2026-01-05T10:00"))
        assertEquals(listOf("2026-01-08 DONE", "2026-01-05 ACTIVE"), states(t.id))
        assertNull(db.tasksOf(t.id).last().finalAt)
        db.generate(at("2026-01-06T10:00"))
        assertEquals(listOf("2026-01-08 DONE", "2026-01-06 ACTIVE", "2026-01-05 MISSED"), states(t.id))
    }

    @Test fun correctingAFinishedTaskKeepsItsTime() {
        val t = add(Repeat.DAYS)
        db.generate(at("2026-01-05T08:00"))
        fun task() = db.tasksOf(t.id).last()
        assertNull(task().finalAt)
        db.setState(listOf(task().id), State.DONE, at("2026-01-05T10:00"))
        db.setState(listOf(task().id), State.SKIPPED, at("2026-01-09T10:00"))
        assertEquals("SKIPPED 2026-01-05T10:00", "${task().state} ${task().finalAt}")
        db.setState(listOf(task().id), State.ACTIVE, at("2026-01-09T10:00"))
        assertNull(task().finalAt)
        db.setState(listOf(task().id), State.DONE, at("2026-01-09T11:00"))
        assertEquals(at("2026-01-09T11:00"), task().finalAt)
    }

    private val twice = listOf(LocalTime.of(9, 0), LocalTime.of(21, 0))
    private fun slots(threadId: Long) = db.tasksOf(threadId).reversed().map { "${it.date.dayOfMonth} ${it.time} ${it.state}" }

    @Test fun severalTimesGiveSeveralTasksThatReplaceEachOther() {
        val t = add(Repeat.DAYS, times = twice)
        db.generate(at("2026-01-05T08:00"))
        assertEquals(listOf("5 09:00 ACTIVE", "5 21:00 ACTIVE"), slots(t.id))
        db.generate(at("2026-01-05T20:59"))
        assertEquals(listOf("5 09:00 ACTIVE", "5 21:00 ACTIVE"), slots(t.id))
        db.generate(at("2026-01-05T21:00"))
        assertEquals(listOf("5 09:00 MISSED", "5 21:00 ACTIVE"), slots(t.id))
        assertEquals(listOf(false, true), db.items(at("2026-01-05T21:00")).map { it.thread != null })
        db.generate(at("2026-01-06T04:00"))
        assertEquals(listOf("5 09:00 MISSED", "5 21:00 ACTIVE", "6 09:00 ACTIVE", "6 21:00 ACTIVE"), slots(t.id))
        db.generate(at("2026-01-06T09:00"))
        assertEquals(listOf("5 09:00 MISSED", "5 21:00 MISSED", "6 09:00 ACTIVE", "6 21:00 ACTIVE"), slots(t.id))
    }

    @Test fun doneTaskIsNotMissedAndCanBeReopenedUntilReplaced() {
        val t = add(Repeat.DAYS, times = twice)
        db.generate(at("2026-01-05T08:00"))
        db.setState(listOf(db.tasksOf(t.id).last().id), State.DONE, at("2026-01-05T09:30"))
        assertEquals(2, db.items(at("2026-01-05T20:00")).count { it.thread != null })
        assertEquals(emptyMap<Long, Task>(), db.finishedByThread())
        db.generate(at("2026-01-05T22:00"))
        assertEquals(listOf("5 09:00 DONE", "5 21:00 ACTIVE"), slots(t.id))
        assertEquals(1, db.items(at("2026-01-05T22:00")).count { it.thread != null })
        db.setState(listOf(db.tasksOf(t.id).first().id), State.DONE, at("2026-01-05T22:00"))
        assertEquals(LocalTime.of(21, 0), db.finishedByThread()[t.id]?.time)
    }

    @Test fun newThreadHasNotMissedEarlierTimes() {
        val t = add(Repeat.DAYS, times = twice)
        db.generate(at("2026-01-05T22:00"))
        assertEquals(listOf("5 21:00 ACTIVE"), slots(t.id))
        db.generate(at("2026-01-06T22:00")) // the phone was off all day: here the morning was missed
        assertEquals(listOf("5 21:00 MISSED", "6 09:00 MISSED", "6 21:00 ACTIVE"), slots(t.id))
    }

    @Test fun editingTimesUpdatesTodaysTasks() {
        val t = add(Repeat.DAYS, times = twice)
        val now = at("2026-01-05T10:00")
        fun set(vararg hours: Int) {
            db.save(t.on(t.schedule.base.copy(times = hours.map { LocalTime.of(it, 0) })), now)
            db.generate(now)
        }
        db.generate(now)
        db.setState(listOf(db.tasksOf(t.id).last().id), State.DONE, now)
        set(8, 21) // moves the done task instead of asking for it again
        assertEquals(listOf("5 08:00 DONE", "5 21:00 ACTIVE"), slots(t.id))
        set(8, 15, 21)
        assertEquals(listOf("5 08:00 DONE", "5 15:00 ACTIVE", "5 21:00 ACTIVE"), slots(t.id))
        set(8, 15)
        assertEquals(listOf("5 08:00 DONE", "5 15:00 ACTIVE"), slots(t.id))
    }

    @Test fun daysFromTheEndOfTheMonthAreStored() {
        val t = add(Repeat.MONTHDAYS, every = 1L shl LAST_DAY_BIT + 6)
        assertEquals(t.schedule, db.threads().single().schedule)
        db.generate(at("2026-01-24T12:00"))
        assertEquals(emptyList<String>(), slots(t.id))
        db.generate(at("2026-01-25T12:00"))
        assertEquals(listOf("25 09:00 ACTIVE"), slots(t.id))
    }

    @Test fun newTimeForAPassedOneTimeThreadIsToday() {
        val t = add(Repeat.ONCE)
        db.generate(at("2026-01-05T09:00"))
        db.setComment(listOf(db.tasksOf(t.id).single().id), "kept")
        val now = at("2026-01-06T10:00")
        db.save(t.on(t.schedule.base.copy(times = listOf(LocalTime.of(21, 0)))), now)
        db.generate(now)
        assertEquals(listOf("6 21:00 ACTIVE"), slots(t.id))
        assertEquals("kept", db.tasksOf(t.id).single().comment)
        assertEquals(1, db.items(now).count { it.due > now })
    }

    @Test fun severalDates() {
        val seven = listOf(LocalTime.of(7, 0))
        val t = TaskThread(name = "t", schedule = FullSchedule(onDates(mapOf(d("2026-01-05") to twice, d("2026-01-08") to seven))))
        val id = db.save(t, at("2026-01-05T08:00"))
        assertEquals(t.schedule, db.threads().single().schedule)
        db.generate(at("2026-01-05T08:00"))
        assertEquals(listOf("5 09:00 ACTIVE", "5 21:00 ACTIVE"), slots(id))

        // Changing a time moves its task, changing another date touches nothing here.
        val edited = onDates(mapOf(d("2026-01-05") to listOf(LocalTime.of(10, 0), LocalTime.of(21, 0)), d("2026-01-09") to seven))
        db.setState(listOf(db.tasksOf(id).last().id), State.DONE, at("2026-01-05T08:30"))
        db.save(t.copy(id = id).on(edited), at("2026-01-05T08:30"))
        db.generate(at("2026-01-05T08:30"))
        assertEquals(listOf("5 10:00 DONE", "5 21:00 ACTIVE"), slots(id))

        db.setState(listOf(db.tasksOf(id).first().id), State.DONE, at("2026-01-05T22:00"))
        db.generate(at("2026-01-07T12:00")) // nothing today, but the thread still has a date to come
        assertEquals(1, db.threads().size)
        db.generate(at("2026-01-09T04:00"))
        assertEquals("9 07:00 ACTIVE", slots(id).last())
        db.setState(listOf(db.tasksOf(id).first().id), State.DONE, at("2026-01-09T08:00"))
        db.generate(at("2026-01-10T08:00"))
        assertEquals(emptyList<TaskThread>(), db.threads())
        assertEquals(3, db.history().size)
    }

    @Test fun upgradesOneTimeThreadsWithSeveralTimes() {
        val open = add(Repeat.ONCE, times = twice)
        val ticked = add(Repeat.ONCE, times = twice)
        val daily = add(Repeat.DAYS, times = twice)
        db.generate(at("2026-01-05T08:00"))
        db.setState(listOf(db.tasksOf(ticked.id).first().id), State.DONE, at("2026-01-05T08:30"))
        for (table in listOf("block", "thread")) db.writableDatabase.execSQL("ALTER TABLE $table DROP COLUMN deleted_at")
        dropThreadComment()
        toVersion12()
        db.writableDatabase.execSQL("ALTER TABLE thread DROP COLUMN paused_until")
        db.onUpgrade(db.writableDatabase, 6, 17)
        assertEquals(listOf("21:00", "09:00", "09:00 21:00"), db.threads().map { it.schedule.base.times.joinToString(" ") })
        assertEquals(listOf("5 09:00 MISSED", "5 21:00 ACTIVE"), slots(open.id))
        assertEquals(listOf("5 09:00 ACTIVE", "5 21:00 DONE"), slots(ticked.id))
        assertEquals(listOf("5 09:00 ACTIVE", "5 21:00 ACTIVE"), slots(daily.id))
    }

    private fun toVersion12() {
        db.writableDatabase.execSQL("ALTER TABLE thread DROP COLUMN linked")
        db.writableDatabase.execSQL("ALTER TABLE task RENAME COLUMN final_at TO changed_at")
        db.writableDatabase.execSQL("UPDATE task SET changed_at = created_at WHERE changed_at IS NULL")
    }

    private fun dropColumn(column: String) {
        for (table in listOf("block", "thread")) db.writableDatabase.execSQL("ALTER TABLE $table DROP COLUMN $column")
    }

    private fun dropParts() {
        dropColumn("days")
        dropColumn("parts")
    }

    private fun dropThreadComment() {
        dropParts()
        db.writableDatabase.execSQL("ALTER TABLE thread DROP COLUMN comment")
        db.writableDatabase.execSQL("ALTER TABLE task DROP COLUMN comment_synced")
    }

    @Test fun upgradesToThreadComments() {
        val t = add(Repeat.DAYS, times = twice)
        db.generate(at("2026-01-05T08:00"))
        db.setComment(listOf(db.tasksOf(t.id).first().id), "own")
        db.deleteThread(add(Repeat.DAYS).id, at("2026-01-05T08:00"))
        dropThreadComment()
        toVersion12()
        db.writableDatabase.execSQL("ALTER TABLE thread DROP COLUMN paused_until")
        db.onUpgrade(db.writableDatabase, 8, 17)
        assertEquals(1, db.deletions().size)
        db.save(db.threads().single().copy(comment = "new"), at("2026-01-05T08:00"))
        assertEquals(listOf("own", "new"), db.tasksOf(t.id).map { it.comment })
    }

    @Test fun daysOfMonthsAndYears() {
        val monthly = add(Repeat.MONTHS, start = "2026-01-31", every = 2)
        val both = add(Repeat.MONTHS).let { it.on(together(listOf(it.schedule.base, it.schedule.base.copy(start = d("2026-01-20"))))) }
        db.save(both, at("2026-01-05T08:00"))
        db.writableDatabase.execSQL("UPDATE thread SET parts = replace(parts, ' ;', ';')") // as version 10 wrote them
        dropColumn("days")
        toVersion12()
        db.writableDatabase.execSQL("ALTER TABLE thread DROP COLUMN paused_until")
        db.onUpgrade(db.writableDatabase, 10, 17)
        assertEquals(listOf(monthly, both), db.threads())
        assertEquals(d("2026-03-31"), db.threads().first().schedule.base.nextAfter(d("2026-01-31")))

        val months = monthly.schedule.base.copy(monthDays = 1L shl LAST_DAY_BIT)
        val year = Schedule(nine, d("2026-01-05"), Repeat.YEARDAYS, yearDays = setOf(MonthDay.of(2, 29), MonthDay.of(12, 24)))
        for (schedule in listOf(months, year, together(listOf(months, months.copy(monthDays = 1))), together(listOf(year, year.copy(yearDays = setOf(MonthDay.of(1, 1))))))) {
            db.save(monthly.on(schedule), at("2026-01-05T08:00"))
            assertEquals(schedule, db.threads().first().schedule.base)
        }
    }

    private fun thread(id: Long) = db.threads().single { it.id == id }

    @Test fun exceptionsAreTasksInAdvance() {
        val t = add(Repeat.DAYS).copy(comment = "all")
        val morning = at("2026-01-05T09:00")
        db.save(t, morning)
        db.generate(morning)
        db.save(t.with(exceptions = mapOf(d("2026-01-07") to listOf(newTask(d("2026-01-07"), LocalTime.of(12, 0)), newTask(d("2026-01-07"), LocalTime.of(18, 0), comment = "own")), d("2026-01-08") to emptyList())), morning)
        val (noon, evening) = thread(t.id).schedule.exceptions.getValue(d("2026-01-07"))
        assertEquals(listOf("all", "own"), listOf(noon.comment, evening.comment))
        assertEquals(emptyList<Task>(), thread(t.id).schedule.exceptions[d("2026-01-08")])

        // They are not listed before their day, and today goes on as if they were not there.
        db.generate(morning)
        assertEquals(listOf(d("2026-01-05")), db.items(morning).map { it.task.date })
        db.setState(db.items(morning).map { it.task.id }, State.DONE, morning)
        assertEquals(State.DONE, db.finishedByThread(d("2026-01-05"))[t.id]?.state)
        db.save(thread(t.id).copy(name = "new", comment = "both"), morning) // reaches today's finished task and those to come
        assertEquals(listOf("new", "new", "new"), db.tasksOf(t.id).map { it.name })
        assertEquals(listOf("own", "both", "both"), db.tasksOf(t.id).map { it.comment })

        // The same tasks appear, in place of the scheduled one.
        db.generate(at("2026-01-06T09:00"))
        assertEquals(listOf(d("2026-01-06")), db.items(at("2026-01-07T03:59")).map { it.task.date })
        db.generate(at("2026-01-07T04:00"))
        assertEquals(setOf(noon.id, evening.id), db.items(at("2026-01-07T04:00")).map { it.task }.filter { it.date == d("2026-01-07") }.map { it.id }.toSet())
        db.generate(at("2026-01-07T18:00"))
        assertEquals(listOf("5 09:00 DONE", "6 09:00 MISSED", "7 12:00 MISSED", "7 18:00 ACTIVE"), slots(t.id))
        db.setState(listOf(evening.id), State.DONE, at("2026-01-07T19:00"))
        assertEquals(evening.id, db.finishedByThread(d("2026-01-07"))[t.id]?.id)
        db.generate(at("2026-01-08T12:00")) // no tasks on this day
        assertEquals(4, slots(t.id).size)
        db.generate(at("2026-01-09T04:00"))
        assertEquals("9 09:00 ACTIVE", slots(t.id).last())
    }

    @Test fun changingAndEndingExceptions() {
        val now = at("2026-01-05T08:00")
        val t = add(Repeat.DAYS)
        db.save(t.with(exceptions = mapOf(d("2026-01-06") to listOf(newTask(d("2026-01-06"), LocalTime.of(12, 0)), newTask(d("2026-01-06"), LocalTime.of(18, 0), comment = "own")))), now)
        val (noon, evening) = thread(t.id).schedule.exceptions.getValue(d("2026-01-06"))
        val changed = noon.copy(time = LocalTime.of(13, 0), comment = "c", commentSynced = false)
        db.save(thread(t.id).with(exceptions = mapOf(d("2026-01-06") to listOf(changed))), now)
        assertEquals(listOf(changed), db.tasksOf(t.id))
        db.save(thread(t.id).on(Schedule(twice, d("2026-01-05"), Repeat.WEEKDAYS, 0b1)), now) // a new schedule leaves them
        assertEquals(listOf(changed), db.tasksOf(t.id))
        db.save(t.with(exceptions = emptyMap()), now)
        assertEquals(emptyList<Task>(), db.tasksOf(t.id))

        // Ended on its day, the task gets the regular time back.
        db.generate(now)
        val today = db.tasksOf(t.id).single()
        db.save(t.with(exceptions = mapOf(today.date to listOf(today.copy(time = LocalTime.of(20, 0))))), now)
        db.generate(now)
        assertEquals(listOf("5 20:00 ACTIVE"), slots(t.id))
        db.save(t, now)
        db.generate(now)
        assertEquals(listOf("5 09:00 ACTIVE"), slots(t.id))
        assertEquals(today.id, db.tasksOf(t.id).single().id)

        // One-time tasks have none.
        db.save(t.with(exceptions = mapOf(d("2026-01-06") to listOf(newTask(d("2026-01-06"), LocalTime.of(12, 0))))), now)
        db.save(thread(t.id).on(Schedule(nine, d("2026-01-05"))), now)
        assertEquals(listOf("5 09:00 ACTIVE"), slots(t.id))
        assertEquals(emptyMap<LocalDate, List<Task>>(), thread(t.id).schedule.exceptions)
    }

    @Test fun commentedDatesFollowTheSchedule() {
        val now = at("2026-01-05T10:00")
        val new = TaskThread(name = "t", schedule = FullSchedule(onDates(mapOf(d("2026-01-05") to twice, d("2026-01-08") to twice))), comment = "all")
        fun task(date: String) = newTask(d(date), LocalTime.of(9, 0), now, "own")
        val id = db.save(new.with(exceptions = listOf("2026-01-05", "2026-01-08", "2026-01-09").associate { d(it) to listOf(task(it)) }), now)
        db.generate(now)
        fun all() = db.tasksOf(id).reversed().map { "${it.date.dayOfMonth} ${it.time} ${it.comment}" }
        assertEquals(listOf("5 09:00 own", "5 21:00 all", "8 09:00 own", "8 21:00 all"), all()) // the 9th is not in the schedule
        db.save(thread(id), now) // today's stay when the day is no longer an exception
        assertEquals(setOf(d("2026-01-08")), thread(id).schedule.exceptions.keys)
        assertEquals(4, all().size)

        val times = nine + LocalTime.of(15, 0)
        db.save(thread(id).on(onDates(mapOf(d("2026-01-05") to times, d("2026-01-08") to times))), now)
        db.generate(now)
        assertEquals(listOf("5 09:00 own", "5 15:00 all", "8 09:00 own", "8 15:00 all"), all())
        db.save(thread(id).on(onDates(mapOf(d("2026-01-05") to times))), now)
        assertEquals(listOf("5 09:00 own", "5 15:00 all"), all())
    }

    @Test fun threadWithCommentedDatesGoesAfterTheLastOne() {
        val new = TaskThread(name = "t", schedule = FullSchedule(onDates(mapOf(d("2026-01-05") to nine, d("2026-01-08") to nine))))
        val id = db.save(new.with(exceptions = mapOf(d("2026-01-08") to listOf(newTask(d("2026-01-08"), nine.single(), comment = "own")))), at("2026-01-05T08:00"))
        db.generate(at("2026-01-05T08:00"))
        db.setState(listOf(db.tasksOf(id).last().id), State.DONE, at("2026-01-05T10:00"))
        db.generate(at("2026-01-07T08:00")) // one is still to come
        assertEquals(1, db.threads().size)
        db.setState(listOf(db.tasksOf(id).first().id), State.DONE, at("2026-01-08T10:00"))
        db.generate(at("2026-01-09T08:00"))
        assertEquals(emptyList<TaskThread>(), db.threads())
        assertEquals(2, db.history().size)
    }

    @Test fun flexibleTiming() {
        val old = add(Repeat.DAYS)
        dropParts()
        toVersion12()
        db.writableDatabase.execSQL("ALTER TABLE thread DROP COLUMN paused_until")
        db.onUpgrade(db.writableDatabase, 9, 17)
        assertEquals(old, db.threads().single())

        // Monday at 9 and 21, Tuesday at 21
        val parts = listOf(Schedule(twice, d("2026-01-05"), Repeat.WEEKDAYS, 0b1), Schedule(listOf(LocalTime.of(21, 0)), d("2026-01-05"), Repeat.WEEKDAYS, 0b10))
        val edited = old.on(together(parts)).copy(comment = "c")
        db.save(edited, at("2026-01-05T08:00"))
        assertEquals(edited, db.threads().single())
        db.generate(at("2026-01-05T08:00"))
        db.generate(at("2026-01-06T04:00"))
        db.generate(at("2026-01-10T12:00"))
        assertEquals(listOf("5 09:00 MISSED", "5 21:00 MISSED", "6 21:00 ACTIVE"), slots(old.id))
        val block = db.save(Block(name = "b", schedule = together(parts)), at("2026-01-05T08:00"))
        assertEquals(together(parts), db.blocks().single { it.id == block }.schedule)
    }

    @Test fun tasksFollowTheCommentOfTheirThread() {
        fun comments(id: Long) = db.tasksOf(id).joinToString(" ") { it.comment + if (it.commentSynced) "" else "!" }
        val t = add(Repeat.DAYS, times = twice)
        val now = at("2026-01-06T10:00")
        db.save(t.copy(comment = "a"), at("2026-01-05T08:00"))
        db.generate(at("2026-01-05T08:00"))
        db.setState(db.tasksOf(t.id).map { it.id }, State.DONE, at("2026-01-05T22:00"))
        db.generate(now)
        assertEquals("a a a a", comments(t.id))
        db.setComment(listOf(db.tasksOf(t.id).first().id), "a") // saved without a change
        db.setComment(listOf(db.tasksOf(t.id)[1].id), "own")
        db.save(t.copy(comment = "b"), now)
        assertEquals("b own! a a", comments(t.id)) // finished days stay as they were

        // Only an own comment keeps a withdrawn task.
        db.save(t.on(Schedule(nine, d("2026-01-20"), Repeat.DAYS)).copy(comment = "b"), now)
        assertEquals("own! a a", comments(t.id))
    }

    @Test fun blocksOnlyGroup() {
        val t = add(Repeat.DAYS)
        val block = addBlock("b")
        db.setBlock(t.id, block.id)
        assertEquals(t.copy(blockId = block.id), db.threads().single())
        db.deleteBlock(block.id, at("2026-01-05T12:00"))
        assertEquals(t, db.threads().single())
        assertEquals(emptyList<Block>(), db.blocks())

        db.save(t.copy(name = "renamed"), at("2026-01-05T12:00")) // must not forget the deleted block
        db.restore(db.deletions().single())
        assertEquals(block.id, db.threads().single().blockId)
        assertEquals(emptyList<Deletion>(), db.deletions())
    }

    @Test fun lateTicksStayListedAfterTheDayBegins() {
        val t = add(Repeat.DAYS, times = listOf(LocalTime.of(21, 0)))
        db.generate(at("2026-01-05T21:00"))
        db.setState(listOf(db.tasksOf(t.id).single().id), State.DONE, at("2026-01-06T03:10"))
        db.generate(at("2026-01-06T04:00"))
        assertEquals(listOf(State.DONE, State.ACTIVE), db.items(at("2026-01-06T04:00")).map { it.task.state })
        assertEquals(1, db.history(recentSince(at("2026-01-06T04:00"))).size)
        assertEquals(0, db.history(recentSince(at("2026-01-07T04:00"))).size)
        assertEquals(1, db.history().size)
        assertEquals(listOf(State.ACTIVE), db.items(at("2026-01-07T04:00")).map { it.task.state })
    }

    @Test fun deletedThreadCanBeRestored() {
        val t = add(Repeat.DAYS, times = twice)
        val now = at("2026-01-05T12:00")
        db.generate(at("2026-01-05T08:00"))
        db.setState(listOf(db.tasksOf(t.id).first().id), State.DONE, now)
        db.deleteThread(t.id, now)
        db.generate(at("2026-01-05T22:00")) // nothing is missed or generated while it is deleted
        assertEquals(listOf("5 09:00 ACTIVE", "5 21:00 DONE"), slots(t.id))
        assertEquals(listOf(State.DONE), db.items(now).map { it.task.state })
        assertEquals(1, db.history().size)
        assertEquals(Deletion(t.id, "t", false, now), db.deletions().single())

        db.restore(db.deletions().single())
        db.generate(at("2026-01-06T04:00"))
        assertEquals(listOf("5 09:00 MISSED", "5 21:00 DONE", "6 09:00 ACTIVE", "6 21:00 ACTIVE"), slots(t.id))
        assertEquals(listOf(State.MISSED, State.DONE), db.history().map { it.state })
    }

    @Test fun taskCanFollowTheCommentAgain() {
        val now = at("2026-01-05T08:00")
        val t = add(Repeat.DAYS).copy(comment = "a")
        db.save(t, now)
        db.generate(now)
        val id = db.tasksOf(t.id).single().id
        db.setComment(listOf(id), "own")
        db.followComment(id)
        db.save(t.copy(comment = "b"), now)
        assertEquals("b", db.tasksOf(t.id).single().comment)
    }

    @Test fun onlyLinkedThreadsFollowTheirBlock() {
        val now = at("2026-01-05T08:00")
        val block = addBlock("b")
        fun thread(schedule: Schedule, linked: Boolean) = db.save(TaskThread(name = "t", blockId = block.id, schedule = FullSchedule(schedule, linked)), now)
        val linked = thread(block.schedule, linked = true)
        val equal = thread(block.schedule, linked = false)
        val noon = thread(block.schedule.copy(times = listOf(LocalTime.NOON)), linked = false)
        val before = db.threads().associate { it.id to it.schedule.base }
        fun schedules() = db.threads().associate { it.id to it.schedule.base }

        val dates = onDates(mapOf(d("2026-01-06") to nine, d("2026-01-08") to nine))
        db.save(block.copy(name = "c", schedule = dates), now)
        assertEquals(before + (linked to dates), schedules())
        assertEquals(listOf("c"), db.blocks().map { it.name })

        // The block passes through the schedule that one has on its own, which does not take it along.
        db.save(block.copy(schedule = before.getValue(noon)), now)
        val evening = block.schedule.copy(times = listOf(LocalTime.of(21, 0)))
        db.save(block.copy(schedule = evening), now)
        assertEquals(before + (linked to evening), schedules())
        assertEquals(before[equal], schedules()[equal])
    }

    @Test fun movingToAnotherBlockEndsTheLink() {
        val (a, b) = listOf("a", "b").map { addBlock(it) }
        val id = db.save(TaskThread(name = "t", blockId = a.id, schedule = FullSchedule(a.schedule, linked = true)), at("2026-01-05T08:00"))
        db.setBlock(id, a.id)
        assertEquals(true, thread(id).schedule.linked)
        db.setBlock(id, b.id)
        assertEquals(b.id to false, thread(id).let { it.blockId to it.schedule.linked })
        db.setBlock(id, null)
        assertNull(thread(id).blockId)
    }

    @Test fun upgradeLinksThreadsWithTheScheduleOfTheirBlock() {
        val block = addBlock("b")
        val same = add(Repeat.DAYS, start = "2026-01-02")
        val otherTime = add(Repeat.DAYS, times = twice)
        val otherDays = add(Repeat.DAYS, every = 3)
        for (t in listOf(same, otherTime, otherDays)) db.setBlock(t.id, block.id)
        val outside = add(Repeat.DAYS)
        db.writableDatabase.execSQL("ALTER TABLE thread DROP COLUMN linked")
        db.writableDatabase.execSQL("ALTER TABLE task DROP COLUMN snoozed_until")
        db.writableDatabase.execSQL("ALTER TABLE thread DROP COLUMN paused_until")
        db.writableDatabase.execSQL("ALTER TABLE task DROP COLUMN paused")
        db.onUpgrade(db.writableDatabase, 13, 17)
        assertEquals(listOf(same.id), db.threads().filter { it.schedule.linked }.map { it.id })
        assertEquals(4, db.threads().size)
        assertEquals(outside, thread(outside.id))
    }

    @Test fun snoozedTaskIsDueLaterOrMissed() {
        val t = add(Repeat.DAYS)
        val now = at("2026-01-05T10:00")
        db.generate(now)
        val id = db.tasksOf(t.id).single().id
        db.snooze(id, at("2026-01-05T11:00"))
        db.generate(now)
        assertEquals(at("2026-01-05T11:00"), db.items(now).single().due)
        db.save(t.copy(name = "new", comment = "c"), now)
        assertEquals(at("2026-01-05T11:00"), db.items(now).single().due)
        db.snooze(id, null)
        assertEquals(at("2026-01-05T09:00"), db.items(now).single().due)
        // A later time in the schedule replaces it, and the next task makes it missed.
        db.snooze(id, at("2026-01-08T09:00"))
        db.save(t.on(t.schedule.base.copy(times = listOf(LocalTime.of(12, 0)))), now)
        assertEquals(at("2026-01-05T12:00"), db.items(now).single().due)
        db.snooze(id, at("2026-01-08T09:00"))
        db.generate(at("2026-01-06T11:59"))
        assertEquals(listOf("2026-01-06 ACTIVE", "2026-01-05 ACTIVE"), states(t.id))
        db.generate(at("2026-01-06T12:00"))
        assertEquals(listOf("2026-01-06 ACTIVE", "2026-01-05 MISSED"), states(t.id))
    }

    @Test fun exceptionKeepsItsSnoozeUntilItsTimeChanges() {
        val now = at("2026-01-05T10:00")
        val t = add(Repeat.DAYS)
        db.save(t.with(exceptions = mapOf(d("2026-01-05") to listOf(newTask(d("2026-01-05"), LocalTime.of(8, 0))))), now)
        fun task() = thread(t.id).schedule.exceptions.getValue(d("2026-01-05")).single()
        db.snooze(task().id, at("2026-01-05T20:00"))
        fun change(task: Task) = db.save(thread(t.id).with(exceptions = mapOf(task.date to listOf(task))), now)
        change(task().copy(comment = "own", commentSynced = false))
        assertEquals("own 2026-01-05T20:00", "${task().comment} ${task().snoozedUntil}")
        change(task().copy(time = LocalTime.of(9, 0)))
        assertEquals("09:00 null", "${task().time} ${task().snoozedUntil}")
    }

    @Test fun emptyCommentFollowsTheThreadAgain() {
        val t = add(Repeat.DAYS)
        db.save(t.copy(comment = "all"), at("2026-01-05T08:00"))
        db.generate(at("2026-01-05T08:00"))
        val id = db.tasksOf(t.id).single().id
        db.setComment(listOf(id), "own")
        db.setComment(listOf(id), "")
        assertEquals("all", db.tasksOf(t.id).single().comment)
        db.save(t.copy(comment = "new"), at("2026-01-05T08:00"))
        assertEquals("new", db.tasksOf(t.id).single().comment)
    }

    @Test fun pauseSkipsTasksUntilItsEnd() {
        val t = add(Repeat.DAYS)
        db.generate(at("2026-01-05T08:00"))
        db.save(t.pausedUntil("2026-01-08"), at("2026-01-05T10:00"))
        db.generate(at("2026-01-05T10:00"))
        assertEquals(listOf("2026-01-05 SKIPPED"), states(t.id))
        db.generate(at("2026-01-06T03:59"))
        db.generate(at("2026-01-06T04:00"))
        assertEquals(at("2026-01-06T04:00"), db.tasksOf(t.id).first().finalAt)
        db.generate(at("2026-01-07T12:00"))
        db.generate(at("2026-01-08T04:00"))
        assertEquals(listOf("2026-01-08 ACTIVE", "2026-01-07 SKIPPED", "2026-01-06 SKIPPED", "2026-01-05 SKIPPED"), states(t.id))
        assertEquals(d("2026-01-08"), thread(t.id).schedule.pausedUntil)
    }

    @Test fun endingAPauseBringsBackOnlyTheTasksOfToday() {
        val t = add(Repeat.DAYS)
        fun save(until: String?, now: LocalDateTime) {
            db.save(thread(t.id).pausedUntil(until), now)
            db.generate(now)
        }
        save("2026-01-20", at("2026-01-05T08:00"))
        db.generate(at("2026-01-06T04:00"))
        save(null, at("2026-01-06T12:00"))
        assertEquals(listOf("2026-01-06 ACTIVE", "2026-01-05 SKIPPED"), states(t.id))
        // What the user made of it stays, and a skipped one can be made active.
        db.setState(listOf(db.tasksOf(t.id).first().id), State.DONE, at("2026-01-06T12:00"))
        save("2026-01-20", at("2026-01-06T13:00"))
        db.generate(at("2026-01-07T04:00"))
        db.setState(listOf(db.tasksOf(t.id).first().id), State.ACTIVE, at("2026-01-07T05:00"))
        db.generate(at("2026-01-07T10:00"))
        assertEquals(listOf("2026-01-07 ACTIVE", "2026-01-06 DONE", "2026-01-05 SKIPPED"), states(t.id))
    }

    @Test fun pauseIsNotSharedAndCoversExceptions() {
        val block = addBlock("b")
        fun thread() = db.save(TaskThread(name = "t", blockId = block.id, schedule = FullSchedule(block.schedule, linked = true)), at("2026-01-05T08:00"))
        val (paused, other) = thread() to thread()
        db.save(thread(paused).pausedUntil("2026-01-07").with(mapOf(d("2026-01-06") to listOf(newTask(d("2026-01-06"), LocalTime.NOON)))), at("2026-01-05T08:00"))
        db.save(block.copy(schedule = block.schedule.copy(times = listOf(LocalTime.of(10, 0)))), at("2026-01-05T08:00"))
        db.generate(at("2026-01-05T08:00"))
        assertEquals(listOf(d("2026-01-07"), null), listOf(paused, other).map { thread(it).schedule.pausedUntil })
        assertEquals(thread(other).schedule.base, thread(paused).schedule.base)
        // The exception exists in advance, but is skipped only when its day begins.
        assertEquals(listOf("2026-01-06 ACTIVE", "2026-01-05 SKIPPED"), states(paused))
        db.generate(at("2026-01-06T04:00"))
        assertEquals(listOf("2026-01-06 SKIPPED", "2026-01-05 SKIPPED"), states(paused))
        assertEquals(listOf("2026-01-06 ACTIVE", "2026-01-05 ACTIVE"), states(other))
        db.save(thread(paused).on(Schedule(nine, d("2026-01-06"))), at("2026-01-06T05:00"))
        assertNull(thread(paused).schedule.pausedUntil)
    }

    @Test fun upgradesVersion16() {
        val t = add(Repeat.DAYS)
        db.generate(at("2026-01-05T08:00"))
        db.writableDatabase.execSQL("ALTER TABLE thread DROP COLUMN paused_until")
        db.writableDatabase.execSQL("ALTER TABLE task DROP COLUMN paused")
        db.onUpgrade(db.writableDatabase, 16, 17)
        assertEquals(t, thread(t.id))
        db.save(t.pausedUntil("2026-01-08"), at("2026-01-05T10:00"))
        db.generate(at("2026-01-05T10:00"))
        assertEquals(listOf("2026-01-05 SKIPPED"), states(t.id))
    }

    @Test fun upgradesVersion15() {
        val t = add(Repeat.DAYS)
        addBlock("b")
        db.generate(at("2026-01-05T08:00"))
        db.writableDatabase.execSQL("ALTER TABLE block ADD COLUMN empty_since TEXT")
        db.writableDatabase.execSQL("ALTER TABLE task DROP COLUMN snoozed_until")
        db.writableDatabase.execSQL("ALTER TABLE thread DROP COLUMN paused_until")
        db.writableDatabase.execSQL("ALTER TABLE task DROP COLUMN paused")
        db.onUpgrade(db.writableDatabase, 15, 17)
        assertNull(db.tasksOf(t.id).single().snoozedUntil)
        addBlock("c")
        assertEquals(listOf("b", "c"), db.blocks().map { it.name })
    }

    @Test fun finishedTasksKnowTheirBlockAndWhenTheirThreadWasDeleted() {
        val block = addBlock("b").id
        val t = add(Repeat.DAYS, times = twice)
        db.setBlock(t.id, block)
        db.generate(at("2026-01-05T09:00"))
        db.setState(listOf(db.tasksOf(t.id).last().id), State.DONE, at("2026-01-05T10:00"))
        db.generate(at("2026-01-05T21:00"))
        fun done() = db.items(at("2026-01-05T21:00")).single { it.done }
        assertEquals(listOf(null, block, null), listOf(done().thread, done().block?.id, done().deletedAt)) // replaced by the one at 21:00
        db.deleteThread(t.id, at("2026-01-05T21:30"))
        assertEquals(at("2026-01-05T21:30"), done().deletedAt)
    }

    @Test fun movingBlocks() {
        val (a, b, c) = listOf("a", "b", "c").map { addBlock(it).id }
        fun order() = db.blocks().joinToString("") { it.name }
        db.moveBlock(a, c)
        assertEquals("bca", order())
        db.moveBlock(a, b)
        assertEquals("abc", order())
        db.moveBlock(b, b)
        assertEquals("abc", order())
        db.moveBlock(c, a)
        addBlock("d")
        assertEquals("cabd", order())
    }

    @Test fun upgradesVersion3() {
        context.deleteDatabase("old.db")
        context.openOrCreateDatabase("old.db", 0, null).use {
            it.execSQL("CREATE TABLE block(id INTEGER PRIMARY KEY, name TEXT NOT NULL, time TEXT NOT NULL)")
            it.execSQL(
                "CREATE TABLE thread(id INTEGER PRIMARY KEY, name TEXT NOT NULL, block_id INTEGER REFERENCES block(id), " +
                    "time TEXT NOT NULL, start TEXT NOT NULL, repeat TEXT NOT NULL, every INTEGER NOT NULL)"
            )
            it.execSQL(
                "CREATE TABLE task(id INTEGER PRIMARY KEY, thread_id INTEGER REFERENCES thread(id) ON DELETE SET NULL, name TEXT NOT NULL, " +
                    "date TEXT NOT NULL, state TEXT NOT NULL, comment TEXT NOT NULL, created_at TEXT NOT NULL, changed_at TEXT NOT NULL)"
            )
            it.execSQL("INSERT INTO block VALUES(3, 'Evening', '21:00'), (4, 'Morning', '08:00')")
            it.execSQL("INSERT INTO thread VALUES(7, 'Floss', 3, '09:00', '2026-01-05', 'DAYS', 1), (8, 'Call', NULL, '10:00', '2026-01-05', 'ONCE', 1)")
            it.execSQL("INSERT INTO task VALUES(1, 7, 'Floss', '2026-01-05', 'DONE', 'ok', '2026-01-05T04:00', '2026-01-05T12:00')")
            it.version = 3
        }
        Db(context, "old.db").use { upgraded ->
            assertEquals(listOf(3L to LocalTime.of(21, 0), null to LocalTime.of(10, 0)), upgraded.threads().map { it.blockId to it.schedule.base.times.single() })
            assertEquals(listOf("Morning" to Repeat.ONCE, "Evening" to Repeat.DAYS), upgraded.blocks().map { it.name to it.schedule.repeat })
            assertEquals(upgraded.threads().first().schedule.base, upgraded.blocks().last().schedule)
            assertEquals("ok 21:00", upgraded.tasksOf(7).single().let { "${it.comment} ${it.time}" })
            upgraded.deleteThread(7, at("2026-01-07T12:00")) // foreign keys must be back on
            assertEquals(1, upgraded.history().size)
        }
    }

    @Test fun upgradesOldDatabases() {
        for (old in 1..2) {
            context.deleteDatabase("old.db")
            context.openOrCreateDatabase("old.db", 0, null).use {
                it.execSQL("CREATE TABLE block(id INTEGER PRIMARY KEY, name TEXT NOT NULL, time TEXT NOT NULL)")
                it.execSQL(
                    "CREATE TABLE task(id INTEGER PRIMARY KEY, name TEXT NOT NULL, block_id INTEGER REFERENCES block(id), " +
                        "time TEXT NOT NULL, start TEXT NOT NULL, repeat TEXT NOT NULL, every INTEGER NOT NULL)"
                )
                it.execSQL(
                    "CREATE TABLE log(task_id INTEGER NOT NULL REFERENCES task(id) ON DELETE CASCADE, date TEXT NOT NULL, " +
                        "skipped INTEGER NOT NULL DEFAULT 0, comment TEXT NOT NULL DEFAULT ''" +
                        (if (old == 2) ", done_at TEXT NOT NULL" else "") + ", PRIMARY KEY(task_id, date))"
                )
                it.execSQL("INSERT INTO block VALUES(1, 'Evening', '21:00')")
                it.execSQL("INSERT INTO task VALUES(7, 'Floss', 1, '09:00', '2026-01-05', 'DAYS', 1)")
                it.execSQL("INSERT INTO log VALUES(7, '2026-01-05', 1, 'ill'" + (if (old == 2) ", '2026-01-05T12:00'" else "") + ")")
                it.version = old
            }
            Db(context, "old.db").use { upgraded ->
                upgraded.generate(at("2026-01-06T08:00"))
                assertEquals(1L to LocalTime.of(21, 0), upgraded.threads().single().let { it.blockId to it.schedule.base.times.single() })
                val (new, past) = upgraded.tasksOf(7)
                assertEquals("Floss 2026-01-06 ACTIVE", "${new.name} ${new.date} ${new.state}")
                assertEquals("Floss 2026-01-05 SKIPPED ill 2026-01-05T12:00", "${past.name} ${past.date} ${past.state} ${past.comment} ${past.finalAt}")
                upgraded.deleteThread(7, at("2026-01-07T12:00")) // the foreign keys must have survived the rename
                assertEquals(1, upgraded.history().size)
            }
        }
    }
}
