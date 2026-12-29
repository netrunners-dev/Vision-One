package dev.netrunners.visionone.session

import dev.netrunners.visionone.Settings
import dev.netrunners.visionone.SettingsStore
import dev.netrunners.visionone.ai.AiEngine
import dev.netrunners.visionone.glasses.Glasses
import dev.netrunners.visionone.glasses.LinkState
import dev.netrunners.visionone.protocol.Mode
import dev.netrunners.visionone.protocol.PhoneMessage
import dev.netrunners.visionone.web.Web
import java.time.LocalDateTime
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
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

data class RunningTimer(val request: TimerRequest, val end: TimeMark) {
    val left: Duration get() = -end.elapsedNow()
}

enum class Microphone { Phone, Glasses }

private val Glasses.info get() = (state.value as? LinkState.Connected)?.info

/** Decides what the glasses show, and keeps them up to date when they reconnect. */
class Controller(
    private val scope: CoroutineScope,
    val glasses: Glasses,
    val engine: AiEngine,
    private val settings: SettingsStore,
    phone: Phone,
    web: Web,
    private val phoneMicrophone: () -> Flow<ByteArray>,
    private val preview: (ByteArray) -> Unit,
    private val time: () -> PhoneMessage.Time,
    /** The language of the texts on the glasses follows the app. */
    private val serbian: () -> Boolean = { false },
    private val clock: TimeSource = TimeSource.Monotonic,
    now: () -> LocalDateTime = LocalDateTime::now,
    private val log: (Throwable) -> Unit = {},
) {
    /** The mode that is open in the app. The glasses only follow once it has something to show. */
    private val _mode = MutableStateFlow(Mode.Clock)
    val mode: StateFlow<Mode> = _mode.asStateFlow()

    private val _timer = MutableStateFlow<RunningTimer?>(null)
    val timer: StateFlow<RunningTimer?> = _timer.asStateFlow()

    private val _music = MutableStateFlow<PhoneMessage.Music?>(null)
    val music: StateFlow<PhoneMessage.Music?> = _music.asStateFlow()

    /** The microphone that is in use, if any. */
    private val _microphone = MutableStateFlow<Microphone?>(null)
    val microphone: StateFlow<Microphone?> = _microphone.asStateFlow()

    /** True while there is something to do, also when the screen of the phone is off. */
    private val _working = MutableStateFlow(false)
    val working: StateFlow<Boolean> = _working.asStateFlow()

    /** The last thing that went wrong, until the user has seen it. */
    val problem = MutableStateFlow<String?>(null)

    val captions = Captions(engine, settings, ::audio, ::send, ::report)
    val assistant = Assistant(engine, settings, phone, web, ::audio, ::send, ::startTimer, ::showSoon, now, log)

    private var onGlasses = Mode.Clock
    private var work: Job? = null
    private var timerJob: Job? = null
    private var idle: Job? = null

    /** An answer leaves the glasses by itself, and captions that it interrupted go on. */
    private var leaving: Job? = null
    private var captionsGoOn = false

    init {
        scope.launch {
            glasses.state.map { it is LinkState.Connected }.distinctUntilChanged().collect { if (it) resync() }
        }
        scope.launch {
            settings.settings.map { it.display() }.distinctUntilChanged().collect(::sendDisplay)
        }
        scope.launch {
            combine(settings.settings, _microphone) { s, _ -> microphoneMessage(s) }.distinctUntilChanged().collect(glasses::send)
        }
        scope.launch {
            glasses.wakes.collect { wake() }
        }
        scope.launch {
            // Also corrects the glasses' clock, which drifts a little.
            while (true) {
                sendTime()
                delay(1.hours)
            }
        }
    }

    @Synchronized
    fun show(mode: Mode) {
        if (mode == _mode.value) return
        stopWork()
        _mode.value = mode
        present(if (mode == Mode.Music) Mode.Music else Mode.Clock)
        if (mode == Mode.Music) _music.value?.let(::send)
        if (mode == Mode.Clock || mode == Mode.Music) releaseAfter(2.minutes)
    }

    /** The models take a lot of memory, so they only stay for a while. */
    private fun releaseAfter(time: Duration) {
        idle?.cancel()
        idle = scope.launch {
            delay(time)
            engine.release()
        }
    }

    /** The one that is used when a mode starts to listen. */
    val nextMicrophone: Microphone
        get() = if (settings.settings.value.glassesMicrophone && glasses.info?.hasMicrophone == true) Microphone.Glasses else Microphone.Phone

    @Synchronized
    fun startCaptions() {
        show(Mode.Captions)
        startWork(Mode.Captions, nextMicrophone) { captions.run() }
    }

    /** New languages apply at once, also while listening. */
    fun restartCaptions() {
        if (_mode.value == Mode.Captions && _microphone.value != null) startCaptions()
    }

    @Synchronized
    fun listenForQuestion(microphone: Microphone = nextMicrophone) {
        show(Mode.Assistant)
        startWork(Mode.Assistant, microphone) { assistant.listen(settings.current().spokenByUser) }
    }

    @Synchronized
    private fun wake() {
        val interrupts = captionsGoOn || _mode.value == Mode.Captions && _microphone.value != null
        listenForQuestion(Microphone.Glasses)
        captionsGoOn = interrupts
    }

    @Synchronized
    fun ask(question: String) {
        if (question.isBlank()) return
        show(Mode.Assistant)
        startWork(Mode.Assistant, null) { assistant.ask(question, settings.current().spokenByUser) }
    }

    @Synchronized
    fun choose(choice: Choice) = startWork(Mode.Assistant, null) { assistant.choose(choice, settings.current().spokenByUser) }

    /** For the assistant, whose own work ends with this. */
    private fun showSoon(mode: Mode) {
        captionsGoOn = false
        scope.launch { if (mode == Mode.Captions) startCaptions() else show(mode) }
    }

    @Synchronized
    fun newChat() {
        assistant.clear()
        present(Mode.Clock)
    }

    @Synchronized
    fun stopWork() {
        leaving?.cancel()
        captionsGoOn = false
        if (work?.isActive != true) return
        work?.cancel()
        finishWork()
    }

    /** An answer stays on the glasses to be read. Captions and unanswered questions make way for the clock. */
    private fun finishWork() {
        _microphone.value = null
        _working.value = false
        releaseAfter(10.minutes)
        if (onGlasses == Mode.Captions || !assistant.hasAnswer) return leave()
        leaving = scope.launch {
            delay(assistant.readingTime)
            leave()
        }
    }

    @Synchronized
    private fun leave() = if (captionsGoOn) startCaptions() else present(Mode.Clock)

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

    /** The phone has another language now. It also decides how the clock looks. */
    fun languageChanged() {
        scope.launch {
            sendDisplay(settings.current().display())
            sendTime()
        }
    }

    private fun audio() = if (_microphone.value == Microphone.Glasses) glasses.sound() else phoneMicrophone()

    private fun startWork(mode: Mode, microphone: Microphone?, block: suspend () -> Unit) {
        work?.cancel()
        leaving?.cancel()
        captionsGoOn = false
        present(mode)
        idle?.cancel()
        problem.value = null
        _microphone.value = microphone
        _working.value = true
        work = scope.launch {
            try {
                block()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                report(e)
            }
            synchronized(this@Controller) { if (isActive) finishWork() }
        }
    }

    private fun report(e: Exception) {
        log(e)
        problem.value = e.message ?: e.javaClass.simpleName
    }

    private suspend fun resync() {
        sendTime()
        sendDisplay(settings.current().display())
        glasses.send(microphoneMessage(settings.current()))
        glasses.send(PhoneMessage.SetMode(onGlasses))
        _timer.value?.let { glasses.send(PhoneMessage.Timer(it.left.inWholeSeconds.coerceAtLeast(1), it.request.label)) }
        _music.value?.let(glasses::send)
        if (onGlasses == Mode.Captions) captions.resend()
    }

    @Synchronized
    private fun present(mode: Mode) {
        if (mode == onGlasses) return
        onGlasses = mode
        send(PhoneMessage.SetMode(mode))
    }

    /** The preview stays upright and on, so it only gets the language. */
    private fun sendDisplay(display: PhoneMessage.Display) {
        glasses.send(display)
        preview(display.copy(screenOffSeconds = 0, mirror = false, rotated = false).encode())
    }

    private fun send(message: PhoneMessage) {
        preview(message.encode())
        glasses.send(message)
    }

    private fun Settings.display() = PhoneMessage.Display(brightness, screenOffSeconds, mirror, rotated, serbian())

    /** The wake word works in every mode, also during captions. */
    private fun microphoneMessage(s: Settings): PhoneMessage.Microphone {
        val word = glasses.info?.wakeWords?.indexOf(s.wakeWord)?.coerceAtLeast(0) ?: 0
        val wake = s.wakeWord != Settings.NO_WAKE_WORD && engine.available
        return PhoneMessage.Microphone(send = _microphone.value == Microphone.Glasses, wake, word)
    }

    private companion object {
        const val NOTIFICATION_SECONDS = 7
    }
}
