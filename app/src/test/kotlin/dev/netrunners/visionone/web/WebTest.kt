package dev.netrunners.visionone.web

import dev.netrunners.visionone.ai.Language
import java.time.LocalDate
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WebTest {
    private val asked = mutableListOf<Triple<String, Map<String, String>, String?>>()

    private fun web(vararg answers: Pair<String, String>) = Web { url, headers, body ->
        asked += Triple(url, headers, body)
        answers.first { (part, _) -> part in url }.second
    }

    @Test
    fun wikipediaGivesTheBestPages() = runTest {
        val long = "Prva rečenica. " + "Vrlo dugačak tekst bez kraja ".repeat(60)
        val facts = web(
            "wikipedia" to """{"query":{"pages":[{"index":3,"title":"C","extract":"c","fullurl":"https://c"},
                {"index":1,"title":"A","extract":"A  city\n in Serbia.","fullurl":"https://a"},{"index":2,"title":"B","extract":"$long","fullurl":"https://b"}]}}""",
        ).search("mayor of Niš", "")!!
        assertEquals(listOf(Source("A", "https://a"), Source("B", "https://b")), facts.sources)
        assertTrue(facts.text.startsWith("A: A city in Serbia.\n\nB: Prva rečenica."))
        assertTrue(facts.text.length < 1000)
        assertTrue("gsrsearch=mayor+of+Ni%C5%A1" in asked.single().first)
    }

    @Test
    fun nothingFound() = runTest {
        assertNull(web("wikipedia" to """{"batchcomplete":true}""").search("asdf", ""))
        assertNull(web("wikipedia" to "<html>").search("asdf", ""))
    }

    @Test
    fun aKeySearchesTheWholeInternet() = runTest {
        val facts = web("tavily" to """{"results":[{"title":"News","url":"https://n","content":"It happened."}]}""").search("news", "tvly-1")!!
        assertEquals("News: It happened.", facts.text)
        val (url, headers, body) = asked.single()
        assertFalse("tvly-1" in url)
        assertEquals("Bearer tvly-1", headers["Authorization"])
        assertEquals("""{"query":"news","max_results":3}""", body)
    }

    private val spot = "geocoding" to """{"results":[{"name":"Niš","latitude":43.32472,"longitude":21.90333}]}"""

    @Test
    fun forecast() = runTest {
        val weather = "forecast?" to """{"current":{"temperature_2m":-0.4,"apparent_temperature":-3.6,"weather_code":71},
            "daily":{"time":["2026-12-29","2026-12-30"],"weather_code":[73,3],"temperature_2m_min":[-4.6,-2.2],"temperature_2m_max":[0.6,4.4],"precipitation_probability_max":[88,null]}}"""
        val found = web(spot, weather).forecast("Niš", Language.Serbian)!!
        assertEquals("Niš", found.place)
        assertEquals(listOf(0, -4), listOf(found.temperature, found.feelsLike))
        assertEquals(listOf(Forecast.Day(LocalDate.of(2026, 12, 29), 73, -5, 1, 88), Forecast.Day(LocalDate.of(2026, 12, 30), 3, -2, 4, 0)), found.days)
        assertTrue("latitude=43.32472&longitude=21.90333" in asked[1].first)
    }

    @Test
    fun unknownPlaces() = runTest {
        assertNull(web("geocoding" to """{"generationtime_ms":0.1}""").forecast("Asdf", Language.English))
        // The service likes to find something that only sounds a little like it.
        assertNull(web(spot).forecast("Beč", Language.Serbian))
    }

    @Test
    fun everyWeatherCodeHasAName() = assertEquals((0..10).toSet(), (0..99).map(Forecast::sky).toSet())
}
