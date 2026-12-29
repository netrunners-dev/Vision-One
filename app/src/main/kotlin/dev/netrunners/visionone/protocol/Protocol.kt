package dev.netrunners.visionone.protocol

import java.io.ByteArrayOutputStream
import java.util.UUID
import kotlin.math.sqrt

/** The Vision One BLE protocol, see docs/protocol.md. Plain Kotlin, so it is tested on the JVM. */
object Protocol {
    const val VERSION = 1
    const val MAX_MESSAGE = 1024
    const val FRAME_HEADER = 2
    const val DEFAULT_MTU = 23
    const val PREFERRED_MTU = 247

    val SERVICE: UUID = UUID.fromString("7a1e0001-5b0c-4f7e-9d3a-56495349304e")
    val RX: UUID = UUID.fromString("7a1e0002-5b0c-4f7e-9d3a-56495349304e")
    val TX: UUID = UUID.fromString("7a1e0003-5b0c-4f7e-9d3a-56495349304e")
    val SOUND: UUID = UUID.fromString("7a1e0004-5b0c-4f7e-9d3a-56495349304e")
    val UPDATE: UUID = UUID.fromString("7a1e0005-5b0c-4f7e-9d3a-56495349304e")
}

enum class Mode { Clock, Captions, Assistant, Music }

enum class AssistantState { Listening, Thinking, Append, Done, Error }

/** Messages the phone sends. [encode] gives the bytes before they are split into frames. */
sealed interface PhoneMessage {
    data object Hello : PhoneMessage
    data class Time(val unixSeconds: Long, val offsetMinutes: Int, val is24Hour: Boolean) : PhoneMessage
    data class SetMode(val mode: Mode) : PhoneMessage
    data class Display(val brightness: Int, val screenOffSeconds: Int, val mirror: Boolean, val rotated: Boolean, val serbian: Boolean = false) :
        PhoneMessage
    data class Caption(val line: Int, val text: String, val final: Boolean, val translated: Boolean) : PhoneMessage
    data class Assistant(val state: AssistantState, val text: String = "") : PhoneMessage
    data class Notification(val seconds: Int, val app: String, val title: String, val body: String) : PhoneMessage
    data class Music(val playing: Boolean, val position: Int, val duration: Int, val artist: String, val title: String) : PhoneMessage
    data class Timer(val seconds: Long, val label: String = "") : PhoneMessage

    /** What the microphone of the glasses is for. [word] is the place of the wake word among those of the glasses. */
    data class Microphone(val send: Boolean, val wake: Boolean, val word: Int) : PhoneMessage

    /** What the motion sensor of the glasses is for. */
    data class Motion(val doubleTap: Boolean, val lookUp: Boolean, val answers: Boolean, val takenOff: Boolean) : PhoneMessage

    /** Teaches the glasses how the wearer looks up, or stops that. */
    data class LearnLook(val on: Boolean) : PhoneMessage

    /** Something to answer with the head within some [seconds]. Without them the question is over. */
    data class Question(val seconds: Int, val text: String = "") : PhoneMessage
    data class StepsToday(val steps: Int) : PhoneMessage

    /**
     * The next turn, with a way of [percent] behind the wearer since the one before. The [arrow] is a square of blocks, row by row,
     * and the [trip] is what is left of the whole way, in up to three parts.
     */
    data class Navigation(
        val close: Boolean,
        val percent: Int,
        val arrow: List<Boolean>,
        val distance: String,
        val trip: List<String>,
        val street: String,
    ) : PhoneMessage
    data object NavigationOver : PhoneMessage

    /** A new program for the glasses of this many bytes follows. */
    data class Update(val size: Int) : PhoneMessage

