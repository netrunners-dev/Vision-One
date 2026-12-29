package dev.netrunners.visionone.session

import dev.netrunners.visionone.protocol.GlassesMessage.Steps
import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Test

class StepsTest {
    private val monday = LocalDate.of(2026, 12, 28)

    @Test
    fun onlyNewStepsCount() {
        // Nobody knows on which days the first ones were.
        var log = StepLog().add(Steps(7, 5000), monday)
        assertEquals(0, log.on(monday))
        log = log.add(Steps(7, 5200), monday).add(Steps(7, 5200), monday).add(Steps(7, 5300), monday.plusDays(1))
        assertEquals(200, log.on(monday))
        assertEquals(100, log.on(monday.plusDays(1)))
        // The glasses started again, and count from zero.
        log = log.add(Steps(8, 30), monday.plusDays(1)).add(Steps(8, 50), monday.plusDays(1))
        assertEquals(150, log.on(monday.plusDays(1)))
        // Nobody wants to know about these.
        log = log.add(Steps(8, 950), null).add(Steps(8, 960), monday.plusDays(1))
        assertEquals(160, log.on(monday.plusDays(1)))
    }

    @Test
    fun aWeekIsKept() {
        var log = StepLog(7)
        for (day in 0L..9) log = log.add(Steps(7, (day + 1) * 100), monday.plusDays(day))
        assertEquals((3L..9).map(monday::plusDays).toSet(), log.days.keys)
        assertEquals(setOf(100), log.days.values.toSet())
    }
}
