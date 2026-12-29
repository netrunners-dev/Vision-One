package dev.netrunners.visionone

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.PowerManager
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleService
import androidx.lifecycle.lifecycleScope
import dev.netrunners.visionone.glasses.LinkState
import dev.netrunners.visionone.session.Microphone
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/** Keeps the link and the microphone alive while the app is not on screen. */
class GlassesService : LifecycleService() {
    private val graph by lazy { (application as VisionOneApp).graph }

    override fun onCreate() {
        super.onCreate()
        val channel = NotificationChannel(CHANNEL, getString(R.string.channel_link), NotificationManager.IMPORTANCE_LOW)
        getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        lifecycleScope.launch {
            // Android would let the phone sleep in the middle of an answer.
            graph.controller.working.collect { if (it) awake.acquire(MAX_WORK_MS) else if (awake.isHeld) awake.release() }
        }
        lifecycleScope.launch {
            val changes = IntentFilter(Intent.ACTION_TIME_CHANGED).apply {
                addAction(Intent.ACTION_TIMEZONE_CHANGED)
                addAction(Intent.ACTION_DATE_CHANGED)
            }
            broadcasts(changes).collect { graph.controller.sendTime() }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        super.onStartCommand(intent, flags, startId)
        // Android ends the app when a service that was started for the foreground stops before it got there.
        showInForeground(graph.glasses.state.value, listening = intent?.action == LISTEN || graph.controller.microphone.value == Microphone.Phone)
        when (intent?.action) {
            DISCONNECT -> {
                graph.controller.stopWork()
                graph.glasses.stop()
            }
            LISTEN -> Unit
            // Also after Android restarted the service, when there is no intent.
            else -> if (canConnect(this)) graph.glasses.start()
        }
        if (updates == null) {
            updates = lifecycleScope.launch {
                val listens = graph.controller.microphone.map { it == Microphone.Phone }.distinctUntilChanged()
                combine(graph.glasses.state, listens, ::Pair).collect { (link, listening) ->
                    if (link != LinkState.Off || listening) {
                        showInForeground(link, listening)
                    } else {
                        ServiceCompat.stopForeground(this@GlassesService, ServiceCompat.STOP_FOREGROUND_REMOVE)
                        stopSelf()
                    }
                }
            }
        }
        return START_STICKY
    }

    override fun onDestroy() {
        if (awake.isHeld) awake.release()
        super.onDestroy()
    }

    private val awake by lazy {
        getSystemService(PowerManager::class.java).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "VisionOne:work").apply { setReferenceCounted(false) }
    }
    private var updates: Job? = null

    private fun showInForeground(link: LinkState, listening: Boolean) {
        var types = 0
        if (canConnect(this)) types = types or ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE
        if (listening && granted(this, Manifest.permission.RECORD_AUDIO)) types = types or ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
        if (types == 0) return
        try {
            ServiceCompat.startForeground(this, 1, notification(link), types)
        } catch (e: IllegalStateException) {
            // Android refuses when the app is in the background. The link still works until the process ends.
            Log.w("GlassesService", "Not in the foreground", e)
        } catch (e: SecurityException) {
            Log.w("GlassesService", "Not in the foreground", e)
        }
    }

    private fun notification(link: LinkState): Notification {
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val disconnect = PendingIntent.getService(this, 1, Intent(this, GlassesService::class.java).setAction(DISCONNECT), PendingIntent.FLAG_IMMUTABLE)
        return NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_glasses)
            .setColor(getColor(R.color.red))
            .setContentTitle(getString(link.label()))
            .setContentIntent(open)
            .setOngoing(true)
            .setSilent(true)
            .addAction(0, getString(R.string.disconnect), disconnect)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .build()
    }

    companion object {
        private const val CHANNEL = "link"
        private const val DISCONNECT = "disconnect"
        private const val LISTEN = "listen"
        private const val MAX_WORK_MS = 4 * 60 * 60 * 1000L

        val CONNECT_PERMISSIONS = listOf(Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT)

        fun canConnect(context: Context) = CONNECT_PERMISSIONS.all { granted(context, it) }

        fun connect(context: Context) = start(context, null)

        fun disconnect(context: Context) {
            context.startService(Intent(context, GlassesService::class.java).setAction(DISCONNECT))
        }

        /** Call before the microphone is used, while the app is on screen. */
        fun listen(context: Context) = start(context, LISTEN)

        private fun start(context: Context, action: String?) =
            ContextCompat.startForegroundService(context, Intent(context, GlassesService::class.java).setAction(action))

        private fun granted(context: Context, permission: String) =
            ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED
    }
}

fun LinkState.label() = when (this) {
    LinkState.Off -> R.string.link_off
    LinkState.BluetoothOff -> R.string.link_bluetooth_off
    LinkState.Searching -> R.string.link_searching
    LinkState.Connecting -> R.string.link_connecting
    LinkState.Pairing -> R.string.link_pairing
    LinkState.PairAgain -> R.string.link_pair_again
    is LinkState.Updating -> R.string.link_updating
    is LinkState.Connected -> if (worn) R.string.link_connected else R.string.link_taken_off
}
