package dev.netrunners.visionone.phone

import android.app.AlarmManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringSetPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import dev.netrunners.visionone.MainActivity
import dev.netrunners.visionone.R
import dev.netrunners.visionone.VisionOneApp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** [at] is in Unix seconds. */
data class Reminder(val at: Long, val what: String)

/** Things to remember, until their time comes. Android only knows about the next one. */
class Reminders(private val context: Context, scope: CoroutineScope, private val show: (Reminder) -> Unit) {
    private val store = context.remindersFile
    private val saved = store.data.map { p -> p[KEY].orEmpty().mapNotNull(::read).sortedBy { it.at } }
    val upcoming: StateFlow<List<Reminder>> = saved.stateIn(scope, SharingStarted.Eagerly, emptyList())
    private val mutex = Mutex()

    suspend fun add(reminder: Reminder) = change { it + reminder }
    suspend fun remove(reminder: Reminder) = change { it - reminder }

    /** Shows what is due. Also has to run after a restart of the phone, which forgets its alarms. */
    suspend fun check() = change { all ->
        val (due, later) = all.partition { it.at <= System.currentTimeMillis() / 1000 }
        due.sortedBy { it.at }.forEach { notify(it); show(it) }
        later
    }

    private suspend fun change(change: (List<Reminder>) -> List<Reminder>) = mutex.withLock {
        store.edit { p -> p[KEY] = change(p[KEY].orEmpty().mapNotNull(::read)).map { "${it.at} ${it.what}" }.toSet() }
        schedule(saved.first().firstOrNull())
    }

    private fun read(line: String): Reminder? = line.substringBefore(' ').toLongOrNull()?.let { Reminder(it, line.substringAfter(' ')) }

    private fun schedule(next: Reminder?) {
        val alarms = context.getSystemService(AlarmManager::class.java)
        val fire = PendingIntent.getBroadcast(context, 0, Intent(context, ReminderReceiver::class.java), PendingIntent.FLAG_IMMUTABLE)
        when {
            next == null -> alarms.cancel(fire)
            alarms.canScheduleExactAlarms() -> alarms.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, next.at * 1000, fire)
            else -> alarms.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, next.at * 1000, fire)
        }
    }

    private fun notify(reminder: Reminder) {
        val notifications = context.getSystemService(NotificationManager::class.java)
        notifications.createNotificationChannel(NotificationChannel(CHANNEL, context.getString(R.string.reminders), NotificationManager.IMPORTANCE_HIGH))
        val open = PendingIntent.getActivity(context, 0, Intent(context, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val notification = NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(R.drawable.ic_glasses)
            .setColor(context.getColor(R.color.red))
            .setContentTitle(context.getString(R.string.reminder))
            .setContentText(reminder.what)
            .setCategory(NotificationCompat.CATEGORY_REMINDER)
            .setWhen(reminder.at * 1000)
            .setContentIntent(open)
            .setAutoCancel(true)
            .build()
        notifications.notify(reminder.hashCode(), notification)
    }

    private companion object {
        const val CHANNEL = "reminders"
        val KEY = stringSetPreferencesKey("reminders")
    }
}

private val Context.remindersFile: DataStore<Preferences> by preferencesDataStore("reminders")

/** Runs when a reminder is due, and when Android forgot the alarm for it. */
class ReminderReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val graph = (context.applicationContext as VisionOneApp).graph
        val pending = goAsync()
        graph.scope.launch {
            try {
                graph.reminders.check()
            } finally {
                pending.finish()
            }
        }
    }
}
