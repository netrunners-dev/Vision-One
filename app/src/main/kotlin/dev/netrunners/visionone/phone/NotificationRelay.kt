package dev.netrunners.visionone.phone

import android.annotation.SuppressLint
import android.app.ActivityOptions
import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.ComponentName
import android.content.Context
import android.graphics.Bitmap
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.os.Build
import android.os.Bundle
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import android.util.Log
import androidx.core.app.NotificationManagerCompat
import androidx.core.graphics.drawable.toBitmap
import androidx.core.graphics.scale
import androidx.core.os.BundleCompat
import dev.netrunners.visionone.Graph
import dev.netrunners.visionone.R
import dev.netrunners.visionone.VisionOneApp
import dev.netrunners.visionone.ai.toLatin
import dev.netrunners.visionone.protocol.GlassesMessage.Gesture
import dev.netrunners.visionone.serbian
import java.text.Normalizer
import kotlin.math.roundToInt
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** Shows the phone's notifications on the glasses. The user turns this on in the system's notification access settings. */
class NotificationRelay : NotificationListenerService() {
    private val graph: Graph get() = (application as VisionOneApp).graph
    private val filter = RepeatFilter()

    /** Questions on the glasses about calls that ring, by the key of their notification. */
    private val ringing = mutableMapOf<String, Job>()

    /** The key of the notification that says where to turn. */
    private var guide: String? = null
    private val approach = Approach()

    /** Leads back to the clock some time after they arrived. */
    private var over: Job? = null

    override fun onListenerConnected() {
        graph.music.start()
        activeNotifications.orEmpty().forEach(::follow)
    }

    override fun onListenerDisconnected() {
        graph.music.stop()
        arrive()
    }

    override fun onNotificationPosted(posted: StatusBarNotification, ranking: RankingMap) {
        if (follow(posted)) return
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

    /** Returns whether it was about a way. */
    private fun follow(posted: StatusBarNotification): Boolean {
        val notification = posted.notification
        if (!posted.isOngoing || notification.category != Notification.CATEGORY_NAVIGATION && posted.packageName !in MAPS) return false
        // Google writes Serbian directions in Cyrillic, also when the rest of the phone is in Latin letters.
        val latin = serbian && !graph.settings.settings.value.cyrillic
        val directions = notification.directions(this, latin, followed = posted.key == guide) ?: return posted.key == guide
        if (Log.isLoggable(TAG, Log.DEBUG)) Log.d(TAG, "$directions")
        guide = posted.key
        // The maps have a single button, which ends it. Others may have some for other things.
        graph.endNavigation = notification.actions?.singleOrNull()?.actionIntent?.takeIf { posted.packageName in MAPS }
        graph.hidesTurns.value = posted.packageName.takeIf { directions.hidden }
        if (!directions.arrived) {
            over?.cancel()
            over = null
        } else if (over == null) {
            over = graph.scope.launch {
                delay(1.minutes)
                graph.controller.setNavigation(null)
            }
        }
        if (over?.isCompleted != true) graph.controller.setNavigation(if (directions.hidden && directions.arrow.isEmpty()) null else approach.next(directions))
        return true
    }

    private fun arrive() {
        over?.cancel()
        over = null
        guide = null
        graph.endNavigation = null
        graph.hidesTurns.value = null
        graph.controller.setNavigation(null)
    }

    override fun onNotificationRemoved(removed: StatusBarNotification) {
        if (removed.key == guide) arrive()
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
        private const val TAG = "Navigation"
        private val RINGS = 45.seconds

        /** They do not all say that they navigate. */
        private val MAPS = setOf("com.google.android.apps.maps", "com.google.android.apps.mapslite")

        fun isAllowed(context: Context) = context.packageName in NotificationManagerCompat.getEnabledListenerPackages(context)
        fun component(context: Context) = ComponentName(context, NotificationRelay::class.java)
    }
}

/** The texts are in other places while Android shows them as a live update. */
private fun Notification.directions(context: Context, latin: Boolean, followed: Boolean): Directions? {
    fun texts(vararg keys: String) =
        keys.mapNotNull { extras.getCharSequence(it)?.toString()?.takeIf(String::isNotBlank) }.map { if (latin) it.toLatin() else it }.distinct()
    return readDirections(
        title = texts(Notification.EXTRA_TITLE, Notification.EXTRA_TITLE_BIG).firstOrNull().orEmpty(),
        text = texts(Notification.EXTRA_TEXT, Notification.EXTRA_BIG_TEXT).firstOrNull().orEmpty(),
        trip = texts(Notification.EXTRA_SUB_TEXT, Notification.EXTRA_SUMMARY_TEXT, Notification.EXTRA_INFO_TEXT).joinToString("·"),
        short = texts("android.shortCriticalText").firstOrNull().orEmpty(),
        arrow = getLargeIcon()?.loadDrawable(context)?.takeIf { it.intrinsicWidth > 0 && it.intrinsicHeight > 0 }?.let(::arrow).orEmpty(),
        followed = followed,
        left = extras.getInt(Notification.EXTRA_PROGRESS_MAX).takeIf { it > 0 }?.let { it - extras.getInt(Notification.EXTRA_PROGRESS) },
    )
}

private fun arrow(picture: Drawable): List<Boolean> {
    // Some pictures are in the memory of the graphics chip, where nobody can read them.
    val bitmap = ((picture as? BitmapDrawable)?.bitmap ?: picture.toBitmap()).copy(Bitmap.Config.ARGB_8888, false)
    val scale = 96f / maxOf(bitmap.width, bitmap.height)
    val small = bitmap.scale((bitmap.width * scale).roundToInt().coerceAtLeast(1), (bitmap.height * scale).roundToInt().coerceAtLeast(1))
    val pixels = IntArray(small.width * small.height)
    small.getPixels(pixels, 0, small.width, 0, 0, small.width, small.height)
    return arrow(pixels, small.width)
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