    fun encode(): ByteArray = when (this) {
        Hello -> Body(0x01).u8(Protocol.VERSION)
        is Time -> Body(0x02).u32(unixSeconds).u16(offsetMinutes).u8(if (is24Hour) 1 else 0)
        is SetMode -> Body(0x03).u8(mode.ordinal)
        is Display -> Body(0x04).u8(brightness.coerceIn(0, 100)).u8(screenOffSeconds.coerceIn(0, 255)).u8(flags(mirror, rotated, serbian))
        is Caption -> Body(0x10).u16(line).u8(flags(final, translated)).text(text)
        is Assistant -> Body(0x11).u8(state.ordinal).text(text)
        is Notification -> Body(0x12).u8(seconds.coerceIn(0, 255)).str8(app).str8(title).text(body)
        is Music -> Body(0x13).u8(if (playing) 1 else 0).u16(position.coerceIn(0, 0xFFFF)).u16(duration.coerceIn(0, 0xFFFF)).str8(artist).text(title)
        is Timer -> Body(0x14).u32(seconds).text(label)
        is Microphone -> Body(0x05).u8(flags(send, wake)).u8(word)
        is Motion -> Body(0x06).u8(flags(doubleTap, lookUp, answers, takenOff))
        is LearnLook -> Body(0x07).u8(if (on) 1 else 0)
        is Question -> Body(0x15).u8(seconds.coerceIn(0, 255)).text(text)
        is StepsToday -> Body(0x16).u32(steps.toLong())
        is Navigation -> Body(0x17).u8(flags(true, close)).u8(percent.coerceIn(0, 100)).blocks(arrow).str8(distance).str8(trip.joinToString("\n")).text(street)
        NavigationOver -> Body(0x17).u8(0).u8(0).blocks(emptyList()).str8("").str8("")
        is Update -> Body(0x20).u32(size.toLong())
    }.bytes()
}

/** Messages the glasses send. */
sealed interface GlassesMessage {
    data class Info(
        val protocol: Int,
        val board: Int,
        val width: Int,
        val height: Int,
        val capabilities: Int,
        val firmware: String,
        /** Differs between any two programs, also when they have the same version. */
        val build: Long = 0,
        val wakeWords: List<String> = emptyList(),
    ) : GlassesMessage {
        val hasBattery get() = capabilities and 1 != 0
        val hasBacklight get() = capabilities and 2 != 0
        val hasMicrophone get() = capabilities and 4 != 0
        val hasMotion get() = capabilities and 8 != 0
        val canUpdate get() = capabilities and 16 != 0
    }

    /** Null means the glasses do not know. */
    data class Status(val batteryPercent: Int?, val batteryMillivolts: Int?) : GlassesMessage

    /** The wake word was heard. The glasses are sending sound from now on. */
    data object Wake : GlassesMessage

    /** What the wearer did with a finger or with the head. */
    enum class Gesture : GlassesMessage { DoubleTap, Yes, No }

    /** The steps since the glasses started. [start] is a number that changes when they start again. */
    data class Steps(val start: Int, val count: Long) : GlassesMessage
    data class Worn(val on: Boolean) : GlassesMessage

    /** Whether the glasses know how the wearer looks up, or how far they are with learning it. */
    enum class Look : GlassesMessage { Unknown, Straight, Up, Known, Failed }

    /** The glasses have everything before [offset] of a new program. */
    data class UpdateStatus(val state: State, val offset: Int) : GlassesMessage {
        enum class State { Receiving, Done, Failed }
    }

    companion object {
        /** Returns null for unknown or malformed messages. */
        fun decode(message: ByteArray): GlassesMessage? {
            if (message.isEmpty()) return null
            val r = Reader(message, 1)
            return try {
                when (message[0].toInt() and 0xFF) {
                    0x81 -> Info(
                        r.u8(), r.u8(), r.u8(), r.u8(), r.u16(), r.str8(),
                        // Older programs end here.
                        build = if (r.atEnd) 0 else r.u32(),
                        wakeWords = if (r.atEnd) emptyList() else r.str8().split('\n').filter { it.isNotEmpty() },
                    )
                    0x82 -> Status(r.u8().takeIf { it <= 100 }, r.u16().takeIf { it > 0 })
                    0x83 -> Wake
                    0x84 -> UpdateStatus(UpdateStatus.State.entries.getOrElse(r.u8()) { UpdateStatus.State.Failed }, r.u32().toInt())
                    0x85 -> Gesture.entries.getOrNull(r.u8())
                    0x86 -> Steps(r.u16(), r.u32())
                    0x87 -> Worn(r.u8() != 0)
                    0x88 -> Look.entries.getOrNull(r.u8())
                    else -> null
                }
            } catch (_: IndexOutOfBoundsException) {
                null
            }
        }
    }
}

