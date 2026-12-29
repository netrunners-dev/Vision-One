package dev.netrunners.visionone.session

import dev.netrunners.visionone.ai.toLatin

data class TimerRequest(val seconds: Long, val label: String = "")

private val NUMBERS = mapOf(
    "jedan" to 1, "jednu" to 1, "jedno" to 1, "minut" to 1, "dva" to 2, "dve" to 2, "tri" to 3, "cetiri" to 4, "pet" to 5, "sest" to 6,
    "sedam" to 7, "osam" to 8, "devet" to 9, "deset" to 10, "petnaest" to 15, "dvadeset" to 20, "trideset" to 30, "cetrdeset" to 40,
    "pola" to 30, "a" to 1, "an" to 1, "one" to 1, "two" to 2, "three" to 3, "four" to 4, "five" to 5, "six" to 6, "seven" to 7,
    "eight" to 8, "nine" to 9, "ten" to 10, "fifteen" to 15, "twenty" to 20, "thirty" to 30, "forty" to 40, "half" to 30,
)

private val WORDS = Regex("""[\p{L}\d]+""")
private val START = Regex("""\b(tajmer\w*|timer|podseti|remind|odbroj\w*|countdown)\b""")

/**
 * Understands "tajmer 5 minuta", "podseti me za sat i 20 minuta" or "set a timer for ten minutes",
 * so that timers work right away and without the language model. Returns null for anything else.
 */
fun parseTimer(spoken: String): TimerRequest? {
    val text = spoken.toLatin().lowercase().map { PLAIN[it] ?: it }.joinToString("")
    if (!START.containsMatchIn(text)) return null
    var seconds = 0L
    var number: Int? = null
    for (word in WORDS.findAll(text).map { it.value }) {
        val unit = when {
            word.startsWith("sekund") || word.startsWith("second") -> 1
            word.startsWith("minut") -> 60
            word == "sat" || word == "sata" || word == "sati" || word.startsWith("hour") -> 3600
            else -> null
        }
        if (unit != null) {
            // "pola sata" and "half an hour" are 30 minutes.
            seconds += if (number == HALF && unit == 3600) 1800 else (number ?: 1).toLong() * unit
            number = null
        } else {
            val value = word.toIntOrNull() ?: NUMBERS[word]
            when {
                word == "pola" || word == "half" -> number = HALF
                value != null && number != HALF -> number = if (number != null && number % 10 == 0 && value < 10) number + value else value
            }
        }
    }
    return TimerRequest(seconds).takeIf { seconds in 1..MAX_SECONDS }
}

private const val HALF = -1
private const val MAX_SECONDS = 24 * 3600L
private val PLAIN = mapOf('č' to 'c', 'ć' to 'c', 'š' to 's', 'ž' to 'z')
