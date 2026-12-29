package dev.netrunners.visionone.glasses

import dev.netrunners.visionone.protocol.AssistantState
import dev.netrunners.visionone.protocol.GlassesMessage
import dev.netrunners.visionone.protocol.PhoneMessage
import dev.netrunners.visionone.protocol.PhoneMessage.Assistant
import dev.netrunners.visionone.protocol.PhoneMessage.Caption
import dev.netrunners.visionone.protocol.SoundDecoder
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeMark
import kotlin.time.TimeSource
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.onCompletion

sealed interface LinkState {
    data object Off : LinkState
    data object BluetoothOff : LinkState
    data object Searching : LinkState
    data object Connecting : LinkState

    /** The glasses show a code that has to be entered on the phone. */
    data object Pairing : LinkState

    /** The glasses forgot this phone. The old pairing has to be removed in the Bluetooth settings. */
    data object PairAgain : LinkState
    data class Connected(
        val info: GlassesMessage.Info,
        val status: GlassesMessage.Status? = null,
        val worn: Boolean = true,
        val look: GlassesMessage.Look = GlassesMessage.Look.Unknown,
    ) : LinkState

    /** The glasses are getting a new program. They start again when they have all of it. */
    data class Updating(val percent: Int) : LinkState
}

/** The connection to one pair of glasses. */
interface Glasses {
    val state: StateFlow<LinkState>

    /** What the wearer does: says the wake word, makes a gesture or walks. After a wake word, [sound] has everything that was said next. */
    val events: Flow<GlassesMessage>

    /** What the microphone of the glasses hears, as 16 kHz mono 16-bit PCM. They have to be told to send it. */
    fun sound(): Flow<ByteArray>

    /** Finds the glasses and stays connected until [stop]. */
    fun start()
    fun stop()

    /** Forgets the paired glasses, so that [start] looks for new ones. */
    suspend fun forget()

    /** Queues a message. It is dropped when the glasses are not connected. */
    fun send(message: PhoneMessage)

    /** Gives connected glasses a new program. [state] tells how far it is. */
    fun update(program: ByteArray)
}

/** Keeps the sound of the glasses until the speech model is ready for it. */
class SoundInbox(private val clock: TimeSource = TimeSource.Monotonic) {
    private val waiting = Channel<ByteArray>(MAX_PACKETS, BufferOverflow.DROP_OLDEST)
    private var decoder = SoundDecoder()
    private var openSince: TimeMark? = null

    /** The glasses heard the wake word, so what follows is a question. */
    @Synchronized
    fun open() {
        do { /* throw away what is left */ } while (waiting.tryReceive().isSuccess)
        decoder = SoundDecoder()
        openSince = clock.markNow()
    }

    @Synchronized
    fun put(packet: ByteArray) {
        if (openSince != null) waiting.trySend(decoder.decode(packet))
    }

    fun sound(): Flow<ByteArray> = flow {
        if (!isFresh()) open()
        for (piece in waiting) emit(piece)
    }.onCompletion { close() }

    /** Nobody wants the sound of a wake word that was a while ago. */
    @Synchronized
    private fun isFresh() = openSince?.let { it.elapsedNow() < MAX_AGE } == true

    @Synchronized
    private fun close() {
        openSince = null
    }

    private companion object {
        const val MAX_PACKETS = 1000 // half a minute
        val MAX_AGE = 5.seconds
    }
}

/** Messages waiting for the radio. Newer ones replace those that no longer matter. */
class Outbox {
    private val waiting = ArrayDeque<PhoneMessage>()

    @Synchronized
    fun put(message: PhoneMessage) {
        val last = waiting.lastOrNull()
        if (message is Assistant && message.state == AssistantState.Append && last is Assistant && last.state == AssistantState.Append &&
            (last.text.length + message.text.length) * MAX_BYTES_PER_CHAR < MAX_TEXT
        ) {
            waiting[waiting.lastIndex] = Assistant(AssistantState.Append, last.text + message.text)
            return
        }
        val old = waiting.indexOfFirst { replaces(message, it) }
        if (old >= 0) waiting[old] = message else waiting.addLast(message)
    }

    @Synchronized
    fun take(): PhoneMessage? = waiting.removeFirstOrNull()

    @Synchronized
    fun clear() = waiting.clear()

    private fun replaces(new: PhoneMessage, old: PhoneMessage) = when (new) {
        is Caption -> old is Caption && old.line == new.line
        is PhoneMessage.Time, is PhoneMessage.Display, is PhoneMessage.Music, is PhoneMessage.Timer, is PhoneMessage.Microphone,
        is PhoneMessage.Motion, is PhoneMessage.LearnLook, is PhoneMessage.Question, is PhoneMessage.StepsToday,
        -> new::class == old::class
        else -> false
    }

    private companion object {
        const val MAX_BYTES_PER_CHAR = 3
        const val MAX_TEXT = 1000
    }
}
