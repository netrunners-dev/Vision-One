package dev.netrunners.visionone.ai

import org.junit.Assert.assertEquals
import org.junit.Test

class ScriptTest {
    @Test
    fun cyrillicToLatin() {
        assertEquals("Ljubav, Njegoš i DŽEP: đak žuri.", "Љубав, Његош и ЏЕП: ђак жури.".toLatin())
        assertEquals("LJUBAV", "ЉУБАВ".toLatin())
        assertEquals("Hello, Žao 5 🙂", "Hello, Žao 5 🙂".toLatin())
    }

    @Test
    fun latinToCyrillic() {
        assertEquals("Љубав, Његош и ЏЕП: ђак жури.", "Ljubav, Njegoš i DŽEP: đak žuri.".toCyrillic())
        assertEquals("Чаша", "C\u030Caša".toCyrillic())
        val sentence = "Драго ми је што смо се упознали, Ђорђе."
        assertEquals(sentence, sentence.toLatin().toCyrillic())
    }
}
