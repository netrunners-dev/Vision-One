package dev.netrunners.visionone.session

import org.junit.Assert.assertEquals
import org.junit.Test

class NamesTest {
    private val contacts = listOf("Nikola Ranđelović", "Luka Rakić", "Mama", "Svekar", "Ujko", "Zubar", "Šef")

    private fun find(spoken: String, vararg names: String, among: List<String> = contacts) =
        assertEquals(spoken, names.toList(), among.named(spoken) { it })

    @Test
    fun `names have endings`() {
        find("Nikolu Ranđelovića", "Nikola Ranđelović")
        find("Nikoli", "Nikola Ranđelović")
        find("Luka", "Luka Rakić")
        find("Luku", "Luka Rakić")
        find("Luki Rakiću", "Luka Rakić")
        find("Rakića", "Luka Rakić")
        find("mamu", "Mama")
        find("svekra", "Svekar")
        find("ujka", "Ujko")
        find("zubara", "Zubar")
        find("sefa", "Šef")
    }

    @Test
    fun `unclear and unknown names`() {
        val two = contacts + "Luka Primerić"
        find("Luku", "Luka Rakić", "Luka Primerić", among = two)
        find("Luku Primerića", "Luka Primerić", among = two)
        find("Luku", "Luka", among = two + "Luka")
        find("Luku Ranđelovića")
        find("Lukića")
        find("")
    }

    @Test
    fun `names without their accents`() {
        find("Nikolu Randelovica", "Nikola Ranđelović")
        find("Nikolu Randjelovica", "Nikola Ranđelović")
        find("Rakica", "Luka Rakić")
        find("medu", "Meda", among = listOf("Međa", "Meda"))
    }

    @Test
    fun apps() {
        val apps = listOf("YouTube", "YouTube Music", "Kamera", "Podešavanja", "Google Maps")
        assertEquals(listOf("YouTube"), apps.named("YouTube") { it })
        assertEquals(listOf("Kamera"), apps.named("kameru") { it })
        assertEquals(listOf("YouTube Music"), apps.named("youtube music") { it })
        assertEquals(listOf("Google Maps"), apps.named("maps") { it })
    }

    @Test
    fun places() {
        val first = mapOf(
            "Nišu" to "Niš", "Beogradu" to "Beograd", "Novom Sadu" to "Novi Sad", "Kragujevcu" to "Kragujevac", "Čačku" to "Čačak", "Subotici" to "Subotica",
            "Vrnjačkoj Banji" to "Vrnjačka Banja", "Sremskim Karlovcima" to "Sremski Karlovci", "Gornjem Milanovcu" to "Gornji Milanovac", "Parizu" to "Pariz", "Paris" to "Paris",
        )
        for ((spoken, name) in first) assertEquals(name, placeNames(spoken).first())
        for ((spoken, name) in mapOf("Pančevu" to "Pančevo", "Vranju" to "Vranje", "Smederevskoj Palanci" to "Smederevska Palanka", "Njujorku" to "New York", "Banjaluci" to "Banja Luka", "Minhenu" to "München")) {
            assertEquals(spoken, true, name in placeNames(spoken))
        }
    }
}
