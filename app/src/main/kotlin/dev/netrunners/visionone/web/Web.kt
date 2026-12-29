package dev.netrunners.visionone.web

import dev.netrunners.visionone.ai.Language
import dev.netrunners.visionone.session.plain
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.time.LocalDate
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runInterruptible
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.put

/** Where something was found. */
data class Source(val title: String, val url: String)

/** Text for the model to answer with, and where it comes from. */
data class Facts(val text: String, val sources: List<Source>)

/** The weather in a place, now and on the next days. */
data class Forecast(val place: String, val temperature: Int, val feelsLike: Int, val code: Int, val days: List<Day>, val source: Source) {
    data class Day(val date: LocalDate, val code: Int, val low: Int, val high: Int, val rain: Int)

    companion object {
        /** The place of a weather code in the list of skies, from clear to thunderstorms. The codes come from the World Meteorological Organization. */
        fun sky(code: Int): Int = when (code) {
            in 0..3 -> code
            in 4..48 -> 4
            in 49..57 -> 5
            in 58..67 -> 6
            in 68..77 -> 7
            in 78..82 -> 8
            in 83..86 -> 9
            else -> 10
        }
    }
}

/** Sends a request and returns the body of the answer. */
typealias Fetch = suspend (url: String, headers: Map<String, String>, body: String?) -> String

/** Looks things up on the internet. Only the search words leave the phone, never sound or the conversation. */
class Web(private val fetch: Fetch = ::fetch) {
    /** Wikipedia needs no key. With a key of the user, Tavily searches all of the internet. */
    suspend fun search(words: String, key: String): Facts? = if (key.isBlank()) wikipedia(words) else tavily(words, key)

    private suspend fun wikipedia(words: String): Facts? {
        val answer = get(
            "https://en.wikipedia.org/w/api.php", "action" to "query", "format" to "json", "formatversion" to "2",
            "generator" to "search", "gsrsearch" to words, "gsrlimit" to "3",
            // Only what the page says counts. The usual order prefers pages with many links, like one about copies of a tower.
            "gsrqiprofile" to "classic_noboostlinks",
            "prop" to "extracts|info", "exintro" to "1", "explaintext" to "1", "exlimit" to "3", "inprop" to "url",
        )
        return facts(answer["query"]["pages"].items().sortedBy { it["index"].number() }.map { Triple(it["title"].text(), it["extract"].text(), it["fullurl"].text()) })
    }

    private suspend fun tavily(words: String, key: String): Facts? {
        val body = buildJsonObject {
            put("query", words)
            put("max_results", 3)
        }
        val answer = parse(fetch("https://api.tavily.com/search", mapOf("Authorization" to "Bearer $key", "Content-Type" to "application/json"), "$body"))
        return facts(answer["results"].items().map { Triple(it["title"].text(), it["content"].text(), it["url"].text()) })
    }

    private fun facts(pages: List<Triple<String, String, String>>): Facts? {
        val useful = pages.filter { (_, text, _) -> text.isNotBlank() }.take(MAX_PAGES)
        if (useful.isEmpty()) return null
        return Facts(
            useful.joinToString("\n\n") { (title, text, _) -> "$title: ${text.replace(SPACES, " ").shorten(MAX_TEXT)}" },
            useful.map { (title, _, url) -> Source(title, url) },
        )
    }

    /** Returns null for a place that the service does not know by this name. */
    suspend fun forecast(place: String, language: Language): Forecast? {
        // It has no Serbian names in Latin letters, but Croatian ones are nearly always the same.
        val names = if (language == Language.Serbian) "hr" else "en"
        val found = get("https://geocoding-api.open-meteo.com/v1/search", "name" to place, "count" to "1", "language" to names, "format" to "json")
        val spot = found["results"].items().firstOrNull() ?: return null
        val name = spot["name"].text()
        if (!plain(name).startsWith(plain(place))) return null
        val answer = get(
            "https://api.open-meteo.com/v1/forecast",
            "latitude" to spot["latitude"].text(), "longitude" to spot["longitude"].text(), "timezone" to "auto",
            "current" to "temperature_2m,apparent_temperature,weather_code",
            "daily" to "weather_code,temperature_2m_min,temperature_2m_max,precipitation_probability_max",
        )
        val now = answer["current"]
        val daily = answer["daily"]
        val days = daily["time"].items().mapIndexed { i, date ->
            fun value(key: String) = daily[key].items().getOrNull(i).number().roundToInt()
            Forecast.Day(LocalDate.parse(date.text()), value("weather_code"), value("temperature_2m_min"), value("temperature_2m_max"), value("precipitation_probability_max"))
        }
        if (days.isEmpty()) throw IOException("The forecast is empty")
        return Forecast(
            name, now["temperature_2m"].number().roundToInt(), now["apparent_temperature"].number().roundToInt(), now["weather_code"].number().toInt(),
            days, Source("Open-Meteo", "https://open-meteo.com/"),
        )
    }

    private suspend fun get(address: String, vararg query: Pair<String, String>): JsonElement? =
        parse(fetch(address + query.joinToString("&", "?") { (k, v) -> "$k=${URLEncoder.encode(v, "UTF-8")}" }, emptyMap(), null))

    private companion object {
        // More would hardly help, and a phone needs seconds to read it.
        const val MAX_PAGES = 2
        const val MAX_TEXT = 900
        val SPACES = Regex("\\s+")

        fun parse(text: String): JsonElement? = runCatching { Json.parseToJsonElement(text) }.getOrNull()

        // Services change and leave things out. Whatever is missing reads as empty instead of failing.
        operator fun JsonElement?.get(key: String): JsonElement? = (this as? JsonObject)?.get(key)
        fun JsonElement?.items(): List<JsonElement> = (this as? JsonArray).orEmpty()
        fun JsonElement?.text(): String = (this as? JsonPrimitive)?.contentOrNull.orEmpty()
        fun JsonElement?.number(): Double = (this as? JsonPrimitive)?.doubleOrNull ?: 0.0

        /** Whole sentences, as long as they fit. */
        fun String.shorten(max: Int): String {
            if (length <= max) return trim()
            val end = lastIndexOf(". ", max)
            return (if (end > max / 3) substring(0, end + 1) else substring(0, max)).trim()
        }
    }
}

private suspend fun fetch(url: String, headers: Map<String, String>, body: String?): String = runInterruptible(Dispatchers.IO) {
    val connection = URL(url).openConnection() as HttpURLConnection
    try {
        connection.connectTimeout = 5_000
        connection.readTimeout = 8_000
        connection.setRequestProperty("User-Agent", "Assistant/2.0 (Android)")
        headers.forEach(connection::setRequestProperty)
        if (body != null) {
            connection.doOutput = true
            connection.outputStream.use { it.write(body.toByteArray()) }
        }
        if (connection.responseCode != HttpURLConnection.HTTP_OK) throw IOException("${connection.url.host} answered ${connection.responseCode}")
        connection.inputStream.bufferedReader().use { it.readText() }
    } finally {
        connection.disconnect()
    }
}
