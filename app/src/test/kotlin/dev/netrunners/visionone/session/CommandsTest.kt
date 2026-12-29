package dev.netrunners.visionone.session

import dev.netrunners.visionone.protocol.Mode
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class CommandsTest {
    /** A Tuesday morning. */
    private val now = LocalDateTime.of(2026, 12, 29, 10, 15)

    private fun parse(spoken: String) = parseCommand(spoken, now)
    private fun alarm(time: String, vararg spoken: String) = spoken.forEach { assertEquals(it, Command.Alarm(LocalTime.parse(time)), parse(it)) }
    private fun reminder(at: String, what: String, vararg spoken: String) =
        spoken.forEach { assertEquals(it, Command.Reminder(LocalDateTime.parse(at), what), parse(it)) }

    @Test
    fun `alarms in Serbian`() {
        alarm("07:00", "Probudi me sutra u 7", "Probudi me u sedam ujutru", "Molim te probudi me u 7 sati", "Postavi alarm za 7", "Можеш ли да ме пробудиш у 7")
        alarm("06:30", "Navij alarm za 6 i 30", "Alarm u pola 7", "Probudi me u pola sedam", "Probudi me u šest i trideset", "Budilnik u 6:30", "Probudi me u 6 i po")
        alarm("07:45", "Probudi me u petnaest do osam", "Probudi me u 15 do 8")
        alarm("19:00", "Postavi alarm za 7 uveče", "Alarm u 19h")
        alarm("12:00", "Probudi me u podne")
    }

    @Test
    fun `alarms in English`() {
        alarm("07:00", "Wake me up at 7 tomorrow", "Set an alarm for 7", "Please wake me up at seven", "Set an alarm for 7 am")
        alarm("06:30", "Set an alarm for half past six in the morning", "Wake me at 6:30", "Wake me up at six thirty")
        alarm("07:45", "Wake me up at quarter to eight")
        alarm("18:15", "Set an alarm for quarter past six in the evening")
    }

    @Test
    fun `reminders in Serbian`() {
        reminder("2026-12-29T18:00", "Da kupim hleb", "Podseti me u 18 da kupim hleb", "Podseti me da kupim hleb u 18h", "Podseti me u 6 da kupim hleb", "Podseti me večeras u 6 da kupim hleb")
        reminder("2026-12-30T12:00", "Da pozovem zubara", "Podseti me sutra u podne da pozovem zubara")
        reminder("2027-01-01T17:30", "Da platim kiriju", "Podseti me u petak u pola 6 popodne da platim kiriju")
        reminder("2026-12-29T10:35", "Da proverim rernu", "Podseti me za 20 minuta da proverim rernu")
        reminder("2026-12-29T11:45", "Da izvadim veš", "Podseti me za sat i po da izvadim veš")
        reminder("2026-12-29T18:00", "Da kupim 2 hleba", "Podseti me da kupim 2 hleba u 6")
        reminder("2026-12-30T09:00", "Na sastanak", "Podseti me sutra u 9 na sastanak")
    }

    @Test
    fun `reminders in English`() {
        reminder("2026-12-29T21:00", "Take my pills", "Remind me to take my pills at 9 pm", "Remind me at 9 pm to take my pills", "Remind me tonight at 9 to take my pills")
        reminder("2027-01-01T12:00", "Pay the rent", "Remind me on Friday at noon to pay the rent")
        reminder("2026-12-29T10:35", "Check the oven", "Remind me in 20 minutes to check the oven", "Remind me to check the oven in 20 minutes")
        reminder("2026-12-29T10:45", "Call the dentist", "Remind me in half an hour to call the dentist")
        reminder("2026-12-30T08:30", "Leave", "Remind me tomorrow at 8:30 in the morning to leave")
    }

    @Test
    fun `steps of the user`() {
        for (it in listOf("Koliko koraka sam napravio danas?", "Koliko imam koraka", "Koliko koraka", "Broj koraka danas", "How many steps did I take today?", "Show my steps")) {
            assertEquals(it, Command.Steps, parse(it))
        }
        assertNull(parse("Koliko koraka ima do vrha kule?"))
        assertNull(parse("How many steps does the Eiffel Tower have?"))
    }

    @Test
    fun `timers stay timers`() {
        assertEquals(Command.Timer(TimerRequest(300)), parse("Tajmer 5 minuta"))
        assertEquals(Command.Timer(TimerRequest(90)), parse("Set a timer for 90 seconds"))
        assertEquals(Command.Timer(TimerRequest(1200)), parse("Podseti me za 20 minuta"))
    }

    @Test
    fun calls() {
        for ((spoken, who) in mapOf("Pozovi Luku" to "Luku", "Nazovi Nikolu Ranđelovića" to "Nikolu Ranđelovića", "Call Luka" to "Luka", "Please call Luka Rakić" to "Luka Rakić", "Позови Николу" to "Nikolu")) {
            assertEquals(spoken, Command.Call(who), parse(spoken))
        }
        assertNull(parse("Kako se zove glavni grad Australije?"))
        assertNull(parse("Pozovi me kasnije"))
    }

    @Test
    fun messages() {
        assertEquals(Command.Message("Luki", "Kasnim 10 minuta"), parse("Pošalji Luki poruku da kasnim 10 minuta"))
        assertEquals(Command.Message("Nikoli Ranđeloviću", "Stižem"), parse("Javi Nikoli Ranđeloviću da stižem"))
        assertEquals(Command.Message("Luka", "I am on my way"), parse("Text Luka that I am on my way"))
        assertEquals(Command.Message("Nikola", "I'm late"), parse("Text Nikola I'm late"))
        assertEquals(Command.Message("Nikola", "I am late"), parse("Send a message to Nikola saying I am late"))
        assertNull(parse("Reci mi koliko je sati"))
        assertNull(parse("Tell me a joke"))
        assertNull(parse("Napiši pesmu o moru"))
    }

    @Test
    fun music() {
        for (spoken in listOf("Pusti sledeću pesmu", "Sledeća pesma", "Next song please", "Preskoči ovu pesmu", "Skip this song")) assertEquals(spoken, Command.Music(MusicAction.Next), parse(spoken))
        for (spoken in listOf("Pauziraj muziku", "Pauza", "Stop the music", "Zaustavi muziku", "Pause")) assertEquals(spoken, Command.Music(MusicAction.Pause), parse(spoken))
        for (spoken in listOf("Pusti muziku", "Play music", "Nastavi muziku")) assertEquals(spoken, Command.Music(MusicAction.Play), parse(spoken))
        assertEquals(Command.Music(MusicAction.Previous), parse("Pusti prethodnu pesmu"))
        assertNull(parse("Ko peva pesmu Blinding Lights?"))
        assertNull(parse("What is the next holiday in Serbia?"))
    }

    @Test
    fun `the time comes later`() {
        assertEquals(Command.When("Da kupim hleb"), parse("Podseti me da kupim hleb"))
        assertEquals(Command.When(null), parse("Navij alarm"))
        assertEquals(Command.Reminder(LocalDateTime.parse("2026-12-30T09:00"), "Da kupim hleb"), parseCommand("Sutra u 9", now, Command.When("Da kupim hleb")))
        assertEquals(Command.Alarm(LocalTime.of(6, 30)), parseCommand("Pola 7", now, Command.When(null)))
        assertNull(parseCommand("Ko je Nikola Tesla?", now, Command.When(null)))
        assertNull(parse("Sutra u 9"))
    }

    @Test
    fun weather() {
        val tomorrow = LocalDate.of(2026, 12, 30)
        assertEquals(Command.Weather(null, null), parse("Kakvo je vreme?"))
        assertEquals(Command.Weather("Nišu", null), parse("Kakvo je vreme u Nišu?"))
        assertEquals(Command.Weather("Novom Sadu", tomorrow), parse("Kakvo će biti vreme sutra u Novom Sadu?"))
        assertEquals(Command.Weather(null, tomorrow), parse("Da li će sutra padati kiša?"))
        assertEquals(Command.Weather(null, LocalDate.of(2027, 1, 1)), parse("Prognoza za petak"))
        assertEquals(Command.Weather(null, null), parse("Koliko je stepeni napolju?"))
        assertEquals(Command.Weather("Paris", null), parse("What is the weather like in Paris?"))
        assertEquals(Command.Weather("New York", tomorrow), parse("Will it rain in New York tomorrow?"))
        assertEquals(Command.Weather(null, now.toLocalDate()), parse("Do I need an umbrella today?"))
        val last = Command.Weather("Nišu", null)
        assertEquals(Command.Weather("Nišu", tomorrow), parseCommand("A sutra?", now, last))
        assertEquals(Command.Weather("Beogradu", null), parseCommand("A u Beogradu?", now, last))
        assertNull(parseCommand("A ko je gradonačelnik?", now, last))
    }

    @Test
    fun navigation() {
        fun way(place: String, words: String, by: Travel, vararg spoken: String) = spoken.forEach { assertEquals(it, Command.Navigate(place, words, by), parse(it)) }
        way(
            "Kalemegdana", "do Kalemegdana", Travel.Walk,
            "Vodi me do Kalemegdana", "Možeš li da me odvedeš do Kalemegdana?", "Navigacija do Kalemegdana", "Pokreni navigaciju do Kalemegdana",
            "Kako da stignem do Kalemegdana?", "Pokaži mi put do Kalemegdana", "Vodi me peške do Kalemegdana", "Води ме до Калемегдана",
        )
        way("Niš", "u Niš", Travel.Drive, "Vodi me u Niš kolima", "Vodi me kolima u Niš", "Navigiraj autom u Niš")
        way("Bulevar kralja Aleksandra 73", "na Bulevar kralja Aleksandra 73", Travel.Cycle, "Vodi me biciklom na Bulevar kralja Aleksandra 73")
        way("the station", "to the station", Travel.Walk, "Take me to the station", "How do I get to the station?", "Give me directions to the station", "Navigate to the station on foot")
        way("the airport", "to the airport", Travel.Drive, "Take me to the airport by car")
        way("Kalemegdan", "Kalemegdan", Travel.Walk, "Navigacija Kalemegdan")
        way("home", "kući", Travel.Walk, "Vodi me kući")
        way("home", "home", Travel.Drive, "Take me home by car")
        for (spoken in listOf("Navigacija", "Pokreni navigaciju", "Take me", "Navigate")) assertEquals(spoken, Command.Where(Travel.Walk), parse(spoken))
        assertEquals(Command.Navigate("Niša", "do Niša", Travel.Drive), parseCommand("Do Niša", now, Command.Where(Travel.Drive)))
        assertEquals(Command.Navigate("Muzej Nikole Tesle", "Muzej Nikole Tesle", Travel.Walk), parseCommand("Muzej Nikole Tesle", now, Command.Where(Travel.Walk)))
        for (spoken in listOf("Kako da dođem na ideju?", "Kako da dođem u formu?", "How do I get to know people?", "How do I get rid of ants?", "Put svile", "Vodič kroz Beograd", "Vodi računa o zdravlju", "Take me seriously")) assertNull(spoken, parse(spoken))
    }

    @Test
    fun `what the glasses show`() {
        for (spoken in listOf("Pokreni titlove", "Uključi prevod", "Titlovi", "Prikaži titlove", "Start captions", "Turn on the subtitles", "Покрени титлове")) {
            assertEquals(spoken, Command.Show(Mode.Captions), parse(spoken))
        }
        for (spoken in listOf("Ugasi titlove", "Zaustavi prevod", "Stop captions", "Turn off the subtitles", "Skloni to", "Hide")) {
            assertEquals(spoken, Command.Show(Mode.Clock), parse(spoken))
        }
        for (spoken in listOf("Prikaži sat", "Show the clock", "Skloni navigaciju", "Hide the directions")) {
            assertEquals(spoken, Command.Show(Mode.Clock, turns = false), parse(spoken))
        }
        for (spoken in listOf("Zaustavi navigaciju", "Prekini navigaciju", "Ugasi navigaciju", "Stop navigation", "End the navigation", "Turn off navigation", "Stop navigating")) {
            assertEquals(spoken, Command.EndNavigation, parse(spoken))
        }
        assertEquals(Command.Show(Mode.Clock, turns = true), parse("Prikaži navigaciju"))
        assertEquals(Command.Show(Mode.Music), parse("Prikaži muziku"))
        assertEquals(Command.Music(MusicAction.Play), parse("Pokreni muziku"))
        assertEquals(Command.Music(MusicAction.Pause), parse("Zaustavi muziku"))
        for (spoken in listOf("Šta su titlovi?", "Kako da uključim titlove na televizoru?")) assertNull(spoken, parse(spoken))
    }

    @Test
    fun `apps and everything else`() {
        assertEquals(Command.Open("YouTube"), parse("Otvori YouTube"))
        assertEquals(Command.Open("camera"), parse("Open the camera"))
        for (question in listOf(
            "Koliko ljudi živi u Novom Sadu?", "Zašto pada kiša?", "Kolika je temperatura Sunca?", "Ko je gradonačelnik Niša?", "Koliko je 15 puta 23?", "Hvala ti!", "Ispričaj mi vic",
            "Why does it rain?", "Why is the sky blue?", "How do you say thank you in Italian?",
        )) assertNull(question, parse(question))
    }
}
