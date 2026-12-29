package dev.netrunners.visionone.phone

import dev.netrunners.visionone.protocol.PhoneMessage
import kotlin.math.abs
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeMark
import kotlin.time.TimeSource

/** What a navigation app says about the next turn. The [arrow] is a square of blocks, row by row, and [trip] is what is left of the way. */
data class Directions(val distance: String, val street: String, val trip: List<String>, val arrow: List<Boolean> = emptyList()) {
    val meters: Double? get() = DISTANCE.find(distance)?.let { found ->
        val (number, unit) = found.destructured
        val plain = if (unit in SMALL) number.replace(THOUSANDS, "") else number
        plain.replace(',', '.').toDouble() * METERS.getValue(unit)
    }

    /** There is a way, but the app keeps to itself where it goes. */
    val hidden get() = distance.isEmpty() && street.isEmpty()
}

/**
 * Every navigation app writes its notification in its own way, and in the language of the phone. So this looks for what has the form of a
 * distance or a time, and takes the words around it as they are. The [trip] is the small text next to the name of the app, and [short] is
 * the one for the status bar. Returns null when it is not about a way.
 */
fun readDirections(title: String, text: String, trip: String, short: String = "", arrow: List<Boolean> = emptyList()): Directions? {
    val texts = listOf(title, text, short).map { it.replace(SPACES, " ").trim() }
    val found = texts.firstNotNullOfOrNull(DISTANCE::find)
    if (found == null && TIME !in trip) return null
    val (heading, below) = texts.map { it.without(found?.value) }
    // A text with a time is about the arrival, not about the turn.
    val street = when {
        TIME in below || below.isEmpty() -> heading
        found == null -> "$heading $below".trim()
        else -> below
    }.replaceFirstChar(Char::uppercase)
    val parts = trip.replace(SPACES, " ").split('·', '•', '|').map { TIME.find(it)?.value ?: it.trim() }.filter { it.isNotEmpty() }
    val arrival = TIME.find(below)?.value?.takeIf { parts.none(TIME::matches) }
    return Directions(found?.run { "${groupValues[1]} ${groupValues[2]}" }.orEmpty(), street, (parts + listOfNotNull(arrival)).take(3), arrow)
}

/** The words behind the distance, or in front of it: "Turn right" of "In 200 m, turn right". */
private fun String.without(distance: String?): String {
    if (distance == null || distance !in this) return this
    fun String.tidy() = trim { it.isWhitespace() || it in "-–—·•,:|" }
    return substringAfter(distance).tidy().ifEmpty { substringBefore(distance).tidy().takeIf { ' ' in it }.orEmpty() }
}

private val METERS = mapOf("km" to 1000.0, "m" to 1.0, "mi" to 1609.344, "ft" to 0.3048, "yd" to 0.9144, "км" to 1000.0, "м" to 1.0)
private val SMALL = setOf("m", "ft", "yd", "м")
private val DISTANCE = Regex("""(?<![\p{L}\d.,:])(\d{1,3}(?:[., ]\d{3})+|\d+(?:[.,]\d+)?) ?(km|mi|m|ft|yd|км|м)(?![\p{L}\d/])""")
private val THOUSANDS = Regex("""[., ](?=\d{3}(?!\d))""")
private val TIME = Regex("""\d{1,2}:\d{2}(?: ?[AaPp]\.? ?[Mm]\b\.?)?""")
private val SPACES = Regex("""[\s\u00A0\u2000-\u200A\u202F]+""")

private operator fun Regex.contains(text: String) = containsMatchIn(text)

/**
 * Makes blocks of the picture of a turn, as large as they fit. Side roads that are only hinted at stay away.
 * Most pictures have nothing around the arrow. In others it is on a disc or a square, and then it is what has another color.
 */
fun arrow(pixels: IntArray, width: Int): List<Boolean> {
    val clearest = pixels.maxOf { it ushr 24 }
    var shape = pixels.indices.filter { (pixels[it] ushr 24) * 2 > clearest }
    if (shape.isEmpty()) return emptyList()
    var box = Box(shape, width)
    if (shape.size > box.width * box.height * 0.65) {
        val ground = shape.groupingBy { pixels[it] and 0xF0F0F0 }.eachCount().maxBy { it.value }.key
        fun difference(at: Int) = (0..16 step 8).maxOf { abs((pixels[at] shr it and 0xF0) - (ground shr it and 0xF0)) }
        val most = shape.maxOf(::difference)
        if (most < 0x30) return emptyList()
        shape = shape.filter { difference(it) * 2 > most }
        box = Box(shape, width)
    }
    val lit = BooleanArray(pixels.size).also { for (i in shape) it[i] = true }
    // A square around it, so that nothing gets out of shape.
    val side = maxOf(box.width, box.height)
    val left = box.left - (side - box.width) / 2f
    val top = box.top - (side - box.height) / 2f
    return List(ARROW * ARROW) { block ->
        val hits = (0 until SAMPLES * SAMPLES).count { sample ->
            val x = (left + (block % ARROW + (sample % SAMPLES + 0.5f) / SAMPLES) * side / ARROW).toInt()
            val y = (top + (block / ARROW + (sample / SAMPLES + 0.5f) / SAMPLES) * side / ARROW).toInt()
            x - box.left in 0 until box.width && y - box.top in 0 until box.height && lit[y * width + x]
        }
        hits * 2 >= SAMPLES * SAMPLES
    }
}

/** Around some pixels, which are in order. */
private class Box(pixels: List<Int>, row: Int) {
    val left = pixels.minOf { it % row }
    val top = pixels.first() / row
    val width = pixels.maxOf { it % row } - left + 1
    val height = pixels.last() / row - top + 1
}

/** The blocks of an arrow on each side. The glasses draw every one of them two pixels wide. */
const val ARROW = 24
private const val SAMPLES = 4

/** Follows the wearer from turn to turn: how far along they are, and when the next one is so close that it is time to look. */
class Approach(private val clock: TimeSource = TimeSource.Monotonic) {
    private var last: Directions? = null
    private var start = 0.0
    private var close = false

    /** Where they were during the last moments, and how fast they go: on foot a turn is close much later than in a car. */
    private val places = ArrayDeque<Pair<TimeMark, Double>>()
    private var speed = 0.0

    fun next(now: Directions): PhoneMessage.Navigation {
        val meters = now.meters
        val before = last?.meters
        val turned = last?.let { it.street != now.street || it.arrow != now.arrow } != false || meters != null && before != null && meters > before * 1.5 + 30
        last = now
        if (turned) {
            places.clear()
            start = 0.0
            close = false
        }
        if (meters != null) {
            start = maxOf(start, meters)
            places += clock.markNow() to meters
            while (places.size > 2 && places[1].first.elapsedNow() > WINDOW) places.removeFirst()
            val (since, there) = places.first()
            val time = since.elapsedNow()
            if (time >= WINDOW / 3) speed = ((there - meters) / time.inWholeMilliseconds * 1000).coerceAtLeast(0.0)
            if (meters <= maxOf(NEAR, speed * AHEAD)) close = true
        }
        val percent = if (meters == null || start == 0.0) 0 else ((1 - meters / start) * 100).toInt()
        return PhoneMessage.Navigation(close, percent, now.arrow, now.distance, now.trip, now.street)
    }

    private companion object {
        val WINDOW = 15.seconds
        const val NEAR = 25.0
        const val AHEAD = 15 // seconds
    }
}
