package dev.netrunners.visionone.session

import dev.netrunners.visionone.Settings
import dev.netrunners.visionone.SettingsStore
import dev.netrunners.visionone.ai.AiEngine
import dev.netrunners.visionone.glasses.Glasses
import dev.netrunners.visionone.glasses.LinkState
import dev.netrunners.visionone.protocol.GlassesMessage
import dev.netrunners.visionone.protocol.GlassesMessage.Gesture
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
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull

data class RunningTimer(val request: TimerRequest, val end: TimeMark) {
    val left: Duration get() = -end.elapsedNow()

    /** The time left as it is shown everywhere, which reaches zero at the end and not a second before. */
    val seconds: Long get() = ((left.inWholeMilliseconds + 999) / 1000).coerceAtLeast(1)
}

enum class Microphone { Phone, Glasses }

private val Glasses.link get() = state.value as? LinkState.Connected
private val Glasses.info get() = link?.info

/** Decides what the glasses show, and keeps them up to date when they reconnect. */
class Controller(
    private val scope: CoroutineScope,
    val glasses: Glasses,
    val engine: AiEngine,
    private val settings: SettingsStore,
    private val steps: Steps,
    phone: Phone,
    web: Web,
    private val phoneMicrophone: () -> Flow<ByteArray>,
    private val preview: (ByteArray) -> Unit,
    private val time: () -> PhoneMessage.Time,
    /** The language of the texts on the glasses follows the app. */
    private val serbian: () -> Boolean = { false },
    private val clock: TimeSource = TimeSource.Monotonic,
    private val now: () -> LocalDateTime = LocalDateTime::now,
    private val log: (Throwable) -> Unit = {},
) {
    /** The mode that is open in the app. The glasses only follow once it has something to show. */
    private val _mode = MutableStateFlow(Mode.Clock)
    val mode: StateFlow<Mode> = _mode.asStateFlow()

    private val _timer = MutableStateFlow<RunningTimer?>(null)
    val timer: StateFlow<RunningTimer?> = _timer.asStateFlow()

    private val _music = MutableStateFlow<PhoneMessage.Music?>(null)
    val music: StateFlow<PhoneMessage.Music?> = _music.asStateFlow()

    /** The next turn of a navigation app, while there is a way to follow. The wearer may not want to see it. */
    private val turn = MutableStateFlow<PhoneMessage.Navigation?>(null)
    private val turnsAway = MutableStateFlow(false)
    private val navigation = combine(settings.settings, turn, turnsAway) { s, turn, away -> turn.takeIf { s.navigation && !away } }
        .stateIn(scope, SharingStarted.Eagerly, null)

    private val today = MutableStateFlow(now().toLocalDate())

    /** Null when the glasses do not count them. */
    val stepsToday: StateFlow<Int?> = combine(steps.log, settings.settings, today) { log, s, day -> log.on(day).takeIf { s.steps && log.start != null } }
        .stateIn(scope, SharingStarted.Eagerly, null)

    /** The microphone that is in use, if any. */
    private val _microphone = MutableStateFlow<Microphone?>(null)
    val microphone: StateFlow<Microphone?> = _microphone.asStateFlow()

    /** True while there is something to do, also when the screen of the phone is off. */
    private val _working = MutableStateFlow(false)
    val working: StateFlow<Boolean> = _working.asStateFlow()

    /** The last thing that went wrong, until the user has seen it. */
    val problem = MutableStateFlow<String?>(null)

    val captions = Captions(engine, settings, ::audio, ::send, ::report)
    val assistant = Assistant(engine, settings, phone, web, ::audio, ::send, ::startTimer, ::showSoon, ::confirm, now, log)

    /** What the glasses show. Captions only while they run, and an answer until it was read. */
    private val _onGlasses = MutableStateFlow(Mode.Clock)
    val onGlasses: StateFlow<Mode> = _onGlasses.asStateFlow()

    /** An update comes first, then what the glasses were asked for, then the timer. */
    fun scene(): Scene {
        val link = glasses.state.value
        val timer = _timer.value
        return when {
            link is LinkState.Updating -> Scene.Update(link.percent)
            onGlasses.value == Mode.Captions -> Scene.Captions(captions.lines.value.lastOrNull { it.final })
            onGlasses.value == Mode.Assistant -> Scene.Answer(assistant.chat.value)
            timer != null -> Scene.Countdown(timer)
            link is LinkState.Connected && link.worn -> Scene.Home(link.status?.batteryPercent, stepsToday.value)
            else -> Scene.Link(link)
        }
    }

    private var work: Job? = null
    private var timerJob: Job? = null
    private var idle: Job? = null

    /** An answer leaves the glasses by itself, and captions that it interrupted go on. */
    private var leaving: Job? = null
    private var captionsGoOn = false

    /** The question that is on the glasses. */
    @Volatile
    private var asked: CompletableDeferred<Gesture?>? = null
    private val asking = Mutex()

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
            settings.settings.map { it.motion() }.distinctUntilChanged().collect(glasses::send)
        }
        scope.launch {
            stepsToday.collect { send(PhoneMessage.StepsToday(it ?: 0)) }
        }
        scope.launch {
            navigation.collect { send(it ?: PhoneMessage.NavigationOver) }
        }
        scope.launch {
            glasses.state.map { (it as? LinkState.Connected)?.worn }.distinctUntilChanged().collect { worn ->
                if (worn != true) asked?.complete(null)
                if (worn == false && _microphone.value == Microphone.Glasses) stopWork()
            }
        }
        scope.launch {
            glasses.events.collect {
                when (it) {
                    GlassesMessage.Wake -> wake()
                    Gesture.DoubleTap -> if (asked?.complete(Gesture.DoubleTap) != true) next()
                    is Gesture -> asked?.complete(it)
                    is GlassesMessage.Steps -> steps.add(it, now().toLocalDate().takeIf { settings.current().steps })
                    else -> Unit
                }
            }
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
    fun startCaptions(microphone: Microphone = nextMicrophone) {
        show(Mode.Captions)
        startWork(Mode.Captions, microphone) { captions.run() }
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

    /** A double tap puts away an answer or captions. Otherwise it leads to the next screen: music, captions and the clock again. */
    @Synchronized
    private fun next() {
        val hears = engine.available && glasses.info?.hasMicrophone == true
        when {
            onGlasses.value == Mode.Assistant -> dismiss()
            onGlasses.value == Mode.Captions -> stopWork()
            onGlasses.value == Mode.Clock && _music.value != null -> show(Mode.Music)
            hears -> startCaptions(Microphone.Glasses)
            else -> show(Mode.Clock)
        }
    }

    /** Whether somebody wears glasses that notice a nod. */
    val canAsk get() = settings.settings.value.nod && glasses.link?.let { it.worn && it.info.hasMotion } == true

    /** Asks the wearer, who nods or shakes the head. A double tap also ends the question. Null when nobody answers in time. */
    suspend fun confirm(question: String, within: Duration): Gesture? = asking.withLock {
        if (!canAsk) return null
        val answer = CompletableDeferred<Gesture?>()
        asked = answer
        try {
            send(PhoneMessage.Question(within.inWholeSeconds.toInt(), question))
            withTimeoutOrNull(within) { answer.await() }
        } finally {
            asked = null
            send(PhoneMessage.Question(0))
        }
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
    private fun showSoon(wanted: Command.Show) {
        captionsGoOn = false
        if (wanted.turns == true) turnsAway.value = false
        if (wanted.turns == false) hideTurns()
        scope.launch { if (wanted.mode == Mode.Captions) startCaptions() else show(wanted.mode) }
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
        if (onGlasses.value == Mode.Captions || !assistant.hasAnswer) return leave()
        leaving = scope.launch {
            delay(assistant.readingTime)
            leave()
        }
    }

    /** Puts an answer away before its time. */
    private fun dismiss() {
        val goOn = captionsGoOn
        stopWork()
        leaving?.cancel()
        captionsGoOn = goOn
        leave()
    }

    @Synchronized
    private fun leave() = if (captionsGoOn) startCaptions() else present(Mode.Clock)

    fun startTimer(request: TimerRequest) = begin(RunningTimer(request, clock.markNow() + request.seconds.seconds))

    /** Gives the running timer more time. */
    fun extendTimer(time: Duration) {
        val old = _timer.value ?: return
        begin(RunningTimer(old.request.copy(seconds = old.request.seconds + time.inWholeSeconds), old.end + time))
    }

    private fun begin(timer: RunningTimer) {
        _timer.value = timer
        send(PhoneMessage.Timer(timer.seconds, timer.request.label))
        timerJob?.cancel()
        timerJob = scope.launch {
            delay(timer.left)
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

    /** Without a [turn] there is no way to follow any more. */
    fun setNavigation(turn: PhoneMessage.Navigation?) {
        if (turn == null) turnsAway.value = false
        this.turn.value = turn
    }

    /** Keeps the rest of the way off the glasses. Returns whether there is one. */
    fun hideTurns(): Boolean {
        turnsAway.value = turn.value != null
        return turnsAway.value
    }

    fun sendTime() {
        today.value = now().toLocalDate()
        send(time())
    }

    /** The phone has another language now. It also decides how the clock looks. */
    fun languageChanged() {
        scope.launch {
            sendDisplay(settings.current().display())
            sendTime()
        }
    }

    private fun audio() = if (_microphone.value == Microphone.Glasses) glasses.sound() else phoneMicrophone()

    private fun startWork(mode: Mode, microphone: Microphone?, block: suspend () -> Unit) {
        val before = work
        before?.cancel()
        leaving?.cancel()
        captionsGoOn = false
        present(mode)
        idle?.cancel()
        problem.value = null
        _microphone.value = microphone
        _working.value = true
        work = scope.launch {
            before?.join() // what it still has to put in order must not touch the new work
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
        glasses.send(settings.current().motion())
        glasses.send(PhoneMessage.StepsToday(stepsToday.value ?: 0))
        glasses.send(PhoneMessage.SetMode(onGlasses.value))
        _timer.value?.let { glasses.send(PhoneMessage.Timer(it.seconds, it.request.label)) }
        _music.value?.let(glasses::send)
        navigation.value?.let(glasses::send)
        if (onGlasses.value == Mode.Captions) captions.resend()
    }

    @Synchronized
    private fun present(mode: Mode) {
        if (mode == onGlasses.value) return
        _onGlasses.value = mode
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

    private fun Settings.display() = PhoneMessage.Display(brightness, screenOff(glasses.info), mirror, rotated, serbian())
    private fun Settings.motion() = PhoneMessage.Motion(doubleTap, lookUp, nod, takenOff)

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
