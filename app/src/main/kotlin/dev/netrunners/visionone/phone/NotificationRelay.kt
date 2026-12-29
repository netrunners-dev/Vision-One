package dev.netrunners.visionone.phone

import android.annotation.SuppressLint
import android.app.ActivityOptions
import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.ComponentName
import android.content.Context
import android.os.Build
import android.os.Bundle
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import androidx.core.app.NotificationManagerCompat
import androidx.core.os.BundleCompat
import dev.netrunners.visionone.Graph
import dev.netrunners.visionone.R
import dev.netrunners.visionone.VisionOneApp
import dev.netrunners.visionone.protocol.GlassesMessage.Gesture
import java.text.Normalizer
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/** Shows the phone's notifications on the glasses. The user turns this on in the system's notification access settings. */
class NotificationRelay : NotificationListenerService() {
    private val graph: Graph get() = (application as VisionOneApp).graph
    private val filter = RepeatFilter()

    /** Questions on the glasses about calls that ring, by the key of their notification. */
    private val ringing = mutableMapOf<String, Job>()

    override fun onListenerConnected() = graph.music.start()
    override fun onListenerDisconnected() = graph.music.stop()

    override fun onNotificationPosted(posted: StatusBarNotification, ranking: RankingMap) {
        if (!posted.isIncomingCall) ringing.remove(posted.key)?.cancel()
        if (!posted.isWorthShowing(ranking)) return
        val extras = posted.notification.extras
        fun text(key: String) = Normalizer.normalize(extras.getCharSequence(key)?.toString().orEmpty().trim(), Normalizer.Form.NFC)
        val title = text(Notification.EXTRA_TITLE)
        val body = text(Notification.EXTRA_BIG_TEXT).ifEmpty { text(Notification.EXTRA_TEXT) }
        if (title.isEmpty() && body.isEmpty()) return
        if (!filter.isNew(posted.key, "$title\n$body")) return

        val source = posted.packageName
        ringing.remove(posted.key)?.cancel()
        val job = graph.scope.launch {
            val settings = graph.settings.current()
            if (source !in settings.seenApps) graph.settings.update { it.copy(seenApps = it.seenApps + source) }
            if (!settings.notifications || source in settings.mutedApps) return@launch
            if (posted.isIncomingCall && graph.controller.canAsk && canAnswer(extras)) ring(title, extras) else graph.controller.notification(appName(source), title, body)
        }
        if (posted.isIncomingCall) ringing[posted.key] = job
    }

    override fun onNotificationRemoved(removed: StatusBarNotification) {
        filter.forget(removed.key)
        ringing.remove(removed.key)?.cancel()
    }

    /** Most apps open a screen for it. Android only allows that while this app is on screen itself, or with an association. */
    private fun canAnswer(extras: Bundle) =
        graph.permissions.visible || graph.association.exists || button(extras, Notification.EXTRA_ANSWER_INTENT)?.isActivity == false

    private fun button(extras: Bundle, key: String) = BundleCompat.getParcelable(extras, key, PendingIntent::class.java)

    /** A nod answers the call and a shake of the head declines it. After a double tap it just goes on ringing. */
    private suspend fun ring(name: String, extras: Bundle) {
        val yes = when (graph.controller.confirm(getString(R.string.is_calling, name), RINGS)) {
            Gesture.Yes -> true
            Gesture.No -> false
            else -> return
        }
        if (graph.calls.answer(yes)) return
        // Only their own app knows calls over the internet, so press its button.
        val button = button(extras, if (yes) Notification.EXTRA_ANSWER_INTENT else Notification.EXTRA_DECLINE_INTENT)
        try {
            button?.send(this, 0, null, null, null, null, fromBackground())
        } catch (_: PendingIntent.CanceledException) {
            // They hung up in the meantime.
        }
    }

    /** Lets the button of a call open its screen, although this app is not on screen itself. */
    @Suppress("DEPRECATION")
    private fun fromBackground(): Bundle = ActivityOptions.makeBasic().apply {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.BAKLAVA) {
            pendingIntentBackgroundActivityStartMode = ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOW_ALWAYS
        } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            pendingIntentBackgroundActivityStartMode = ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED
        }
    }.toBundle()

    /** Android 12 already writes this, although it only got a public name later. */
    @get:SuppressLint("InlinedApi")
    private val StatusBarNotification.isIncomingCall get() = notification.extras.getInt(Notification.EXTRA_CALL_TYPE) == Notification.CallStyle.CALL_TYPE_INCOMING

    private fun StatusBarNotification.isWorthShowing(ranking: RankingMap): Boolean {
        val rank = Ranking()
        val silent = ranking.getRanking(key, rank) && (rank.importance <= NotificationManager.IMPORTANCE_LOW || !rank.matchesInterruptionFilter())
        return !silent && (!isOngoing || isIncomingCall) && packageName != applicationContext.packageName &&
            notification.flags and Notification.FLAG_GROUP_SUMMARY == 0 &&
            notification.category != Notification.CATEGORY_TRANSPORT
    }

    companion object {
        private val RINGS = 45.seconds

        fun isAllowed(context: Context) = context.packageName in NotificationManagerCompat.getEnabledListenerPackages(context)
        fun component(context: Context) = ComponentName(context, NotificationRelay::class.java)
    }
}

/** Apps post the same notification again when only its progress or time changed. Those are not shown twice. */
class RepeatFilter {
    private val shown = object : LinkedHashMap<String, String>() {
        override fun removeEldestEntry(eldest: Map.Entry<String, String>) = size > 100
    }

    fun isNew(key: String, content: String) = shown.put(key, content) != content
    fun forget(key: String) {
        shown.remove(key)
    }
}

fun Context.appName(source: String): String = runCatching {
    packageManager.getApplicationLabel(packageManager.getApplicationInfo(source, 0)).toString()
}.getOrDefault(source.substringAfterLast('.'))
