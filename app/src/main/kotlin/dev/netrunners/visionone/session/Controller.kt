package dev.netrunners.visionone.session

import dev.netrunners.visionone.Settings
import dev.netrunners.visionone.SettingsStore
import dev.netrunners.visionone.ai.AiEngine
import dev.netrunners.visionone.glasses.Glasses
import dev.netrunners.visionone.glasses.LinkState
import dev.netrunners.visionone.protocol.Mode
import dev.netrunners.visionone.protocol.PhoneMessage
import kotlin.time.Duration
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeMark
import kotlin.time.TimeSource
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

data class RunningTimer(val request: TimerRequest, val end: TimeMark) {
    val left: Duration get() = -end.elapsedNow()
}

/** Decides what the glasses show, and keeps them up to date when they reconnect. */
class Controller(
    private val scope: CoroutineScope,
    val glasses: Glasses,
    val engine: AiEngine,
    private val settings: SettingsStore,
    audio: () -> Flow<ByteArray>,
    private val preview: (ByteArray) -> Unit,
    private val time: () -> PhoneMessage.Time,
    private val clock: TimeSource = TimeSource.Monotonic,
) {
    private val _mode = MutableStateFlow(Mode.Clock)
    val mode: StateFlow<Mode> = _mode.asStateFlow()

    private val _timer = MutableStateFlow<RunningTimer?>(null)
    val timer: StateFlow<RunningTimer?> = _timer.asStateFlow()

    private val _music = MutableStateFlow<PhoneMessage.Music?>(null)
    val music: StateFlow<PhoneMessage.Music?> = _music.asStateFlow()

    /** True while the microphone is in use. */
    private val _listening = MutableStateFlow(false)
    val listening: StateFlow<Boolean> = _listening.asStateFlow()

    /** The last thing that went wrong, until the user has seen it. */
    val problem = MutableStateFlow<String?>(null)

    val captions = Captions(engine, settings, audio, ::send)
    val assistant = Assistant(engine, settings, audio, ::send, ::startTimer)

    private var work: Job? = null
    private var timerJob: Job? = null
    private var idle: Job? = null

    init {
        scope.launch {
            glasses.state.map { it is LinkState.Connected }.distinctUntilChanged().collect { if (it) resync() }
        }
        scope.launch {
            settings.settings.map { it.display() }.distinctUntilChanged().collect(glasses::send)
        }
        scope.launch {
            // Also corrects the glasses' clock, which drifts a little.
            while (true) {
                sendTime()
                delay(1.hours)
            }
        }
    }

    fun show(mode: Mode) {
        if (mode == _mode.value) return
        stopWork()
        _mode.value = mode
        send(PhoneMessage.SetMode(mode))
        if (mode == Mode.Music) _music.value?.let(::send)
        // The models take a lot of memory, so they only stay for a while.
        idle?.cancel()
        if (mode == Mode.Clock || mode == Mode.Music) {
            idle = scope.launch {
                delay(2.minutes)
                engine.release()
            }
        }
    }

    fun startCaptions() {
        show(Mode.Captions)
        startWork(listens = true) { captions.run() }
    }

    fun listenForQuestion() {
        show(Mode.Assistant)
        startWork(listens = true) { assistant.listen(settings.current().spokenByUser) }
    }

    fun ask(question: String) {
        if (question.isBlank()) return
        show(Mode.Assistant)
        startWork(listens = false) { assistant.ask(question) }
    }

    fun stopWork() {
        work?.cancel()
        work = null
        _listening.value = false
    }

    fun startTimer(request: TimerRequest) {
        _timer.value = RunningTimer(request, clock.markNow() + request.seconds.seconds)
        send(PhoneMessage.Timer(request.seconds, request.label))
        timerJob?.cancel()
        timerJob = scope.launch {
            delay(request.seconds.seconds)
            _timer.value = null
        }
    }

    fun cancelTimer() {
        timerJob?.cancel()
        _timer.value = null
        send(PhoneMessage.Timer(0))
    }

    fun notification(app: String, title: String, body: String) = send(PhoneMessage.Notification(NOTIFICATION_SECONDS, app, title, body))

    fun setMusic(music: PhoneMessage.Music?) {
        if (music == _music.value) return
        _music.value = music
        send(music ?: PhoneMessage.Music(playing = false, 0, 0, "", ""))
    }

    fun sendTime() = send(time())

    private fun startWork(listens: Boolean, block: suspend () -> Unit) {
        stopWork()
        idle?.cancel()
        problem.value = null
        _listening.value = listens
        work = scope.launch {
            try {
                block()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                problem.value = e.message ?: e.javaClass.simpleName
            }
            _listening.value = false
        }
    }

    private suspend fun resync() {
        sendTime()
        glasses.send(settings.current().display())
        glasses.send(PhoneMessage.SetMode(_mode.value))
        _timer.value?.let { glasses.send(PhoneMessage.Timer(it.left.inWholeSeconds.coerceAtLeast(1), it.request.label)) }
        _music.value?.let(glasses::send)
        if (_mode.value == Mode.Captions) captions.resend()
    }

    private fun send(message: PhoneMessage) {
        preview(message.encode())
        glasses.send(message)
    }

    private companion object {
        const val NOTIFICATION_SECONDS = 7
        fun Settings.display() = PhoneMessage.Display(brightness, screenOffSeconds, mirror, rotated)
    }
}