/** Splits messages into frames of at most [maxFrame] bytes. Use one per connection. */
class Framer {
    private var next = 0

    fun split(message: ByteArray, maxFrame: Int): List<ByteArray> {
        require(message.isNotEmpty() && message.size <= Protocol.MAX_MESSAGE) { "Bad message size ${message.size}" }
        val slice = maxFrame - Protocol.FRAME_HEADER
        require(slice > 0) { "Frame too small: $maxFrame" }
        return (message.indices step slice).map { at ->
            val end = minOf(at + slice, message.size)
            val flags = flags(at == 0, end == message.size)
            byteArrayOf(flags.toByte(), next.toByte()) + message.copyOfRange(at, end).also { next = (next + 1) and 0xFF }
        }
    }
}

/** Turns frames back into messages. Use one per connection. */
class Assembler {
    private val message = ByteArrayOutputStream()
    private var next = -1
    private var assembling = false

    /** Returns the message that [frame] completed, or null. */
    fun feed(frame: ByteArray): ByteArray? {
        if (frame.size < Protocol.FRAME_HEADER) {
            assembling = false
            return null
        }
        val flags = frame[0].toInt()
        val sequence = frame[1].toInt() and 0xFF
        val inOrder = sequence == next
        next = (sequence + 1) and 0xFF

        if (flags and FIRST != 0) {
            message.reset()
            assembling = true
        } else if (!inOrder) {
            assembling = false
        }
        if (!assembling) return null

        val payload = frame.size - Protocol.FRAME_HEADER
        if (message.size() + payload > Protocol.MAX_MESSAGE) {
            assembling = false
            return null
        }
        message.write(frame, Protocol.FRAME_HEADER, payload)
        if (flags and LAST == 0) return null
        assembling = false
        return message.toByteArray().takeIf { it.isNotEmpty() }
    }

    private companion object {
        const val FIRST = 1
        const val LAST = 2
    }
}

/** UTF-8 bytes of the longest prefix that fits in [max] bytes without cutting a character. */
internal fun String.utf8Prefix(max: Int): ByteArray {
    val bytes = encodeToByteArray()
    if (bytes.size <= max) return bytes
    var end = max
    while (end > 0 && bytes[end].toInt() and 0xC0 == 0x80) end--
    return bytes.copyOf(end)
}

/** The first one is the lowest bit. */
private fun flags(vararg bits: Boolean) = bits.foldIndexed(0) { i, all, bit -> if (bit) all or (1 shl i) else all }

private class Body(type: Int) {
    private val out = ByteArrayOutputStream().apply { write(type) }

    fun u8(v: Int) = apply { out.write(v) }
    fun u16(v: Int) = u8(v).u8(v shr 8)
    fun u32(v: Long) = u16(v.toInt()).u16((v shr 16).toInt())
    fun str8(v: String) = apply { v.utf8Prefix(255).let { u8(it.size); out.write(it, 0, it.size) } }
    fun text(v: String) = apply { v.utf8Prefix(Protocol.MAX_MESSAGE - out.size()).let { out.write(it, 0, it.size) } }

    /** The length of a side, then a bit for each block. The first one is the highest bit. */
    fun blocks(square: List<Boolean>) = u8(sqrt(square.size.toDouble()).toInt()).apply {
        for (eight in square.chunked(8)) u8(eight.foldIndexed(0) { i, all, on -> if (on) all or (0x80 shr i) else all })
    }
    fun bytes(): ByteArray = out.toByteArray()
}

private class Reader(private val data: ByteArray, private var at: Int) {
    val atEnd get() = at >= data.size

    fun u8() = data[at++].toInt() and 0xFF
    fun u16() = u8() or (u8() shl 8)
    fun u32() = u16().toLong() or (u16().toLong() shl 16)
    fun str8(): String {
        val size = u8()
        if (at + size > data.size) throw IndexOutOfBoundsException()
        return data.decodeToString(at, at + size).also { at += size }
    }
}
