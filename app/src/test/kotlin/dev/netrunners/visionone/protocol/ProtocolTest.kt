package dev.netrunners.visionone.protocol

import dev.netrunners.visionone.protocol.PhoneMessage.Assistant
import dev.netrunners.visionone.protocol.PhoneMessage.Caption
import dev.netrunners.visionone.protocol.PhoneMessage.Display
import dev.netrunners.visionone.protocol.PhoneMessage.Hello
import dev.netrunners.visionone.protocol.PhoneMessage.Music
import dev.netrunners.visionone.protocol.PhoneMessage.Notification
import dev.netrunners.visionone.protocol.PhoneMessage.SetMode
import dev.netrunners.visionone.protocol.PhoneMessage.Time
import dev.netrunners.visionone.protocol.PhoneMessage.Timer
import java.io.File
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ProtocolTest {
    private class Vector(val name: String, val maxFrame: Int, val message: String, val frames: List<String>)

    /** The same file the firmware tests read. */
    private val vectors = File("../docs/protocol-vectors.txt").readLines()
        .filter { it.isNotBlank() && !it.startsWith("#") }
        .map { it.trim().split(" ") }
        .map { Vector(it[0], it[1].toInt(), it[2], it.drop(3)) }

    private fun ByteArray.hex() = joinToString("") { "%02x".format(it) }
    private fun String.bytes() = chunked(2).map { it.toInt(16).toByte() }.toByteArray()
    private fun frame(vararg v: Int) = ByteArray(v.size) { v[it].toByte() }

    @Test
    fun framesMatchTheSharedVectors() {
        assertTrue(vectors.size >= 8)
        for (v in vectors) {
            assertEquals(v.name, v.frames, Framer().split(v.message.bytes(), v.maxFrame).map { it.hex() })
            val assembler = Assembler()
            val results = v.frames.map { assembler.feed(it.bytes())?.hex() }
            assertEquals(v.name, List<String?>(v.frames.size - 1) { null } + v.message, results)
        }
    }

    @Test
    fun messagesMatchTheSharedVectors() {
        val expected = vectors.associate { it.name to it.message }
        val messages = mapOf(
            "hello" to Hello,
            "time" to Time(1798502400, 60, true),
            "time_negative_offset" to Time(1798502400, -210, false),
            "mode_captions" to SetMode(Mode.Captions),
            "display_mirror" to Display(80, 30, mirror = true, rotated = false),
            "caption_latin" to Caption(7, "Žao mi je, čujemo se sutra.", final = true, translated = false),
            "caption_cyrillic_translated" to Caption(258, "Добро јутро, како си?", final = true, translated = true),
            "assistant_append" to Assistant(AssistantState.Append, "Beograd ima oko 1,7 miliona stanovnika."),
            "notification" to Notification(8, "Viber", "Luka", "Stižem za 5 minuta 🙂"),
            "music" to Music(true, 83, 200, "The Weeknd", "Blinding Lights"),
            "timer" to Timer(300, "Čaj"),
        )
        for ((name, message) in messages) assertEquals(name, expected[name], message.encode().hex())

        assertEquals(
            GlassesMessage.Info(1, 1, 160, 80, 3, "2.0.0"),
            GlassesMessage.decode(expected.getValue("info").bytes()),
        )
        assertEquals(GlassesMessage.Status(76, 3912), GlassesMessage.decode(expected.getValue("status").bytes()))
    }

    @Test
    fun lostFramesDropOnlyTheirMessage() {
        val a = Assembler()
        assertNull(a.feed(frame(1, 0, 0x10, 1)))
        assertNull(a.feed(frame(2, 2, 3)))
        assertArrayEquals(frame(3, 1), a.feed(frame(3, 3, 3, 1)))
        assertNull(a.feed(frame(1, 4, 0x10)))
        assertArrayEquals(frame(3, 2), a.feed(frame(3, 5, 3, 2)))
        assertNull(a.feed(frame(3)))
        assertNull(a.feed(frame(3, 6)))
    }

    @Test
    fun sequenceNumbersWrapAndContinueBetweenMessages() {
        val framer = Framer()
        repeat(255) { framer.split(frame(1), 20) }
        val frames = framer.split(ByteArray(30) { 1 }, 20)
        assertEquals(listOf(255, 0), frames.map { it[1].toInt() and 0xFF })
        val a = Assembler()
        assertNull(a.feed(frames[0]))
        assertEquals(30, a.feed(frames[1])?.size)
    }

    @Test
    fun longTextIsCutBetweenCharacters() {
        assertEquals("a", "ačb".utf8Prefix(2).decodeToString())
        assertEquals("ač", "ačb".utf8Prefix(3).decodeToString())
        val message = Caption(1, "ž".repeat(2000), final = true, translated = false).encode()
        assertEquals(Protocol.MAX_MESSAGE, message.size)
        assertEquals(255, Notification(1, "x".repeat(300), "", "").encode()[2].toInt() and 0xFF)
    }

    @Test
    fun malformedMessagesAreIgnored() {
        assertNull(GlassesMessage.decode(byteArrayOf()))
        assertNull(GlassesMessage.decode(frame(0x81, 1, 1)))
        assertNull(GlassesMessage.decode(frame(0x81, 1, 1, 160, 80, 0, 0, 9, 65)))
        assertNull(GlassesMessage.decode(frame(0x99, 1)))
        assertEquals(GlassesMessage.Status(null, null), GlassesMessage.decode(frame(0x82, 255, 0, 0)))
    }
}
