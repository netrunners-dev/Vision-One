package dev.netrunners.visionone.phone

import android.app.Notification
import android.app.NotificationManager
import android.content.ComponentName
import android.content.Context
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import androidx.core.app.NotificationManagerCompat
import dev.netrunners.visionone.Graph
import dev.netrunners.visionone.VisionOneApp
import java.text.Normalizer
import kotlinx.coroutines.launch

/** Shows the phone's notifications on the glasses. The user turns this on in the system's notification access settings. */
class NotificationRelay : NotificationListenerService() {
    private val graph: Graph get() = (application as VisionOneApp).graph
    private val filter = RepeatFilter()

    override fun onListenerConnected() = graph.music.start()
    override fun onListenerDisconnected() = graph.music.stop()

    override fun onNotificationPosted(posted: StatusBarNotification, ranking: RankingMap) {
        if (!posted.isWorthShowing(ranking)) return
        val extras = posted.notification.extras
        fun text(key: String) = Normalizer.normalize(extras.getCharSequence(key)?.toString().orEmpty().trim(), Normalizer.Form.NFC)
        val title = text(Notification.EXTRA_TITLE)
        val body = text(Notification.EXTRA_BIG_TEXT).ifEmpty { text(Notification.EXTRA_TEXT) }
        if (title.isEmpty() && body.isEmpty()) return
        if (!filter.isNew(posted.key, "$title\n$body")) return

        val source = posted.packageName
        graph.scope.launch {
            val settings = graph.settings.current()
            if (source !in settings.seenApps) graph.settings.update { it.copy(seenApps = it.seenApps + source) }
            if (settings.notifications && source !in settings.mutedApps) graph.controller.notification(appName(source), title, body)
        }
    }

    override fun onNotificationRemoved(removed: StatusBarNotification) = filter.forget(removed.key)

    private fun StatusBarNotification.isWorthShowing(ranking: RankingMap): Boolean {
        val rank = Ranking()
        val silent = ranking.getRanking(key, rank) && (rank.importance <= NotificationManager.IMPORTANCE_LOW || !rank.matchesInterruptionFilter())
        return !silent && !isOngoing && packageName != applicationContext.packageName &&
            notification.flags and Notification.FLAG_GROUP_SUMMARY == 0 &&
            notification.category != Notification.CATEGORY_TRANSPORT
    }

    companion object {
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
