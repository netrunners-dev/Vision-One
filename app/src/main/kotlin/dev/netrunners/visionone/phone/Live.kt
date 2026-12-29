package dev.netrunners.visionone.phone

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.core.app.NotificationCompat
import dev.netrunners.visionone.MainActivity
import dev.netrunners.visionone.R
import dev.netrunners.visionone.Settings
import dev.netrunners.visionone.glasses.LinkState
import dev.netrunners.visionone.protocol.Mode
import dev.netrunners.visionone.session.RunningTimer
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

/**
 * Captions, a timer and an update go on for a while, so they are also one of Android's Live Updates: with a place in the status bar, on
 * top of the lock screen, and in the Now Bar of a Samsung phone. Android decides how these look, and that they are above everything
 * else. So this one is short, the [Card] has the rest, and there is an option to do without.
 */
@OptIn(FlowPreview::class)
suspend fun showLive(context: Context, link: Flow<LinkState>, onGlasses: Flow<Mode>, timer: Flow<RunningTimer?>, settings: StateFlow<Settings>) {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.BAKLAVA) return
    val notifications = context.getSystemService(NotificationManager::class.java)
    fun live(@DrawableRes icon: Int, title: String, text: String, short: String? = null) = NotificationCompat.Builder(context, CHANNEL)
        .setSmallIcon(icon)
        .setColor(context.getColor(R.color.red))
        .setContentTitle(title)
        .setContentText(text)
        .setShortCriticalText(short)
        .setRequestPromotedOngoing(true)
        .setContentIntent(openApp(context))
        .setShowWhen(false)
        .setOngoing(true)
        .setOnlyAlertOnce(true)

    val on = settings.map { it.live }.distinctUntilChanged()
    var before: RunningTimer? = null
    val changes = combine(link.map { (it as? LinkState.Updating)?.percent }, onGlasses.map { it == Mode.Captions }, timer, on, ::Now).distinctUntilChanged()
        // Someone adds a minute, and maybe another one. On the lock screen a new row is above the card for a moment, under the finger.
        .debounce { now -> (if (before != null && now.timer != null) 1000L else 0L).also { before = now.timer } }
    changes.conflate().collect { (percent, captions, running, on) ->
        val notification = when {
            !on -> return@collect notifications.cancel(ID)
            running != null -> live(R.drawable.ic_timer, running.request.label.ifEmpty { context.getString(R.string.timer) }, end(context, running))
                .setShowWhen(true)
                .setWhen(System.currentTimeMillis() + running.left.inWholeMilliseconds + 999) // rounds up, like the glasses
                .setUsesChronometer(true)
                .setChronometerCountDown(true)
                .setTimeoutAfter(running.left.inWholeMilliseconds.coerceAtLeast(1)) // also when this app does not run any more
            captions -> context.getString(R.string.mode_captions).let { live(R.drawable.ic_captions, it, languages(context, settings.value), it) }
            percent != null -> context.getString(R.string.battery, percent).let { live(R.drawable.ic_glasses, context.getString(R.string.link_updating), it, it) }
            else -> return@collect notifications.cancel(ID)
        }
        quietChannel(context, CHANNEL, R.string.channel_live)
        notifications.notify(ID, notification.build())
        delay(500) // an update has many small steps, and Android drops notifications that come too fast
    }
}

private data class Now(val percent: Int?, val captions: Boolean, val timer: RunningTimer?, val on: Boolean)

/** Android keeps notifications of a lower importance off the lock screen. These make no sound either. */
fun quietChannel(context: Context, id: String, @StringRes name: Int) {
    val channel = NotificationChannel(id, context.getString(name), NotificationManager.IMPORTANCE_DEFAULT).apply {
        setSound(null, null)
        enableVibration(false)
    }
    context.getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
}

fun openApp(context: Context): PendingIntent =
    PendingIntent.getActivity(context, 0, Intent(context, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)

private const val CHANNEL = "live"
private const val ID = 2
