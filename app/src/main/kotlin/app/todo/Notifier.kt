package app.todo

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.core.app.NotificationChannelCompat
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.edit
import java.time.LocalDateTime
import java.time.ZoneId

private const val CHANNEL = "tasks"
private const val SNOOZE = "app.todo.SNOOZE"
private const val SNOOZE_MINUTES = 30L

/** Goes up on every [refresh]; the screens read it to know when to reload. */
var version by mutableIntStateOf(0)
    private set

private fun LocalDateTime.millis() = atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()

/** Generates new tasks, then brings the notification, the next alarm and the open screen in line with the database. Call after every change. */
fun refresh(context: Context) {
    val prefs = context.getSharedPreferences("notifier", Context.MODE_PRIVATE)
    val now = LocalDateTime.now()
    val nowMs = now.millis()
    val db = Db.get(context)
    db.generate(now)
    version++
    val active = db.items(now).filter { !it.done }
    val due = active.filter { it.due <= now }.sortedBy { it.due }

    // A snooze longer than possible means the clock was set back; ignore it.
    val snoozeUntil = prefs.getLong("snoozeUntil", 0).takeIf { it <= nowMs + SNOOZE_MINUTES * 60_000 } ?: 0
    val lastCheck = prefs.getLong("lastCheck", nowMs)
    val alert = snoozeUntil in lastCheck + 1..nowMs || due.any { it.due.millis() in lastCheck + 1..nowMs }

    val manager = NotificationManagerCompat.from(context)
    if (snoozeUntil > nowMs || due.isEmpty()) manager.cancel(1) else notify(context, manager, due, alert)
    prefs.edit { putLong("lastCheck", nowMs) }

    val blocks = db.blocks().associateBy { it.id }
    val nextAppearances = db.threads().mapNotNull { thread ->
        val time = blocks[thread.blockId]?.time ?: thread.time
        thread.nextAfter(thread.current(now, time) ?: thread.start.minusDays(1))?.let { appearsAt(it, time) }
    }
    val wakeAt = (active.map { it.due } + nextAppearances).map { it.millis() }.plus(snoozeUntil).filter { it > nowMs }.minOrNull()
    val alarms = context.getSystemService(AlarmManager::class.java)
    val wake = broadcast(context, "app.todo.WAKE")
    when {
        wakeAt == null -> alarms.cancel(wake)
        Build.VERSION.SDK_INT < 31 || alarms.canScheduleExactAlarms() ->
            alarms.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, wakeAt, wake)
        else -> alarms.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, wakeAt, wake)
    }
}

@Suppress("MissingPermission") // without the permission notify() does nothing, and the task list says so
private fun notify(context: Context, manager: NotificationManagerCompat, due: List<Item>, alert: Boolean) {
    manager.createNotificationChannel(
        NotificationChannelCompat.Builder(CHANNEL, NotificationManagerCompat.IMPORTANCE_DEFAULT).setName("Tasks left").build()
    )
    val open = PendingIntent.getActivity(
        context, 0, Intent(context, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )
    val names = due.joinToString("\n") { it.task.name }
    manager.notify(
        1,
        NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(R.drawable.ic_check)
            .setContentTitle(if (due.size == 1) "1 task left" else "${due.size} tasks left")
            .setContentText(names.replace("\n", ", "))
            .setStyle(NotificationCompat.BigTextStyle().bigText(names))
            .setContentIntent(open)
            .setOngoing(true)
            .setSilent(!alert)
            // Android 14+ lets people swipe ongoing notifications away; this puts it back.
            .setDeleteIntent(broadcast(context, "app.todo.DISMISSED"))
            .addAction(0, "Snooze $SNOOZE_MINUTES min", broadcast(context, SNOOZE))
            .build(),
    )
}

private fun broadcast(context: Context, action: String) =
    PendingIntent.getBroadcast(context, 0, Intent(context, Receiver::class.java).setAction(action), PendingIntent.FLAG_IMMUTABLE)

/** Handles our own alarm and notification buttons, plus reboots, app updates and clock changes. */
class Receiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == SNOOZE) {
            val until = System.currentTimeMillis() + SNOOZE_MINUTES * 60_000
            context.getSharedPreferences("notifier", Context.MODE_PRIVATE).edit { putLong("snoozeUntil", until) }
        }
        refresh(context)
    }
}
