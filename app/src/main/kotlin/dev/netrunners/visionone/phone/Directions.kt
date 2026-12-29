package dev.netrunners.visionone.phone

import dev.netrunners.visionone.protocol.PhoneMessage
import java.time.LocalTime
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeMark
import kotlin.time.TimeSource

/**
 * What a navigation app says about the next turn. The [arrow] is a square of blocks, row by row, and [trip] is what is left of the way,
 * in words. In meters it is [left], when the app says so.
 */
data class Directions(val distance: String, val street: String, val trip: List<String>, val arrow: List<Boolean> = emptyList(), val left: Int? = null) {
    val meters: Double? get() = meters(distance)

    /** They are there. The maps go on showing the last few meters until somebody closes them. */
    val arrived get() = (left?.toDouble() ?: trip.firstNotNullOfOrNull(::meters))?.let { it <= 20 } == true

    /** There is a way, but the app keeps to itself where it goes. */
    val hidden get() = distance.isEmpty() && street.isEmpty()
}

/**
 * Every navigation app writes its notification in its own way, and in the language of the phone. So this looks for what has the form of a
 * distance or a time, and takes the words around it as they are. The [trip] is the small text next to the name of the app, and [short] is
 * the one for the status bar. Returns null when it is not about a way. One that is already [followed] may just say that it looks for another.
 */
fun readDirections(
    title: String, text: String, trip: String, short: String = "", arrow: List<Boolean> = emptyList(), followed: Boolean = false,
    left: Int? = null, now: LocalTime = LocalTime.now(),
): Directions? {
    val texts = listOf(title, text, short).map { it.replace(SPACES, " ").trim() }
    val found = texts.firstNotNullOfOrNull(DISTANCE::find)
    if (found == null && TIME !in trip && (!followed || title.isBlank() && text.isBlank())) return null
    val (heading, below) = texts.map { it.without(found?.value) }
    // A text with a time is about the arrival, not about the turn.
    val street = when {
        TIME in below || below.isEmpty() -> heading
        found == null -> "$heading $below".trim()
        else -> below
    }.replaceFirstChar(Char::uppercase)
    val parts = trip.replace(SPACES, " ").split('·', '•', '|').map { TIME.find(it)?.value ?: it.trim() }.filter { it.isNotEmpty() }
    val arrival = TIME.find(below)?.value?.takeIf { parts.none(TIME::matches) }
    val all = (parts + listOfNotNull(arrival)).filter { it.any(Char::isDigit) }.take(3)
    val rest = all.singleOrNull()?.let { restOfTrip(it, left, found?.groupValues?.get(2) ?: "m", now) }.orEmpty()
    return Directions(found?.run { "${groupValues[1]} ${groupValues[2]}" }.orEmpty(), street, rest + all, arrow, left)
}

/** How long and how far it still is, for apps that only write the [arrival] and have a bar for the meters that are [left]. */
private fun restOfTrip(arrival: String, left: Int?, unit: String, now: LocalTime): List<String> {
    // Somebody may need more than a day for a longer way, and the arrival does not say which day it is.
    if (left == null || left !in 0..100_000 || unit !in setOf("m", "km", "м", "км")) return emptyList()
    val (hour, minute) = TIME.matchEntire(arrival)?.destructured ?: return emptyList()
    val afternoon = arrival.contains('p', ignoreCase = true)
    val hours = if (afternoon || arrival.contains('a', ignoreCase = true)) hour.toInt() % 12 + (if (afternoon) 12 else 0) else hour.toInt()
    val minutes = Math.floorMod(hours * 60 + minute.toInt() - now.hour * 60 - now.minute, 24 * 60).let { if (it > 23 * 60) 0 else it }
    val time = if (minutes < 60) "$minutes min" else "${minutes / 60} h ${minutes % 60} min"
    val m = if (unit.last() == 'м') "м" else "m"
    val way = if (left < 995) "${(left + 5) / 10 * 10} $m" else "%.1f ${if (m == "м") "к" else "k"}$m".format(left / 1000.0)
    return listOf(time, way)
}

