package app.todo

import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime

/** One finished occurrence of a task: due on [date], ticked at [doneAt]. */
data class Log(val taskId: Long, val date: LocalDate, val skipped: Boolean, val comment: String, val doneAt: LocalDateTime)

private const val LOG_COLUMNS = "log.task_id, log.date, log.skipped, log.comment, log.done_at"

/** A task's current occurrence. [log] is null until it is ticked. */
data class Item(val task: Task, val block: Block?, val date: LocalDate, val log: Log?) {
    val time: LocalTime get() = block?.time ?: task.time
    val due: LocalDateTime get() = date.atTime(time)
    val key get() = task.id to date
}

// shortcut: queries run on the main thread, move them off it if the list ever reaches many thousands of tasks
class Db private constructor(context: Context) : SQLiteOpenHelper(context, "todo.db", null, 2) {
    companion object {
        private var instance: Db? = null
        fun get(context: Context) = instance ?: Db(context.applicationContext).also { instance = it }
    }

    override fun onConfigure(db: SQLiteDatabase) = db.setForeignKeyConstraintsEnabled(true)

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE block(id INTEGER PRIMARY KEY, name TEXT NOT NULL, time TEXT NOT NULL)")
        db.execSQL(
            "CREATE TABLE task(id INTEGER PRIMARY KEY, name TEXT NOT NULL, block_id INTEGER REFERENCES block(id), " +
                "time TEXT NOT NULL, start TEXT NOT NULL, repeat TEXT NOT NULL, every INTEGER NOT NULL)"
        )
        db.execSQL(
            "CREATE TABLE log(task_id INTEGER NOT NULL REFERENCES task(id) ON DELETE CASCADE, date TEXT NOT NULL, " +
                "skipped INTEGER NOT NULL DEFAULT 0, comment TEXT NOT NULL DEFAULT '', done_at TEXT NOT NULL, PRIMARY KEY(task_id, date))"
        )
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        // Version 1 did not store when a task was ticked; noon on its due day is the best guess.
        db.execSQL("ALTER TABLE log ADD COLUMN done_at TEXT NOT NULL DEFAULT ''")
        db.execSQL("UPDATE log SET done_at = date || 'T12:00'")
    }

    private fun <T> query(sql: String, vararg args: String, read: (Cursor) -> T): List<T> =
        readableDatabase.rawQuery(sql, args).use { c -> buildList { while (c.moveToNext()) add(read(c)) } }

    fun blocks() = query("SELECT id, name, time FROM block ORDER BY time, id") {
        Block(it.getLong(0), it.getString(1), LocalTime.parse(it.getString(2)))
    }

    fun tasks() = query("SELECT id, name, block_id, time, start, repeat, every FROM task ORDER BY id") {
        Task(
            it.getLong(0), it.getString(1), if (it.isNull(2)) null else it.getLong(2), LocalTime.parse(it.getString(3)),
            LocalDate.parse(it.getString(4)), Repeat.valueOf(it.getString(5)), it.getInt(6),
        )
    }

    private fun readLog(c: Cursor) =
        Log(c.getLong(0), LocalDate.parse(c.getString(1)), c.getInt(2) == 1, c.getString(3), LocalDateTime.parse(c.getString(4)))

    fun history(taskId: Long) =
        query("SELECT $LOG_COLUMNS FROM log WHERE task_id = ? ORDER BY date DESC", "$taskId", read = ::readLog)

    /** Everything ticked at or after [time], newest first. */
    fun tickedSince(time: LocalDateTime): List<Pair<Task, Log>> {
        val tasks = tasks().associateBy { it.id }
        return query("SELECT $LOG_COLUMNS FROM log WHERE done_at >= ? ORDER BY done_at DESC", "$time", read = ::readLog)
            .map { tasks.getValue(it.taskId) to it }
    }

    /** The current occurrence of every task that has one, ticked or not. */
    fun items(now: LocalDateTime): List<Item> {
        val blocks = blocks().associateBy { it.id }
        return tasks().mapNotNull { task ->
            val block = blocks[task.blockId]
            val date = task.current(now, block?.time ?: task.time) ?: return@mapNotNull null
            val log = query(
                "SELECT $LOG_COLUMNS FROM log WHERE task_id = ? AND date = ?", "${task.id}", "$date", read = ::readLog,
            ).firstOrNull()
            Item(task, block, date, log)
        }
    }

    fun save(block: Block): Long = put("block", block.id, ContentValues().apply {
        put("name", block.name)
        put("time", "${block.time}")
    })

    fun save(task: Task): Long = put("task", task.id, ContentValues().apply {
        put("name", task.name)
        put("block_id", task.blockId)
        put("time", "${task.time}")
        put("start", "${task.start}")
        put("repeat", task.repeat.name)
        put("every", task.every)
    })

    private fun put(table: String, id: Long, values: ContentValues): Long {
        if (id == 0L) return writableDatabase.insertOrThrow(table, null, values)
        writableDatabase.update(table, values, "id = ?", arrayOf("$id"))
        return id
    }

    fun deleteTask(id: Long) = writableDatabase.delete("task", "id = ?", arrayOf("$id"))

    /** Keeps the block's tasks, which take over its time. */
    fun deleteBlock(block: Block) = transaction {
        execSQL("UPDATE task SET block_id = NULL, time = ? WHERE block_id = ?", arrayOf<Any>("${block.time}", block.id))
        execSQL("DELETE FROM block WHERE id = ?", arrayOf<Any>(block.id))
    }

    fun saveLogs(logs: List<Log>) = transaction {
        for (log in logs) execSQL(
            "INSERT OR REPLACE INTO log(task_id, date, skipped, comment, done_at) VALUES(?, ?, ?, ?, ?)",
            arrayOf<Any>(log.taskId, "${log.date}", if (log.skipped) 1 else 0, log.comment, "${log.doneAt}"),
        )
    }

    fun deleteLogs(keys: Collection<Pair<Long, LocalDate>>) = transaction {
        for ((id, date) in keys) execSQL("DELETE FROM log WHERE task_id = ? AND date = ?", arrayOf<Any>(id, "$date"))
    }

    private fun transaction(body: SQLiteDatabase.() -> Unit) = writableDatabase.run {
        beginTransaction()
        try {
            body()
            setTransactionSuccessful()
        } finally {
            endTransaction()
        }
    }
}
