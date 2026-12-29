package dev.netrunners.visionone.glasses

import dev.netrunners.visionone.protocol.GlassesMessage
import kotlin.random.Random
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ProgramTest {
    private fun program(chip: Int, version: String, build: Int = 7): Program {
        val image = ByteArray(5000)
        image[0] = 0xE9.toByte()
        image[12] = chip.toByte()
        image[0xB0] = build.toByte()
        "\u0000vision-one-firmware $version\u0000".encodeToByteArray().copyInto(image, 4000)
        return Program(image)
    }

    private fun info(board: Int, firmware: String, build: Long, capabilities: Int = 0b10111) = GlassesMessage.Info(1, board, 160, 80, capabilities, firmware, build)

    @Test
    fun readsTheFile() {
        val s3 = program(9, "2.1.0")
        assertEquals(listOf(2, 7L, "2.1.0"), listOf(s3.board, s3.build, s3.version))
        assertEquals(1, program(5, "2.1.0").board)
        for (other in listOf(program(13, "2.1.0"), Program(ByteArray(0)), Program(ByteArray(5000)))) assertNull(other.board)
    }

    @Test
    fun onlyReplacesOlderProgramsOfTheSameBoard() {
        val program = program(9, "2.1.0")
        assertTrue(program.replaces(info(2, "2.0.3", 1)))
        assertTrue(program.replaces(info(2, "2.1.0-dev", 1)))
        assertFalse(program.replaces(info(2, "2.1.0", 7)))
        assertFalse(program.replaces(info(2, "2.10.0", 1)))
        assertFalse(program.replaces(info(1, "2.0.0", 1)))
        assertFalse(program.replaces(info(2, "2.0.0", 1, capabilities = 7)))
    }

    /** Glasses that write what they get in order, and confirm now and then. */
    private class Receiver(val size: Int) {
        var data = ByteArray(0)
        private var told = 0

        fun take(packet: ByteArray): Int? {
            val offset = (0..3).sumOf { (packet[it].toInt() and 0xFF) shl (8 * it) }
            val length = packet.size - 4
            if (offset > data.size || offset + length <= data.size) return null
            data += packet.copyOfRange(4 + data.size - offset, packet.size)
            if (data.size < size && data.size - told < 4096) return null
            told = data.size
            return told
        }
    }

    @Test
    fun uploadsArriveWholeAlsoWhenPacketsGetLost() {
        val image = ByteArray(100_001) { (it * 31 shr 3).toByte() }
        for (lossEvery in listOf(0, 40, 7)) {
            val upload = Upload(image, 244)
            val receiver = Receiver(image.size)
            val random = Random(1)
            var rounds = 0
            while (receiver.data.size < image.size && rounds++ < 2000) {
                val answers = generateSequence(upload::next).toList().mapNotNull { if (lossEvery > 0 && random.nextInt(lossEvery) == 0) null else receiver.take(it) }
                if (answers.isEmpty()) upload.startAgain() else answers.forEach(upload::confirm)
            }
            assertArrayEquals("one of $lossEvery lost", image, receiver.data)
            assertEquals(100, upload.percent)
            assertNull(upload.next())
        }
    }

    @Test
    fun onlyALittleIsOnItsWay() {
        val upload = Upload(ByteArray(1_000_000), 244)
        val first = generateSequence(upload::next).toList()
        assertTrue(first.sumOf { it.size - 4 } in 12_000..13_000)
        // The glasses keep 80 packets.
        assertTrue(first.size < 80)
        upload.confirm(4320)
        assertEquals(18, generateSequence(upload::next).count())
    }
}
