package dev.netrunners.visionone.glasses

import dev.netrunners.visionone.phone.RepeatFilter
import dev.netrunners.visionone.protocol.AssistantState.Append
import dev.netrunners.visionone.protocol.AssistantState.Done
import dev.netrunners.visionone.protocol.Mode
import dev.netrunners.visionone.protocol.PhoneMessage
import dev.netrunners.visionone.protocol.PhoneMessage.Assistant
import dev.netrunners.visionone.protocol.PhoneMessage.Caption
import dev.netrunners.visionone.protocol.PhoneMessage.Question
import dev.netrunners.visionone.protocol.PhoneMessage.SetMode
import dev.netrunners.visionone.protocol.PhoneMessage.Time
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class OutboxTest {
    private fun sent(vararg messages: PhoneMessage): List<PhoneMessage> {
        val outbox = Outbox()
        messages.forEach(outbox::put)
        return generateSequence(outbox::take).toList()
    }

    @Test
    fun onlyTheNewestVersionOfACaptionIsSent() {
        val a = Caption(1, "Nice", final = false, translated = false)
        val b = Caption(2, "Other", final = false, translated = false)
        val c = Caption(1, "Nice to meet you.", final = true, translated = false)
        assertEquals(listOf(c, b), sent(a, b, c))
    }

    @Test
    fun answerPiecesAreJoinedInOrder() {
        assertEquals(
            listOf(Assistant(Append, "Beograd ima"), Assistant(Done), Assistant(Append, "Niš")),
            sent(Assistant(Append, "Beograd "), Assistant(Append, "ima"), Assistant(Done), Assistant(Append, "Niš")),
        )
        val pieces = List(100) { Assistant(Append, "ž".repeat(50)) }
        val joined = sent(*pieces.toTypedArray()).map { it as Assistant }
        assertTrue(joined.size > 1 && joined.all { it.encode().size <= 1024 })
        assertEquals(5000, joined.sumOf { it.text.length })
    }

    @Test
    fun onlyTheLastQuestionIsSent() {
        assertEquals(listOf(Question(10, "Luka Rakić?")), sent(Question(10, "Luka Primerić?"), Question(0), Question(10, "Luka Rakić?")))
    }

    @Test
    fun modesAreAllSent() {
        val old = Time(1, 0, true)
        val new = Time(2, 0, true)
        assertEquals(listOf(new, SetMode(Mode.Captions), SetMode(Mode.Clock)), sent(old, SetMode(Mode.Captions), SetMode(Mode.Clock), new))
    }

    @Test
    fun repeatedNotificationsAreShownOnce() {
        val filter = RepeatFilter()
        assertTrue(filter.isNew("a", "Nikola Ranđelović: Hej"))
        assertFalse(filter.isNew("a", "Nikola Ranđelović: Hej"))
        assertTrue(filter.isNew("a", "Nikola Ranđelović: Stižem"))
        filter.forget("a")
        assertTrue(filter.isNew("a", "Nikola Ranđelović: Stižem"))
    }
}
