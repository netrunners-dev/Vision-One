package dev.netrunners.visionone.ai

import kotlinx.coroutines.flow.asFlow
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

class SentencesTest {
    private suspend fun split(text: String, size: Int) = text.chunked(size).asFlow().sentences().toList()

    @Test
    fun piecesBecomeSentences() = runTest {
        val text = "The sky is blue. Light scatters at 3.5 km!  Really? Yes, \"it does.\" And so on"
        val expected = listOf("The sky is blue.", "Light scatters at 3.5 km!", "Really?", "Yes, \"it does.\"", "And so on")
        for (size in 1..text.length) assertEquals("pieces of $size", expected, split(text, size))
    }

    @Test
    fun shortStartsStayWithTheirSentence() = runTest {
        assertEquals(listOf("Dr. Tesla was born in 1856.", "He was an engineer."), split("Dr. Tesla was born in 1856. He was an engineer.", 3))
        assertEquals(emptyList<String>(), split(" \n ", 1))
        assertEquals(listOf("Yes."), split("Yes. ", 2))
    }
}
