package dev.netrunners.visionone.phone

import kotlin.time.Duration.Companion.seconds
import kotlin.time.TestTimeSource
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DirectionsTest {
    @Test
    fun turnsOfDifferentApps() {
        val trip = listOf("12 min", "900 m", "21:45")
        assertEquals(Directions("200 m", "Cara Dušana", trip), readDirections("200 m", "Cara Dušana", "12 min · 900 m · 21:45 ETA"))
        assertEquals(
            Directions("100 yd", "Silver Canoe Way toward Meditation Lane", listOf("23 hr 33 min", "110 km", "3:15 PM")),
            readDirections("100 yd", "Silver Canoe Way toward Meditation Lane", "23 hr 33 min · 110 km · 3:15 PM ETA"),
        )
        assertEquals(Directions("0 yd", "High St", listOf("21:53")), readDirections("0 yd - High St", "Abingdon Marina - 21:53 ETA", ""))
        assertEquals(Directions("400 ft", "Oak Street", listOf("5:30 PM")), readDirections("In 400 ft - Turn right", "Oak Street", "ETA 5:30\u202FPM"))
        assertEquals(Directions("1,2 km", "Skrenite desno", trip), readDirections("1,2\u00A0km • Skrenite desno", "", "12 min • 900 m • 21:45"))
        assertEquals(Directions("200 м", "Скрените лево", listOf("21:45")), readDirections("За 200 м скрените лево", "", "21:45"))
        assertEquals(Directions("300 m", "Turn left in", trip), readDirections("Turn left in 300 m", "", "12 min · 900 m · 21:45"))
        assertEquals(Directions("", "Krenite ka jugoistoku Cara Dušana", trip), readDirections("Krenite ka jugoistoku", "Cara Dušana", "12 min · 900 m · 21:45 ETA"))
        assertEquals(Directions("40 m", "Knez Mihailova", listOf("21:45")), readDirections("Knez Mihailova", "", "21:45", short = "40 m"))
    }

    @Test
    fun whatIsNotATurn() {
        val hidden = readDirections("", "", "Arrive 19:58")!!
        assertTrue(hidden.hidden)
        assertEquals(listOf("19:58"), hidden.trip)
        assertNull(readDirections("Sharing your location", "With Luka until 21:45", ""))
        assertNull(readDirections("Downloading Belgrade", "45% of 120 MB, 5 min left", ""))
        assertNull(readDirections("50 km/h", "Speed limit", ""))
        assertNull(readDirections("", "", ""))
    }

    @Test
    fun distancesInMeters() {
        fun meters(distance: String) = Directions(distance, "", emptyList()).meters
        for ((distance, meters) in listOf("120 m" to 120.0, "1,2 km" to 1200.0, "1.2 km" to 1200.0, "1.250 m" to 1250.0, "500 ft" to 152.4, "0.5 mi" to 804.672, "200 м" to 200.0)) {
            assertEquals(distance, meters, meters(distance)!!, 0.001)
        }
        assertNull(meters(""))
    }

    /** An arrow to the right in a square of 96 pixels, 12 of them for a letter. */
    private val shape = listOf(
        "....b...",
        "....b#..",
        "....b##.",
        "..######",
        "..######",
        "..##b##.",
        "..##b#..",
        "..##b...",
    )

    private fun picture(paint: (Char) -> Int) = IntArray(96 * 96) { paint(shape[it / 96 / 12][it % 96 / 12]) }

    @Test
    fun arrowsOfAllKinds() {
        val white = 0xFFFFFFFF.toInt()
        val plain = arrow(picture { if (it == '#') white else 0 }, 96)
        assertEquals(ARROW * ARROW, plain.size)
        fun at(x: Int, y: Int) = plain[y * ARROW + x]
        assertTrue(at(2, 10) && at(21, 10) && at(2, 22))
        assertFalse("it stays as narrow as it is", at(0, 10) || at(23, 10))
        assertFalse(at(2, 1) || at(21, 22) || at(10, 22))
        // A road that is only hinted at makes no difference, and neither does a background.
        assertEquals(plain, arrow(picture { if (it == '#') white else if (it == 'b') 0x5AFFFFFF else 0 }, 96))
        assertEquals(plain, arrow(picture { if (it == '#') white else 0xFF1A73E8.toInt() }, 96))
        assertEquals(plain, arrow(picture { if (it == '#') 0xFF202124.toInt() else white }, 96))
        assertEquals(emptyList<Boolean>(), arrow(IntArray(96 * 96), 96))
        assertEquals(emptyList<Boolean>(), arrow(IntArray(96 * 96) { white }, 96))
        // Straight on is thin, and stays that way.
        val straight = arrow(IntArray(96 * 96) { if (it % 96 in 42..53) white else 0 }, 96)
        for (i in straight.indices) assertEquals(i % ARROW in 11..12 || i % ARROW == 10 && straight[10], straight[i])
    }

    @Test
    fun aTurnIsCloserOnFootThanInACar() {
        fun closeAt(speed: Double): Int {
            val clock = TestTimeSource()
            val approach = Approach(clock)
            var meters = 600.0
            while (true) {
                val message = approach.next(Directions("${(meters / 10).toInt() * 10} m", "Cara Dušana", emptyList()))
                if (message.close) return meters.toInt()
                meters -= speed
                clock += 1.seconds
            }
        }
        assertTrue("on foot at ${closeAt(1.4)}", closeAt(1.4) in 20..40)
        assertTrue("in a car at ${closeAt(14.0)}", closeAt(14.0) in 180..240)
    }

    @Test
    fun theWayToATurn() {
        val clock = TestTimeSource()
        val approach = Approach(clock)
        fun next(distance: String, street: String) = approach.next(Directions(distance, street, emptyList())).also { clock += 60.seconds }
        assertEquals(0, next("200 m", "Cara Dušana").percent)
        assertEquals(50, next("100 m", "Cara Dušana").percent)
        assertTrue(next("20 m", "Cara Dušana").close)
        assertTrue("it stays close while they wait", next("30 m", "Cara Dušana").close)
        val after = next("400 m", "Knez Mihailova")
        assertTrue(!after.close && after.percent == 0)
        assertEquals(75, next("100 m", "Knez Mihailova").percent)
        // Two turns may have the same name.
        val same = next("300 m", "Knez Mihailova")
        assertTrue(!same.close && same.percent == 0)
        assertEquals(0, next("", "Knez Mihailova").percent)
    }
}
