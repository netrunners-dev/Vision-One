package dev.netrunners.visionone

import android.content.Context
import android.media.MediaMetadata
import android.media.session.MediaSession
import android.media.session.PlaybackState
import android.os.Build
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
import dev.netrunners.visionone.protocol.GlassesMessage
import dev.netrunners.visionone.protocol.PhoneMessage
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.launch

/** Debug builds on the emulator, which has no glasses and cannot run the AI models, use stand-ins with fixed answers. */
private val emulator = "arm64-v8a" !in Build.SUPPORTED_ABIS || Build.HARDWARE in setOf("ranchu", "goldfish")

fun createGlasses(context: Context, scope: CoroutineScope, settings: SettingsStore): Glasses =
    if (emulator) DemoGlasses(scope).also { playDemoMusic(context) } else BleGlasses(context, scope, settings)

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
    setPlaybackState(PlaybackState.Builder().setState(PlaybackState.STATE_PLAYING, 83_000, 1f).build())
    isActive = true
}

private class DemoGlasses(private val scope: CoroutineScope) : Glasses {
    override val state = MutableStateFlow<LinkState>(LinkState.Off)

    override fun start() {
        if (state.value != LinkState.Off) return
        state.value = LinkState.Searching
        scope.launch {
            delay(1500)
            state.value = LinkState.Connected(GlassesMessage.Info(1, 1, 160, 80, 3, "demo"), GlassesMessage.Status(76, 3912))
        }
    }

    override fun stop() {
        state.value = LinkState.Off
    }

    override suspend fun forget() = stop()
    override fun send(message: PhoneMessage) = Unit
}

private class DemoEngine : AiEngine {
    override val name = "Demo"
    override val available = true
    override val speechModels = listOf(ModelOption("a", "Whisper Small", 264), ModelOption("b", "Whisper Base", 81))
    override val assistantModels = listOf(ModelOption("a", "Qwen3.5 2B", 1280), ModelOption("b", "Qwen3 1.7B", 1056))
    override val activity = MutableStateFlow<EngineActivity>(EngineActivity.Idle)
    private var questions = 0

    override fun transcribe(audio: Flow<ByteArray>, language: Language, model: String?): Flow<Heard> = flow {
        delay(1500)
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

    override fun answer(turns: List<Turn>, language: Language, model: String?): Flow<String> = flow {
        delay(1200)
        val question = turns.last().text
        val english = language == Language.English
        val answer = when {
            english && "Novi Sad" in question -> "Novi Sad has about 260 thousand people in the city itself, and about 370 thousand with its surroundings."
            english -> "Belgrade has about 1.2 million people in the city itself, and about 1.7 million with its surroundings."
            "Niš" in question -> "Niš ima oko 180 hiljada stanovnika u samom gradu, i oko 250 hiljada sa okolinom."
            else -> "Beograd ima oko 1,2 miliona stanovnika u samom gradu, i oko 1,7 miliona sa okolinom."
        }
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