/** The words behind the distance, or in front of it: "Turn right" of "In 200 m, turn right". */
private fun String.without(distance: String?): String {
    if (distance == null || distance !in this) return this
    fun String.tidy() = trim { it.isWhitespace() || it in "-–—·•,:|" }
    return substringAfter(distance).tidy().ifEmpty { substringBefore(distance).tidy().takeIf { ' ' in it }.orEmpty() }
}

private fun meters(distance: String): Double? {
    val (number, unit) = DISTANCE.find(distance)?.destructured ?: return null
    val plain = if (unit in SMALL) number.replace(THOUSANDS, "") else number
    return plain.replace(',', '.').toDouble() * METERS.getValue(unit)
}

private val METERS = mapOf("km" to 1000.0, "m" to 1.0, "mi" to 1609.344, "ft" to 0.3048, "yd" to 0.9144, "км" to 1000.0, "м" to 1.0)
private val SMALL = setOf("m", "ft", "yd", "м")
private val DISTANCE = Regex("""(?<![\p{L}\d.,:])(\d{1,3}(?:[., ]\d{3})+|\d+(?:[.,]\d+)?) ?(km|mi|m|ft|yd|км|м)(?![\p{L}\d/])""")
private val THOUSANDS = Regex("""[., ](?=\d{3}(?!\d))""")
private val TIME = Regex("""(\d{1,2}):(\d{2})(?: ?[AaPp]\.? ?[Mm]\b\.?)?""")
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

    /** What the maps last said with a distance to this turn, and the longest one. */
    private var said: Directions? = null
    private var start = 0.0
    private var close = false

    /** Where they were during the last moments, and how fast they go: on foot a turn is close much later than in a car. */
    private val places = ArrayDeque<Pair<TimeMark, Double>>()
    private var speed = 0.0

    fun next(now: Directions): PhoneMessage.Navigation {
        val before = last
        val further = now.meters?.let { it > (said?.meters ?: it) * 1.5 + 30 } == true
        last = now
        if (before == null || before.street != now.street || before.arrow != now.arrow || further) {
            said = null
            start = 0.0
            close = false
            places.clear()
        }
        // At the start of a way the maps may say "0 m", although there is no turn yet.
        val told = now.meters?.takeIf { it > 0 || said != null }
        if (told != null) said = now
        val meters = told ?: countOn(now)
        if (meters != null) {
            start = maxOf(start, meters, 1.0)
            places += clock.markNow() to meters
            while (places.size > 2 && places[1].first.elapsedNow() > WINDOW) places.removeFirst()
            val (since, there) = places.first()
            val time = since.elapsedNow()
            if (time >= WINDOW / 3) speed = ((there - meters) / time.inWholeMilliseconds * 1000).coerceAtLeast(0.0)
            if (meters <= maxOf(NEAR, speed * AHEAD)) close = true
        } else if (said != null) {
            close = true
        }
        val percent = if (meters != null) ((1 - meters / start) * 100).toInt() else if (close) 100 else 0
        val distance = if (told != null) now.distance else meters?.let { "${(it / 10).roundToInt() * 10} ${said?.distance?.last()}" }.orEmpty()
        return PhoneMessage.Navigation(close, percent, now.arrow, distance, now.trip, now.street)
    }

    /** On the last 45 meters or so, Google Maps does not say any more how far it is to the turn, but still how far it is to the end. */
    private fun countOn(now: Directions): Double? {
        val before = said ?: return null
        if (now.left == null || before.left == null || before.distance.last() !in "mм") return null
        return before.meters?.let { (it - (before.left - now.left)).coerceAtLeast(0.0) }
    }

    private companion object {
        val WINDOW = 15.seconds
        const val NEAR = 25.0
        const val AHEAD = 15 // seconds
    }
}
