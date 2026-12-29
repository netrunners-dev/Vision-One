package dev.netrunners.visionone

import dev.netrunners.visionone.ai.Language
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
}
