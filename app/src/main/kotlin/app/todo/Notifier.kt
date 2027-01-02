package app.todo

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.widget.RemoteViews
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
private const val CHOOSE_SNOOZE = "app.todo.CHOOSE_SNOOZE"
private const val DISMISSED = "app.todo.DISMISSED"

/** The minutes of the snooze buttons. The first one is used if nothing is chosen in time. */
private val SNOOZES = listOf(30, 60, 120)

/** How long the choice stays, as in countdown.xml, and a moment for the notification to appear. */
private const val CHOICE_MILLIS = 3000L + 300

private fun minutes(n: Int) = n * 60_000L

/** Goes up on every [refresh]; the screens read it to know when to reload. */
var version by mutableIntStateOf(0)
    private set

private fun LocalDateTime.millis() = atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()

/** Call after every change that the user makes in the app. */
fun refresh(context: Context) {
    refreshInBackground(context)
    version++
}

/** Generates new tasks, then brings the notification and the next alarm in line with the database. An open screen stays as it is. */
private fun refreshInBackground(context: Context) {
    val prefs = context.getSharedPreferences("notifier", Context.MODE_PRIVATE)
    val now = LocalDateTime.now()
    val nowMs = now.millis()
    val db = Db.get(context)
    db.generate(now)
    val items = db.items(now)
    val due = items.filter { !it.done && it.due <= now }.sortedBy { it.due }

    // Times further ahead than possible mean the clock was set back; ignore them.
    val choiceUntil = prefs.getLong("choiceUntil", 0).takeIf { it <= nowMs + CHOICE_MILLIS && due.isNotEmpty() } ?: 0
    val choosing = choiceUntil > nowMs
    val snoozeUntil = if (choiceUntil in 1..nowMs) choiceUntil + minutes(SNOOZES.first())
        else prefs.getLong("snoozeUntil", 0).takeIf { it <= nowMs + minutes(SNOOZES.last()) } ?: 0
    val lastCheck = prefs.getLong("lastCheck", nowMs)
    val alert = snoozeUntil in lastCheck + 1..nowMs || due.any { it.due.millis() in lastCheck + 1..nowMs }

    val dismissed = prefs.getBoolean("dismissed", false) && !persistentNotification && !alert

    val manager = NotificationManagerCompat.from(context)
    if (snoozeUntil > nowMs || due.isEmpty() || dismissed) manager.cancel(1) else notify(context, manager, due, alert, choosing)
    prefs.edit {
        putLong("lastCheck", nowMs)
        putLong("snoozeUntil", snoozeUntil)
        putLong("choiceUntil", if (choosing) choiceUntil else 0)
        putBoolean("dismissed", dismissed)
    }

    val nextAppearances = db.threads().map { it.schedule }.mapNotNull { schedule ->
        schedule.nextAfter(schedule.current(now) ?: now.toLocalDate().minusDays(1))?.let { appearsAt(it, schedule.timesOn(it).first()) }
    }
    val wakeAt = (items.map { it.due } + nextAppearances).map { it.millis() }.plus(snoozeUntil).plus(choiceUntil).filter { it > nowMs }.minOrNull()
    val alarms = context.getSystemService(AlarmManager::class.java)
    val wake = broadcast(context, "app.todo.WAKE")
    when {
        wakeAt == null -> alarms.cancel(wake)
        Build.VERSION.SDK_INT < 31 || alarms.canScheduleExactAlarms() ->
            alarms.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, wakeAt, wake)
        else -> alarms.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, wakeAt, wake)
    }
}

/** Ends a snooze, or the choice of one, and brings the notification back. */
fun unsnooze(context: Context) {
    context.getSharedPreferences("notifier", Context.MODE_PRIVATE).edit {
        remove("choiceUntil")
        remove("snoozeUntil")
    }
    refresh(context)
}

@Suppress("MissingPermission") // without the permission notify() does nothing, and the task list says so
private fun notify(context: Context, manager: NotificationManagerCompat, due: List<Item>, alert: Boolean, choosing: Boolean) {
    val texts = context.localized()
    manager.createNotificationChannel(
        NotificationChannelCompat.Builder(CHANNEL, NotificationManagerCompat.IMPORTANCE_DEFAULT).setName(texts.getString(R.string.channel)).build()
    )
    val open = PendingIntent.getActivity(
        context, 0, Intent(context, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )
    val names = due.joinToString("\n") { it.task.name }
    val title = texts.resources.getQuantityString(R.plurals.tasks_left, due.size, due.size)
    val notification = NotificationCompat.Builder(context, CHANNEL)
        .setSmallIcon(R.drawable.ic_check)
        .setContentTitle(title)
        .setContentText(names.replace("\n", ", "))
        .setContentIntent(open)
        .setOngoing(persistentNotification)
        .setSilent(!alert)
        // Android 14+ lets people swipe ongoing notifications away too; refresh() then puts a persistent one back.
        .setDeleteIntent(broadcast(context, DISMISSED))
    if (choosing) {
        // A layout of our own because the standard progress bar cannot animate by itself.
        val view = RemoteViews(context.packageName, R.layout.snooze)
        view.setTextViewText(R.id.title, title)
        view.setTextViewText(R.id.names, names)
        for (minutes in SNOOZES) {
            val label = if (minutes < 60) texts.getString(R.string.minutes, minutes) else texts.getString(R.string.hours, minutes / 60)
            notification.addAction(0, if (minutes == SNOOZES.first()) "✓ $label" else label, broadcast(context, SNOOZE, minutes))
        }
        notification.setStyle(NotificationCompat.DecoratedCustomViewStyle()).setCustomBigContentView(view)
    } else {
        notification.setStyle(NotificationCompat.BigTextStyle().bigText(names)).addAction(0, texts.getString(R.string.snooze), broadcast(context, CHOOSE_SNOOZE))
    }
    manager.notify(1, notification.build())
}

private fun broadcast(context: Context, action: String, minutes: Int = 0) = PendingIntent.getBroadcast(
    context, minutes, Intent(context, Receiver::class.java).setAction(action).putExtra("minutes", minutes), PendingIntent.FLAG_IMMUTABLE,
)

/** Handles our own alarm and notification buttons, plus reboots, app updates and clock changes. */
class Receiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        loadSettings(context)
        val now = System.currentTimeMillis()
        val prefs = context.getSharedPreferences("notifier", Context.MODE_PRIVATE)
        when (intent.action) {
            CHOOSE_SNOOZE -> {
                prefs.edit { putLong("choiceUntil", now + CHOICE_MILLIS) }
                // Alarms are not this precise; the one that refresh() sets is for when Android has stopped the app by then.
                val app = context.applicationContext
                Handler(Looper.getMainLooper()).postDelayed({ refreshInBackground(app) }, CHOICE_MILLIS + 50)
            }
            DISMISSED -> prefs.edit { putBoolean("dismissed", true) }
            SNOOZE -> prefs.edit {
                putLong("choiceUntil", 0)
                putLong("snoozeUntil", now + minutes(intent.getIntExtra("minutes", 0)))
            }
        }
        refreshInBackground(context)
    }
}
