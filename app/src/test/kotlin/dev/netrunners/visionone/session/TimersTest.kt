package dev.netrunners.visionone.session

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class TimersTest {
    private fun seconds(text: String) = parseTimer(text)?.seconds

    @Test
    fun understandsSerbian() {
        assertEquals(300L, seconds("Tajmer 5 minuta"))
        assertEquals(300L, seconds("Postavi tajmer na pet minuta."))
        assertEquals(300L, seconds("Постави тајмер на пет минута"))
        assertEquals(4800L, seconds("podseti me za sat i 20 minuta"))
        assertEquals(1800L, seconds("Tajmer pola sata"))
        assertEquals(1500L, seconds("tajmer dvadeset pet minuta"))
        assertEquals(60L, seconds("Odbroj minut"))
        assertEquals(45L, seconds("tajmer 45 sekundi"))
    }

    @Test
    fun understandsEnglish() {
        assertEquals(600L, seconds("Set a timer for ten minutes"))
        assertEquals(5400L, seconds("timer 1 hour 30 minutes"))
        assertEquals(1800L, seconds("Set a timer for half an hour"))
        assertEquals(3600L, seconds("timer for an hour"))
    }

    @Test
    fun ignoresOtherQuestions() {
        assertNull(parseTimer("Koliko minuta ima u satu?"))
        assertNull(parseTimer("Šta je tajmer?"))
        assertNull(parseTimer("tajmer 90 sati"))
        assertNull(parseTimer(""))
    }

    @Test
    fun repliesInTheLanguageOfTheQuestion() {
        assertEquals("Tajmer je pokrenut: 5:00", timerReply(TimerRequest(300), "тајмер 5 минута"))
        assertEquals("Timer started: 1:00:05", timerReply(TimerRequest(3605), "timer"))
    }
}
