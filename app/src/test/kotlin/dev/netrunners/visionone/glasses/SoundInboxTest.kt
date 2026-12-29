package dev.netrunners.visionone.glasses

import kotlin.time.Duration.Companion.seconds
import kotlin.time.TestTimeSource
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class SoundInboxTest {
    private val clock = TestTimeSource()
    private val inbox = SoundInbox(clock)

    private fun packet(sequence: Int) = byteArrayOf(sequence.toByte(), 0, 0, 0, 0x11, 0x11)

    @Test
    fun keepsWhatWasSaidAfterTheWakeWord() = runTest {
        inbox.put(packet(0)) // nobody asked for it
        inbox.open()
        repeat(3) { inbox.put(packet(it)) }
        clock += 2.seconds // the model loads
        val heard = mutableListOf<ByteArray>()
        val job = inbox.sound().onEach { heard += it }.launchIn(backgroundScope)
        runCurrent()
        inbox.put(packet(3))
        runCurrent()
        assertEquals(listOf(8, 8, 8, 8), heard.map { it.size })
        job.cancel()
        runCurrent()
        inbox.put(packet(4)) // still on its way when the app stopped listening

        val next = mutableListOf<ByteArray>()
        inbox.sound().onEach { next += it }.launchIn(backgroundScope)
        runCurrent()
        assertEquals(0, next.size)
        inbox.put(packet(9))
        runCurrent()
        assertEquals(listOf(8), next.map { it.size })
    }

    @Test
    fun forgetsAnOldWakeWord() = runTest {
        inbox.open()
        inbox.put(packet(0))
        clock += 60.seconds
        val heard = mutableListOf<ByteArray>()
        inbox.sound().onEach { heard += it }.launchIn(backgroundScope)
        runCurrent()
        assertEquals(0, heard.size)
    }
}
