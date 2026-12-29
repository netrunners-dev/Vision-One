package dev.netrunners.visionone.phone

import java.time.LocalTime
import java.util.Locale
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TestTimeSource
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class DirectionsTest {
    private val locale = Locale.getDefault()

    @Before
    fun decimalPoint() = Locale.setDefault(Locale.ENGLISH)

    @After
    fun likeBefore() = Locale.setDefault(locale)

    /** What version 25.36 writes on Android 16, with and without a live update. */
    @Test
    fun turnsOfGoogleMaps() {
        fun live(title: String, trip: String, left: Int, followed: Boolean = true) =
            readDirections(title, "", trip, short = title.substringBefore(" · ", ""), followed = followed, left = left, now = LocalTime.of(23, 11, 40))?.copy(left = null)
        assertEquals(Directions("650 m", "Turn left", listOf("17 min", "1.2 km", "11:27 PM")), readDirections("650 m", "Turn left", "17 min · 1.2 km · 11:27 PM ETA"))
        assertEquals(Directions("650 m", "Turn left", listOf("17 min", "1.2 km", "23:28")), live("650 m · Turn left", "Arrive 23:28", 1194))
        assertEquals(Directions("650 m", "Turn left", listOf("17 min", "360 m", "11:28 PM")), live("650 m · Turn left", "Arrive 11:28 PM", 358))
        assertEquals(Directions("", "Head toward Trg republike", listOf("1 h 4 min", "5.2 km", "0:15")), live("Head toward Trg republike", "Arrive 0:15", 5160, followed = false))
        assertEquals("they are there", listOf("0 min", "10 m", "23:11"), live("Head south", "Arrive 23:11", 8)!!.trip)
        assertEquals("a way of days", listOf("9:30"), live("Head south", "Arrive 9:30", 235_000)!!.trip)
        assertEquals(
            Directions("850 m", "At the roundabout, take the 2nd exit onto Bul. Oslobođenja", listOf("10 min", "2.2 km", "23:21")),
            live("850 m · At the roundabout, take the 2nd exit onto Bul. Oslobođenja", "Arrive 23:21", 2213),
        )
        assertEquals(Directions("", "Rerouting...", emptyList()), live("Rerouting...", "Arrive ", 1332))
        assertEquals(Directions("", "Rerouting...", emptyList()), readDirections("", "Rerouting...", "", followed = true))
        assertNull(readDirections("", "", "", followed = true))
        assertNull(live("Rerouting...", "Arrive ", 1332, followed = false))
    }

    @Test
    fun theEndOfTheWay() {
        fun arrived(trip: String, left: Int? = null) = readDirections("", "Kalemegdan", trip, left = left)!!.arrived
        assertTrue(arrived("0 min · 10 m · 23:35 ETA"))
        assertFalse(arrived("1 min · 50 m · 23:35 ETA"))
        assertFalse(arrived("12 min · 1.2 km · 23:35 ETA"))
        assertTrue(arrived("Arrive 23:37", left = 9) && arrived("Arrive 23:37", left = 0))
        assertFalse(arrived("Arrive 23:37", left = 42))
        assertFalse(arrived("Arrive 23:37"))
    }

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

    /** A walk on the emulator, from Knez Mihailova into Nikole Spasića. */
    @Test
    fun theLastMetersToATurn() {
        val clock = TestTimeSource()
        val approach = Approach(clock)
        fun next(distance: String, street: String, left: Int? = null) = approach.next(Directions(distance, street, emptyList(), left = left)).also { clock += 5.seconds }
        val left = "Turn left onto Nikole Spasića"
        assertEquals("", next("", "Head toward 1300 Kaplara", 437).distance)
        assertEquals("60 m", next("60 m", left, 424).distance)
        assertFalse(next("50 m", left, 414).close)
        assertEquals("40 m", next("", left, 403).distance)
        assertEquals("30 m", next("", left, 393).distance)
        val near = next("", left, 380)
        assertTrue(near.close && near.distance == "20 m" && near.percent > 60)
        assertEquals("10 m", next("", left, 371).distance)
        assertEquals("0 m", next("", left, 361).distance)
        val after = next("140 m", "Turn right onto Gračanička", 361)
        assertTrue(!after.close && after.percent == 0)
        // Without a live update there is no bar, but they count to the end. At the start they say 0 m, although there is no turn yet.
        val head = next("0 m", "Toward Delijska")
        assertTrue(!head.close && head.percent == 0 && head.distance == "")
        assertFalse(next("", "Toward Delijska").close)
        assertEquals("20 m", next("20 m", "Nikole Spasića").distance)
        val corner = next("0 m", "Nikole Spasića")
        assertTrue(corner.close && corner.percent == 100 && corner.distance == "0 m")
        // Nobody knows what the bar is measured in when the maps use miles.
        next("500 ft", left, 300)
        assertEquals("", next("", left, 200).distance)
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
        // The maps stop to say how far it is when it is right there.
        val there = next("", "Knez Mihailova")
        assertTrue(there.close && there.percent == 100)
        val head = next("", "Head south")
        assertTrue(!head.close && head.percent == 0)
    }
}
