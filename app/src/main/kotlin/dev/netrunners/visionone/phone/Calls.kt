package dev.netrunners.visionone.phone

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.Build
import android.telecom.Call
import android.telecom.CallEndpoint
import android.telecom.InCallService
import android.telecom.VideoProfile
import androidx.annotation.RequiresApi
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/** Where a call is heard. [Other] are headphones, a car or a watch. */
enum class Output { Ear, Loudspeaker, Other }

/** The calls of the phone, for as long as there are any. */
interface OngoingCalls {
    /** Null until there is something to hear. */
    val output: StateFlow<Output?>
    fun use(output: Output)

    /** Answers the call that rings, or declines it. Returns false when none rings. */
    fun answer(yes: Boolean): Boolean
}

/**
 * Phone calls that the glasses answer or start. [ongoing] stays null when the user has not allowed this, see [Association].
 * [covered] says whether the phone is in a pocket.
 */
@OptIn(FlowPreview::class)
class Calls(
    private val scope: CoroutineScope,
    private val covered: Flow<Boolean>,
    private val ongoing: StateFlow<OngoingCalls?>,
    private val loudInPocket: suspend () -> Boolean,
) {
    private var following: Job? = null

    /** Returns false when this app may not do it, or does not know the call. */
    fun answer(yes: Boolean): Boolean {
        val calls = ongoing.value ?: return false
        if (yes) follow()
        return calls.answer(yes)
    }

    /** Makes the next call loud while the phone is in a pocket. When it comes out, the call goes on like any other. */
    @Synchronized
    fun follow() {
        following?.cancel()
        following = scope.launch {
            if (!loudInPocket() || withTimeoutOrNull(1.seconds) { covered.first() } != true) return@launch
            val calls = withTimeoutOrNull(10.seconds) { ongoing.filterNotNull().first() } ?: return@launch
            val loud = launch {
                // Headphones take a moment to connect, and come first.
                if (calls.output.filterNotNull().debounce(500.milliseconds).first() != Output.Ear) return@launch
                calls.use(Output.Loudspeaker)
                covered.debounce(1.seconds).first { !it }
                if (calls.output.value == Output.Loudspeaker) calls.use(Output.Ear)
            }
            ongoing.first { it == null }
            loud.cancel()
        }
    }
}

/** Android binds this during calls, once the user has allowed it for the glasses, see [Association]. */
@RequiresApi(Build.VERSION_CODES.UPSIDE_DOWN_CAKE)
class CallService : InCallService(), OngoingCalls {
    override val output = MutableStateFlow<Output?>(null)
    private var possible = emptyList<CallEndpoint>()
    private var current: CallEndpoint? = null

    private val callback = object : Call.Callback() {
        override fun onStateChanged(call: Call, state: Int) = update()
    }

    override fun onCallAdded(call: Call) {
        call.registerCallback(callback)
        ongoingCalls.value = this
        update()
    }

    override fun onCallRemoved(call: Call) {
        call.unregisterCallback(callback)
        if (calls.isEmpty()) ongoingCalls.value = null
    }

    override fun onDestroy() {
        ongoingCalls.compareAndSet(this, null)
        super.onDestroy()
    }

    override fun onAvailableCallEndpointsChanged(available: List<CallEndpoint>) {
        possible = available
    }

    override fun onCallEndpointChanged(endpoint: CallEndpoint) {
        current = endpoint
        update()
    }

    private fun update() {
        val audible = calls.any { it.details.state == Call.STATE_ACTIVE || it.details.state == Call.STATE_DIALING }
        output.value = current?.takeIf { audible }?.output
    }

    override fun use(output: Output) {
        possible.firstOrNull { it.output == output }?.let { requestCallEndpointChange(it, mainExecutor) {} }
    }

    override fun answer(yes: Boolean): Boolean {
        val call = calls.firstOrNull { it.details.state == Call.STATE_RINGING } ?: return false
        if (yes) call.answer(VideoProfile.STATE_AUDIO_ONLY) else call.reject(Call.REJECT_REASON_DECLINED)
        return true
    }

    private val CallEndpoint.output
        get() = when (endpointType) {
            CallEndpoint.TYPE_EARPIECE -> Output.Ear
            CallEndpoint.TYPE_SPEAKER -> Output.Loudspeaker
            else -> Output.Other
        }
}

/** Set by [CallService]. */
val ongoingCalls = MutableStateFlow<OngoingCalls?>(null)

/** Whether something is right in front of the screen. The sensor is made for the ear, but it knows a pocket as well. */
fun covered(context: Context): Flow<Boolean> = callbackFlow {
    val sensors = context.getSystemService(SensorManager::class.java)
    val sensor = sensors.getDefaultSensor(Sensor.TYPE_PROXIMITY)
    val listener = object : SensorEventListener {
        override fun onSensorChanged(event: SensorEvent) {
            trySend(event.values[0] < event.sensor.maximumRange.coerceAtMost(5f))
        }

        override fun onAccuracyChanged(sensor: Sensor, accuracy: Int) = Unit
    }
    if (sensor == null) trySend(false) else sensors.registerListener(listener, sensor, SensorManager.SENSOR_DELAY_NORMAL)
    awaitClose { sensors.unregisterListener(listener) }
}
