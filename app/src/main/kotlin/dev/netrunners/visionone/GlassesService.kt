package dev.netrunners.visionone

import android.Manifest
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.PowerManager
import android.os.SystemClock
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleService
import androidx.lifecycle.lifecycleScope
import dev.netrunners.visionone.glasses.LinkState
import dev.netrunners.visionone.phone.Card
import dev.netrunners.visionone.phone.Press
import dev.netrunners.visionone.phone.openApp
import dev.netrunners.visionone.phone.quietChannel
import dev.netrunners.visionone.session.Microphone
import dev.netrunners.visionone.session.Scene
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Keeps the link and the microphone alive while the app is not on screen, and shows the card of the glasses. */
class GlassesService : LifecycleService() {
    private val graph by lazy { (application as VisionOneApp).graph }
    private val controller by lazy { graph.controller }
    private val notifications by lazy { getSystemService(NotificationManager::class.java) }
    private val power by lazy { getSystemService(PowerManager::class.java) }
    private val awake by lazy { power.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "VisionOne:work").apply { setReferenceCounted(false) } }
    private val card by lazy { Card(this, graph.clock, controller.engine.available, ::press) }
    private var updates: Job? = null

    /** What the service is in the foreground for. Nothing while Android does not allow it. */
    private var types = 0

    /** The card that the user wiped away. It comes back when something else goes on. */
    private var hidden: Class<out Scene>? = null

    override fun onCreate() {
        super.onCreate()
        quietChannel(this, Card.CHANNEL, R.string.channel_card)
        lifecycleScope.launch {
            // Android would let the phone sleep in the middle of an answer.
            controller.working.collect { if (it) awake.acquire(MAX_WORK_MS) else if (awake.isHeld) awake.release() }
        }
        lifecycleScope.launch {
            val changes = IntentFilter(Intent.ACTION_TIME_CHANGED).apply {
                addAction(Intent.ACTION_TIMEZONE_CHANGED)
                addAction(Intent.ACTION_DATE_CHANGED)
            }
            broadcasts(changes).collect { controller.sendTime() }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        super.onStartCommand(intent, flags, startId)
        val press = Press.entries.find { it.name == intent?.action }
        if (press == Press.Hide) {
            hidden = controller.scene().javaClass
            return START_STICKY
        }
        // Android ends the app when a service that was started for the foreground stops before it got there. The other keys do not need it.
        val listens = intent?.action == LISTEN || press == Press.Captions || press == Press.Ask
        if (press == null || listens || types == 0) {
            show(card.draw(controller.scene(), graph.settings.settings.value), listening || listens && controller.nextMicrophone == Microphone.Phone)
        }
        when (press) {
            Press.Captions -> controller.startCaptions()
            Press.Ask -> controller.listenForQuestion()
            Press.Stop -> controller.stopWork()
            Press.CancelTimer -> controller.cancelTimer()
            Press.ExtendTimer -> {
                extended = SystemClock.elapsedRealtime()
                controller.extendTimer(1.minutes)
            }
            Press.Disconnect -> {
                controller.stopWork()
                graph.glasses.stop()
            }
            // Also after Android restarted the service, when there is no intent.
            else -> if (intent?.action != LISTEN && canConnect(this)) graph.glasses.start()
        }
        if (updates == null) updates = lifecycleScope.launch { changes().conflate().collect { update() } }
        return START_STICKY
    }

    override fun onDestroy() {
        if (awake.isHeld) awake.release()
        super.onDestroy()
    }

    private val listening get() = controller.microphone.value == Microphone.Phone

    /** Whatever changes the card. */
    private fun changes(): Flow<Any?> {
        val looks = IntentFilter(Intent.ACTION_TIME_TICK).apply {
            addAction(Intent.ACTION_SCREEN_ON)
            addAction(Intent.ACTION_CONFIGURATION_CHANGED)
        }
        return merge(
            graph.glasses.state, graph.settings.settings, controller.onGlasses, controller.microphone, controller.timer,
            controller.captions.lines, broadcasts(looks), seconds(),
            controller.assistant.chat.map { it.phase }.distinctUntilChanged(),
            controller.assistant.chat.onEach { delay(TEXT_PAUSE) }, // an answer arrives word by word
        )
    }

    /** Every second of a timer, while somebody can see it. The digits on the card stand still while the screen is off. */
    private fun seconds() = channelFlow {
        val screen = IntentFilter(Intent.ACTION_SCREEN_ON).apply { addAction(Intent.ACTION_SCREEN_OFF) }
        val visible = broadcasts(screen).map { it.action == Intent.ACTION_SCREEN_ON }.onStart { emit(power.isInteractive) }.onEach { drawn = null }
        combine(controller.timer, visible) { timer, on -> timer.takeIf { on } }.collectLatest { timer ->
            while (timer != null) {
                send(Unit)
                delay(timer.left.inWholeMilliseconds.mod(1000L) + 1)
            }
        }
    }

    private var drawn: Any? = null
    private var extended = -QUIET_MS

    private suspend fun update() {
        if (graph.glasses.state.value == LinkState.Off && !listening) {
            ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
            return stopSelf()
        }
        val scene = controller.scene()
        if (scene.javaClass != hidden) hidden = null
        val settings = graph.settings.settings.value
        // The clock and the timer go on by themselves. Everything else is worth a new card only when it changed.
        val content = listOf(scene, settings, listening, resources.configuration.locales, now(scene))
        if (hidden != null || content == drawn) return
        drawn = content
        show(withContext(Dispatchers.Default) { card.draw(scene, settings) }, listening)
        // Who adds one minute often adds more, and a new card would take away the key from under the finger.
        do delay(if (scene is Scene.Update) UPDATE_PAUSE else PAUSE) while (SystemClock.elapsedRealtime() - extended < QUIET_MS)
    }

    private fun now(scene: Scene) = when (scene) {
        is Scene.Countdown -> scene.timer.seconds / Card.COUNTDOWN_SECONDS
        is Scene.Home -> phoneTime(this).unixSeconds / 60
        else -> null
    }

    private fun show(card: NotificationCompat.Builder, listening: Boolean) {
        var wanted = 0
        if (canConnect(this)) wanted = wanted or ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE
        if (listening && granted(this, Manifest.permission.RECORD_AUDIO)) wanted = wanted or ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
        if (wanted == 0) return
        if (wanted == types) return notifications.notify(ID, card.build())
        types = try {
            ServiceCompat.startForeground(this, ID, card.build(), wanted)
            wanted
        } catch (e: IllegalStateException) {
            // Android refuses when the app is in the background. The link still works until the process ends.
            Log.w("GlassesService", "Not in the foreground", e)
            0
        } catch (e: SecurityException) {
            Log.w("GlassesService", "Not in the foreground", e)
            0
        }
        if (types == 0) notifications.notify(ID, this.card.plain(card).build())
    }

    private fun press(press: Press): PendingIntent {
        // Only the app can ask for the microphone of the phone.
        val listens = press == Press.Captions || press == Press.Ask
        if (listens && controller.nextMicrophone == Microphone.Phone && !granted(this, Manifest.permission.RECORD_AUDIO)) return openApp(this)
        return PendingIntent.getService(this, 0, Intent(this, GlassesService::class.java).setAction(press.name), PendingIntent.FLAG_IMMUTABLE)
    }

    companion object {
        private const val ID = 1
        private const val LISTEN = "listen"
        private const val MAX_WORK_MS = 4 * 60 * 60 * 1000L

        /** Android drops notifications when an app has more than five in a second, and there is also a live one. */
        private val PAUSE = 400.milliseconds
        private val UPDATE_PAUSE = 1.seconds
        private val TEXT_PAUSE = 1.5.seconds
        private const val QUIET_MS = 700L

        val CONNECT_PERMISSIONS = listOf(Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT)

        fun canConnect(context: Context) = CONNECT_PERMISSIONS.all { granted(context, it) }

        fun connect(context: Context) = start(context, null)

        fun disconnect(context: Context) {
            context.startService(Intent(context, GlassesService::class.java).setAction(Press.Disconnect.name))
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
