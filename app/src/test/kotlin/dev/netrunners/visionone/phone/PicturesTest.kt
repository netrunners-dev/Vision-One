package dev.netrunners.visionone.phone

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PicturesTest {
    private fun List<String>.count(color: Char) = sumOf { row -> row.count { it == color } }

    @Test
    fun theSandRunsFromTheTopToTheBottom() {
        val steps = List(101) { hourglass(it / 100f) }
        val above = steps.map { it.take(6).count('o') }
        val below = steps.map { it.drop(8).count('o') }
        assertEquals(18, above.first())
        assertEquals(0, below.first())
        assertEquals(0, above.last())
        assertEquals(18, below.last())
        steps.indices.forEach { assertEquals("at $it %", 18, above[it] + below[it]) }
        assertEquals(above.sortedDescending(), above)
        assertTrue("the glass stays the same", steps.map { it.count('#') }.distinct().size == 1)
    }

    @Test
    fun theGlassesFillFromTheBottom() {
        val steps = List(101) { glasses(it / 100f) }
        val white = steps.map { it.count('#') }
        assertEquals(white.sorted(), white)
        assertTrue("the frame stays the same", steps.map { it.count('o') }.distinct().size == 1)
        assertEquals(steps.first().take(6), glasses(0.2f).take(6))
        // Only the corners outside of the frame stay empty.
        assertEquals(6 + 6, steps.last().count('.'))
    }
}
