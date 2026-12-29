package dev.netrunners.visionone.phone

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class CallsTest {
    private val covered = MutableStateFlow(true)
    private val ongoing = MutableStateFlow<OngoingCalls?>(null)
    private val call = FakeCall()
    private var enabled = true

    /** Rings until it is answered. After that somebody hears it at the [ear][Output.Ear]. */
    private class FakeCall : OngoingCalls {
        override val output = MutableStateFlow<Output?>(null)
        val used = mutableListOf<Output>()

        override fun use(output: Output) {
            used += output
            this.output.value = output
        }

        override fun answer(yes: Boolean): Boolean {
            if (yes) output.value = Output.Ear
            return true
        }
    }

    private fun test(run: suspend TestScope.(Calls) -> Unit) = runTest { run(Calls(backgroundScope, covered, ongoing) { enabled }) }

    @Test
    fun aCallIsLoudUntilThePhoneComesOut() = test { calls ->
        ongoing.value = call
        assertTrue(calls.answer(true))
        advanceTimeBy(1000)
        assertEquals(listOf(Output.Loudspeaker), call.used)
        // The phone only moved in the pocket.
        covered.value = false
        advanceTimeBy(500)
        covered.value = true
        advanceTimeBy(5000)
        assertEquals(listOf(Output.Loudspeaker), call.used)
        covered.value = false
        advanceTimeBy(1500)
        assertEquals(listOf(Output.Loudspeaker, Output.Ear), call.used)
        // Now it is at the ear, and must not become loud there.
        covered.value = true
        advanceTimeBy(5000)
        assertEquals(2, call.used.size)
    }

    @Test
    fun aCallFromTheGlassesIsLoudAsSoonAsItRings() = test { calls ->
        calls.follow()
        advanceTimeBy(3000)
        ongoing.value = call
        advanceTimeBy(3000)
        assertEquals(emptyList<Output>(), call.used)
        call.output.value = Output.Ear
        advanceTimeBy(1000)
        assertEquals(listOf(Output.Loudspeaker), call.used)
    }

    @Test
    fun headphonesComeFirst() = test { calls ->
        ongoing.value = call
        calls.answer(true)
        advanceTimeBy(300)
        call.output.value = Output.Other
        advanceTimeBy(5000)
        assertEquals(emptyList<Output>(), call.used)
    }

    @Test
    fun aChoiceOnThePhoneStays() = test { calls ->
        ongoing.value = call
        calls.answer(true)
        advanceTimeBy(1000)
        call.output.value = Output.Other
        covered.value = false
        advanceTimeBy(5000)
        assertEquals(listOf(Output.Loudspeaker), call.used)
    }

    @Test
    fun itStaysAtTheEarOutsideAPocketOrWhenTurnedOff() = test { calls ->
        ongoing.value = call
        covered.value = false
        calls.answer(true)
        advanceTimeBy(5000)
        covered.value = true
        enabled = false
        calls.answer(true)
        advanceTimeBy(5000)
        assertEquals(emptyList<Output>(), call.used)
    }

    @Test
    fun itEndsWithTheCall() = test { calls ->
        ongoing.value = call
        calls.answer(true)
        advanceTimeBy(1000)
        ongoing.value = null
        advanceTimeBy(100)
        covered.value = false
        advanceTimeBy(5000)
        assertEquals(listOf(Output.Loudspeaker), call.used)
    }

    @Test
    fun aDeclinedCallOrOneOfAnotherAppIsLeftAlone() = test { calls ->
        assertFalse(calls.answer(true))
        ongoing.value = call
        assertTrue(calls.answer(false))
        advanceTimeBy(20_000)
        assertEquals(emptyList<Output>(), call.used)
    }
}
