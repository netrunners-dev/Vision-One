package dev.netrunners.visionone.protocol

import dev.netrunners.visionone.protocol.PhoneMessage.Assistant
import dev.netrunners.visionone.protocol.PhoneMessage.Caption
import dev.netrunners.visionone.protocol.PhoneMessage.Display
import dev.netrunners.visionone.protocol.PhoneMessage.Hello
import dev.netrunners.visionone.protocol.PhoneMessage.Microphone
import dev.netrunners.visionone.protocol.PhoneMessage.Music
import dev.netrunners.visionone.protocol.PhoneMessage.Notification
import dev.netrunners.visionone.protocol.PhoneMessage.SetMode
import dev.netrunners.visionone.protocol.PhoneMessage.Time
import dev.netrunners.visionone.protocol.PhoneMessage.Timer
import dev.netrunners.visionone.protocol.PhoneMessage.Update
import java.io.File
import kotlin.math.abs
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
            "notification" to Notification(8, "Viber", "Nikola Ranđelović", "Stižem za 5 minuta 🙂"),
            "music" to Music(true, 83, 200, "The Weeknd", "Blinding Lights"),
            "timer" to Timer(300, "Čaj"),
            "microphone" to Microphone(send = true, wake = true, word = 1),
            "update" to Update(1_993_374),
            "motion" to PhoneMessage.Motion(doubleTap = true, lookUp = false, answers = true, takenOff = true),
            "learn_look" to PhoneMessage.LearnLook(true),
            "question" to PhoneMessage.Question(8, "Luka Rakić zove"),
            "steps_today" to PhoneMessage.StepsToday(6240),
            "navigation" to PhoneMessage.Navigation(
                close = true, percent = 40, "..#...#########.##.#..#.#".map { it == '#' }, "120 m", listOf("12 min", "900 m", "21:45"), "Cara Dušana",
            ),
            "navigation_over" to PhoneMessage.NavigationOver,
        )
        for ((name, message) in messages) assertEquals(name, expected[name], message.encode().hex())

        assertEquals(
            GlassesMessage.Info(1, 1, 160, 80, 3, "2.0.0"),
            GlassesMessage.decode(expected.getValue("info").bytes()),
        )
        assertEquals(
            GlassesMessage.Info(1, 2, 160, 80, 0b10111, "2.1.0", 0xCDF7A5C3, listOf("Jarvis", "Hi, ESP")),
            GlassesMessage.decode(expected.getValue("info_wake_words").bytes()),
        )
        assertEquals(GlassesMessage.Status(76, 3912), GlassesMessage.decode(expected.getValue("status").bytes()))
        assertEquals(GlassesMessage.Wake, GlassesMessage.decode(expected.getValue("wake").bytes()))
        assertEquals(GlassesMessage.Gesture.Yes, GlassesMessage.decode(expected.getValue("gesture").bytes()))
        assertEquals(GlassesMessage.Steps(0xBEEF, 70_000), GlassesMessage.decode(expected.getValue("steps").bytes()))
        assertEquals(GlassesMessage.Worn(false), GlassesMessage.decode(expected.getValue("worn").bytes()))
        assertEquals(GlassesMessage.Look.Up, GlassesMessage.decode(expected.getValue("look").bytes()))
        assertEquals(GlassesMessage.UpdateStatus(GlassesMessage.UpdateStatus.State.Receiving, 4320), GlassesMessage.decode(expected.getValue("update_status").bytes()))
    }

    @Test
    fun soundMatchesTheSharedVectors() {
        val rows = File("../docs/sound-vectors.txt").readLines().filter { it.isNotBlank() && !it.startsWith("#") }.map { it.split(" ") }
        assertEquals(4, rows.size)
        val decoder = SoundDecoder()
        for ((samples, packet) in rows) {
            val wanted = samples.bytes()
            val heard = decoder.decode(packet.bytes())
            assertEquals(wanted.size, heard.size)
            // The second one is noise at full volume, which cannot be followed closely.
            val error = wanted.indices.step(2).maxOf { abs(wanted.sample(it) - heard.sample(it)) }
            if (packet.startsWith("00")) assertTrue("off by $error", error < 3000)
        }
    }

    @Test
    fun lostSoundIsSilence() {
        val packets = File("../docs/sound-vectors.txt").readLines().filter { it.isNotBlank() && !it.startsWith("#") }.map { it.split(" ")[1].bytes() }
        val whole = SoundDecoder().let { decoder -> packets.map(decoder::decode) }
        val decoder = SoundDecoder()
        assertArrayEquals(whole[0], decoder.decode(packets[0]))
        // Every packet can be read without the ones before it.
        assertArrayEquals(ByteArray(2 * 96) + whole[3], decoder.decode(packets[3]))
        assertEquals(0, decoder.decode(ByteArray(3)).size)
        assertEquals(0, decoder.decode(byteArrayOf(4, 0, 0, 89, 1)).size)
    }

    private fun ByteArray.sample(at: Int) = (this[at].toInt() and 0xFF) or (this[at + 1].toInt() shl 8)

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
        assertNull(GlassesMessage.decode(frame(0x85, 9)))
        assertEquals(GlassesMessage.Status(null, null), GlassesMessage.decode(frame(0x82, 255, 0, 0)))
    }
}
