package dev.netrunners.visionone

import android.content.Context
import android.content.IntentFilter
import android.media.MediaMetadata
import android.media.session.MediaSession
import android.media.session.PlaybackState
import android.os.Build
import android.os.SystemClock
import dev.netrunners.visionone.ai.AiEngine
import dev.netrunners.visionone.ai.EngineActivity
import dev.netrunners.visionone.ai.Heard
import dev.netrunners.visionone.ai.Language
import dev.netrunners.visionone.ai.ModelOption
import dev.netrunners.visionone.ai.QvacEngine
import dev.netrunners.visionone.ai.Turn
import dev.netrunners.visionone.ai.microphone
import dev.netrunners.visionone.glasses.BleGlasses
import dev.netrunners.visionone.glasses.Glasses
import dev.netrunners.visionone.glasses.LinkState
import dev.netrunners.visionone.glasses.Program
import dev.netrunners.visionone.protocol.GlassesMessage
import dev.netrunners.visionone.protocol.PhoneMessage
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** Debug builds on the emulator, which has no glasses and cannot run the AI models, use stand-ins with fixed answers. */
private val emulator = "arm64-v8a" !in Build.SUPPORTED_ABIS || Build.HARDWARE in setOf("ranchu", "goldfish")

fun createGlasses(context: Context, scope: CoroutineScope, settings: SettingsStore): Glasses =
    if (emulator) DemoGlasses(context, scope).also { playDemoMusic(context) } else BleGlasses(context, scope, settings)

fun createEngine(context: Context): AiEngine {
    recording = File(context.filesDir, "speech.wav").takeIf { emulator && it.exists() }
    return if (emulator && recording == null) DemoEngine() else QvacEngine(context)
}

fun createMicrophone(): Flow<ByteArray> = recording?.let(::play) ?: if (emulator) emptyFlow() else microphone()

/**
 * With this file in the app's folder, the emulator runs the real models on it instead of the stand-ins.
 * It has to be 16 kHz mono 16-bit, and the app installed with `adb install --abi arm64-v8a`.
 */
private var recording: File? = null

private fun play(file: File): Flow<ByteArray> = flow {
    val piece = 3200
    val sound = file.readBytes().drop(44).chunked(piece) { it.toByteArray() }
    for (part in sound) {
        emit(part)
        delay(100)
    }
    while (true) {
        emit(ByteArray(piece))
        delay(100)
    }
}

private var demoMusic: MediaSession? = null

/** A media session like the one of a real player, for the music screen. */
private fun playDemoMusic(context: Context) = MediaSession(context, "demo").run {
    demoMusic = this // a session without a reference is closed
    setMetadata(
        MediaMetadata.Builder()
            .putString(MediaMetadata.METADATA_KEY_TITLE, "Blinding Lights")
            .putString(MediaMetadata.METADATA_KEY_ARTIST, "The Weeknd")
            .putLong(MediaMetadata.METADATA_KEY_DURATION, 200_000)
            .build(),
    )
    var position = 83_000L
    var since = 0L // 0 while it is paused
    fun play(on: Boolean) {
        val now = SystemClock.elapsedRealtime()
        if (since > 0) position += now - since
        since = if (on) now else 0
        setPlaybackState(PlaybackState.Builder().setState(if (on) PlaybackState.STATE_PLAYING else PlaybackState.STATE_PAUSED, position, 1f).build())
    }
    setCallback(
        object : MediaSession.Callback() {
            override fun onPlay() = play(true)
            override fun onPause() = play(false)
        },
    )
    play(true)
    isActive = true
}

/** What somebody says next to the glasses of the demo. */
private var demoWords: String? = null

/**
 * To try the wake word, say something to the glasses of the demo:
 * `adb shell am broadcast -a dev.netrunners.visionone.SAY -p dev.netrunners.visionone --es words "'Probudi me u 7'"`.
 * With `--ez old true` they have an older program instead, which the app can replace.
 *
 * With `-a dev.netrunners.visionone.MOVE` it is `--es head tap`, `yes`, `no`, `off` or `on`, and `--ei steps 1200` walks that far.
 */
private class DemoGlasses(private val context: Context, private val scope: CoroutineScope) : Glasses {
    override val state = MutableStateFlow<LinkState>(LinkState.Off)
    override val events = MutableSharedFlow<GlassesMessage>(extraBufferCapacity = 1)
    private var link: Job? = null
    private var lesson: Job? = null
    private var walked = 0L
    private val build = Program.forBoard(2, context.assets)?.build ?: 0

    init {
        scope.launch {
            context.broadcasts(IntentFilter("dev.netrunners.visionone.SAY")).collect {
                if (state.value !is LinkState.Connected) return@collect
                if (it.getBooleanExtra("old", false)) return@collect connect(build = 1)
                demoWords = it.getStringExtra("words")
                events.emit(GlassesMessage.Wake)
            }
        }
        scope.launch {
            context.broadcasts(IntentFilter("dev.netrunners.visionone.MOVE")).collect {
                when (it.getStringExtra("head")) {
                    "tap" -> events.emit(GlassesMessage.Gesture.DoubleTap)
                    "yes" -> events.emit(GlassesMessage.Gesture.Yes)
                    "no" -> events.emit(GlassesMessage.Gesture.No)
                    "off" -> connected { copy(worn = false) }
                    "on" -> connected { copy(worn = true) }
                }
                walked += it.getIntExtra("steps", 0)
                events.emit(GlassesMessage.Steps(1, walked))
            }
        }
    }

