package dev.netrunners.visionone

import dev.netrunners.visionone.ai.Language
import dev.netrunners.visionone.protocol.GlassesMessage
import org.junit.Assert.assertEquals
import org.junit.Test

class SettingsTest {
    @Test
    fun serbianWhereItIsSpoken() {
        assertEquals(Language.Serbian, homeLanguage(listOf("sr"), "Europe/Vienna"))
        assertEquals(Language.Serbian, homeLanguage(listOf("en", "sr"), "Europe/Vienna"))
        assertEquals(Language.Serbian, homeLanguage(listOf("en"), "Europe/Belgrade"))
        assertEquals(Language.English, homeLanguage(listOf("en", "de"), "Europe/Berlin"))
    }

    @Test
    fun theScreenOnlyTurnsOffByItselfWhenTheWearerCanTurnItOn() {
        fun glasses(capabilities: Int) = GlassesMessage.Info(1, 2, 160, 80, capabilities, "2.0.0")
        assertEquals(10, Settings().screenOff(glasses(0b1111)))
        assertEquals(0, Settings().screenOff(glasses(0b0111)))
        assertEquals(0, Settings().screenOff(null))
        assertEquals(0, Settings(screenOffSeconds = 0).screenOff(glasses(0b1111)))
        assertEquals(30, Settings(screenOffSeconds = 30).screenOff(glasses(0b0111)))
    }
}
