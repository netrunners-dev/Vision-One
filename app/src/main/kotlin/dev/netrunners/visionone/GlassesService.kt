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
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleService
import androidx.lifecycle.lifecycleScope
import dev.netrunners.visionone.glasses.LinkState
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch

/** Keeps the link and the microphone alive while the app is not on screen. */
class GlassesService : LifecycleService() {
    private val graph by lazy { (application as VisionOneApp).graph }

    override fun onCreate() {
        super.onCreate()
        val channel = NotificationChannel(CHANNEL, getString(R.string.channel_link), NotificationManager.IMPORTANCE_LOW)
        getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        lifecycleScope.launch {
            combine(graph.glasses.state, graph.controller.listening, ::Pair).collect { (link, listening) -> update(link, listening) }
        }
        lifecycleScope.launch {
            val changes = IntentFilter(Intent.ACTION_TIME_CHANGED).apply { addAction(Intent.ACTION_TIMEZONE_CHANGED) }
            broadcasts(changes).collect { graph.controller.sendTime() }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        super.onStartCommand(intent, flags, startId)
        update(graph.glasses.state.value, graph.controller.listening.value)
        when (intent?.action) {
            DISCONNECT -> {
                graph.controller.stopWork()
                graph.glasses.stop()
            }
            LISTEN -> Unit
            // Also after Android restarted the service, when there is no intent.
            else -> if (canConnect(this)) graph.glasses.start()
        }
        return START_STICKY
    }

    private fun update(link: LinkState, listening: Boolean) {
        var types = 0
        if (canConnect(this)) types = types or ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE
        if (listening && granted(this, Manifest.permission.RECORD_AUDIO)) types = types or ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
        try {
            if (types != 0) ServiceCompat.startForeground(this, 1, notification(link), types)
        } catch (e: IllegalStateException) {
            // Android refuses when the app is in the background. The link still works until the process ends.
            Log.w("GlassesService", "Not in the foreground", e)
        } catch (e: SecurityException) {
            Log.w("GlassesService", "Not in the foreground", e)
        }
        if (types == 0 || (link == LinkState.Off && !listening && started)) {
            ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
            stopSelf()
        }
        if (link != LinkState.Off || listening) started = true
    }

    /** The service starts a moment before the link does, and must not stop itself in between. */
    private var started = false

    private fun notification(link: LinkState): Notification {
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val disconnect = PendingIntent.getService(this, 1, Intent(this, GlassesService::class.java).setAction(DISCONNECT), PendingIntent.FLAG_IMMUTABLE)
        return NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_glasses)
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

        val CONNECT_PERMISSIONS = listOf(Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT)

        fun canConnect(context: Context) = CONNECT_PERMISSIONS.all { granted(context, it) }

        fun connect(context: Context) = start(context, null)
        fun disconnect(context: Context) = start(context, DISCONNECT)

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
    is LinkState.Connected -> R.string.link_connected
}