    private fun connected(change: LinkState.Connected.() -> LinkState) = state.update { if (it is LinkState.Connected) it.change() else it }

    /** They learn how to look up from somebody who does it. */
    private fun learn(on: Boolean) {
        lesson?.cancel()
        if (!on) return connected { copy(look = GlassesMessage.Look.Failed) }
        lesson = scope.launch {
            for (step in listOf(GlassesMessage.Look.Straight, GlassesMessage.Look.Up, GlassesMessage.Look.Known)) {
                connected { copy(look = step) }
                delay(3000)
            }
        }
    }

    override fun start() {
        if (state.value != LinkState.Off) return
        state.value = LinkState.Searching
        connect(build)
    }

    private fun connect(build: Long) {
        link?.cancel()
        link = scope.launch {
            delay(1500)
            val info = GlassesMessage.Info(1, 2, 160, 80, 0b11111, "2.0.0-dev", build, listOf("Hey, Vision", "Jarvis", "Computer", "Hi, ESP"))
            state.value = LinkState.Connected(info, GlassesMessage.Status(76, 3912))
        }
    }

    override fun stop() {
        link?.cancel()
        state.value = LinkState.Off
    }

    override suspend fun forget() = stop()
    override fun send(message: PhoneMessage) {
        if (message is PhoneMessage.LearnLook) learn(message.on)
    }

    override fun sound() = emptyFlow<ByteArray>()

    override fun update(program: ByteArray) {
        link?.cancel()
        link = scope.launch {
            for (percent in 0..100) {
                state.value = LinkState.Updating(percent)
                delay(60)
            }
            state.value = LinkState.Connecting
            connect(build)
        }
    }
}

private class DemoEngine : AiEngine {
    override val name = "Demo"
    override val available = true
    override val speechModels = listOf(ModelOption("a", "Whisper Small", 264), ModelOption("b", "Whisper Base", 81))
    override val assistantModels = listOf(ModelOption("a", "Gemma 4 E2B", 3462), ModelOption("b", "Qwen3.5 2B", 1280))
    override val activity = MutableStateFlow<EngineActivity>(EngineActivity.Idle)
    private var questions = 0

    override fun transcribe(audio: Flow<ByteArray>, language: Language, model: String?): Flow<Heard> = flow {
        delay(1500)
        demoWords?.let {
            demoWords = null
            emit(Heard.Final(it))
            return@flow emit(Heard.EndOfTurn)
        }
        if (language == Language.Serbian) {
            emit(Heard.Final(listOf("Koliko ljudi živi u Beogradu?", "A u Nišu?", "Tajmer 5 minuta")[questions++ % 3]))
            delay(300)
            emit(Heard.EndOfTurn)
            return@flow
        }
        for (sentence in PHRASES.keys) {
            val words = sentence.split(' ')
            for (n in 2 until words.size step 2) {
                emit(Heard.Partial(words.take(n).joinToString(" ")))
                delay(350)
            }
            emit(Heard.Final(sentence))
            delay(1800)
        }
        emit(Heard.EndOfTurn)
    }

    override suspend fun translate(text: String, from: Language, to: Language): String {
        delay(300)
        return PHRASES[text] ?: PHRASES.entries.firstOrNull { it.value == text }?.key ?: text
    }

    override fun answer(turns: List<Turn>, language: Language, model: String?, lookup: (suspend (String) -> String?)?): Flow<String> = flow {
        delay(700)
        val question = turns.last().text
        val (words, answer) = when {
            "gradonačelnik" in question -> "mayor of Niš" to "Gradonačelnik Niša je Dragoslav Pavlović."
            "Eiffel" in question -> "Eiffel Tower height" to "The Eiffel Tower is 330 meters tall."
            language == Language.English -> "Belgrade population" to "Belgrade has about 1.2 million people in the city itself, and about 1.7 million with its surroundings."
            "Niš" in question -> "Niš population" to "Niš ima oko 180 hiljada stanovnika u samom gradu, i oko 250 hiljada sa okolinom."
            else -> "Belgrade population" to "Beograd ima oko 1,2 miliona stanovnika u samom gradu, i oko 1,7 miliona sa okolinom."
        }
        lookup?.invoke(words)
        delay(700)
        for (word in answer.split(' ')) {
            emit("$word ")
            delay(90)
        }
    }

    override suspend fun release() = Unit

    private companion object {
        val PHRASES = linkedMapOf(
            "Nice to finally meet you." to "Drago mi je da smo se konačno upoznali.",
            "How was the trip from Belgrade?" to "Kakav je bio put iz Beograda?",
            "Shall we get some coffee before the meeting?" to "Hoćemo li na kafu pre sastanka?",
        )
    }
}
