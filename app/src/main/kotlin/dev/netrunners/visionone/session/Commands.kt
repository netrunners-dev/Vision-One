package dev.netrunners.visionone.session

import dev.netrunners.visionone.ai.toLatin
import dev.netrunners.visionone.protocol.Mode
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.temporal.TemporalAdjusters

enum class MusicAction { Play, Pause, Next, Previous }

enum class Travel { Walk, Drive, Cycle }

/**
 * Things to do on the phone. The app recognizes them itself, in Serbian and English: right away, and without a language
 * model that could call the wrong person or set the wrong hour.
 */
sealed interface Command {
    data class Timer(val request: TimerRequest) : Command
    data class Alarm(val at: LocalTime) : Command
    data class Reminder(val at: LocalDateTime, val what: String) : Command

    /** Something is missing, so the user has to be asked for it. */
    sealed interface Unfinished : Command

    /** An alarm or a reminder without a time. */
    data class When(val what: String?) : Unfinished

    /** A way without its end. */
    data class Where(val by: Travel) : Unfinished

    /** To a [place], or in the [words] that were said, "do Kalemegdana". */
    data class Navigate(val place: String, val words: String, val by: Travel) : Command
    data class Call(val who: String) : Command
    data class Message(val who: String, val text: String) : Command
    data class Music(val action: MusicAction) : Command
    data class Open(val app: String) : Command

    data object EndNavigation : Command

    /** Changes what the glasses show. The clock is also what is left when something ends. Navigation may take its place, unless [turns] says otherwise. */
    data class Show(val mode: Mode, val turns: Boolean? = null) : Command

    /** How far the user walked today. */
    data object Steps : Command

    /** Without a [place] it is where the user lives, without a [day] it is now. */
    data class Weather(val place: String?, val day: LocalDate?) : Command
}

/**
 * Returns null for everything that is not clearly a command. That is a question for the assistant.
 * The [last] command makes sense of answers like "sutra u 7" and "a u Beogradu?".
 */
fun parseCommand(spoken: String, now: LocalDateTime, last: Command? = null): Command? {
    val text = Words(spoken)
    return text.navigate() ?: text.endNavigation() ?: text.show() ?: text.music() ?: text.call() ?: text.message() ?: text.alarm(now) ?: text.reminder(now) ?: parseTimer(spoken)?.let(Command::Timer)
        ?: text.open() ?: text.steps() ?: text.weather(now) ?: text.followUp(now, last)
}

/** The words as they were said, and in a plain form that is easy to compare: "Pošalji" is "posalji". */
private class Words(spoken: String) {
    private val said = WORD.findAll(spoken.toLatin()).map { it.value }.toList().dropWhile { plain(it) in FILLERS || plain(it) in ME }
    private val words = said.map(::plain)

    private fun word(i: Int) = words.getOrNull(i)
    private fun starts(vararg stems: String) = stems.any { word(0)?.startsWith(it) == true }
    private fun from(start: Int) = said.drop(start).joinToString(" ")

    /** "Vodi me do Kalemegdana kolima", "How do I get to the station?" */
    fun navigate(): Command? {
        fun lead(leads: List<List<String>>) = leads.filter { words.take(it.size) == it }.maxOfOrNull { it.size }
        val asked = lead(WAYS)
        val start = asked ?: lead(MAYBE_WAYS) ?: return null
        val rest = (start until words.size).toMutableList()
        val by = travel(rest)
        if (rest.isEmpty()) return Command.Where(by).takeIf { asked != null }
        val first = words[rest[0]]
        val place = when {
            // "How do I get to" and "kako da dođem do" are about places, "kako da dođem na ideju" is not.
            asked == null -> first in setOf("do", "to") && rest.getOrNull(1)?.let { words[it] } !in setOf("know", "sleep")
            words[0].startsWith("navig") -> true
            else -> first in TOWARDS || first in HOME
        }
        return if (place) destination(rest, by) else null
    }

    /** Takes "kolima" or "by car" out of [rest]. Who does not say it walks, since they wear glasses for it. */
    private fun travel(rest: MutableList<Int>): Travel {
        for ((phrase, travel) in TRAVEL) {
            val at = rest.firstOrNull { words.drop(it).take(phrase.size) == phrase } ?: continue
            rest -= (at until at + phrase.size).toSet()
            return travel
        }
        return Travel.Walk
    }

    private fun destination(spoken: List<Int>, by: Travel): Command? {
        val to = words[spoken[0]].takeIf { it in TOWARDS }
        val place = if (to != null) spoken.drop(1) else spoken
        val name = place.joinToString(" ") { said[it] }.ifEmpty { return null }
        // The maps know where that is.
        val home = words[place[0]] in HOME && place.size == 1
        return Command.Navigate(if (home) "home" else name, listOfNotNull(to, name).joinToString(" "), by)
    }

    /** "Skloni navigaciju" only means the glasses, see [show]. */
    fun endNavigation(): Command.EndNavigation? {
        val ends = starts("zaustav", "prekin", "ugas", "iskljuc", "zavrs", "otkaz", "stop", "end", "exit", "cancel", "finish", "quit") || word(0) == "turn" && word(1) == "off"
        return Command.EndNavigation.takeIf { ends && words.size <= 4 && words.any { it.startsWith("navigacij") || it == "navigation" || it == "navigating" } }
    }

    fun show(): Command.Show? {
        if (words.size > 6) return null
        val on = starts("pokren", "ukljuc", "upal", "prikaz", "pokaz", "show", "start", "enable") || word(0) == "turn" && word(1) == "on"
        val off = starts("ugas", "iskljuc", "zaustav", "prekin", "sklon", "sakri", "zatvor", "stop", "hide", "close", "dismiss", "disable") || word(0) == "turn" && word(1) == "off"
        fun about(vararg stems: String) = words.any { w -> stems.any(w::startsWith) }
        val captions = about("titl", "prevod", "caption", "subtitle", "translat")
        val navigation = about("navigacij", "skretanj", "navigation", "directions")
        return when {
            navigation && (on || off) -> Command.Show(Mode.Clock, turns = on)
            captions && (on || words.size == 1) -> Command.Show(Mode.Captions)
            captions && off -> Command.Show(Mode.Clock)
            // "Pokreni muziku" is for the player, "prikaži muziku" is about the glasses.
            starts("prikaz", "pokaz", "show") && about("muzik", "pesm", "music", "song") -> Command.Show(Mode.Music)
            starts("prikaz", "pokaz", "show") && about("sat", "clock", "time") -> Command.Show(Mode.Clock, turns = false)
            starts("sklon", "sakri", "zatvor", "hide", "close", "dismiss") && words.size <= 2 -> Command.Show(Mode.Clock)
            else -> null
        }
    }

    fun music(): Command.Music? {
        if (words.size > 5) return null
        val about = words.any { it.startsWith("pesm") || it.startsWith("muzik") || it.startsWith("numer") || it in setOf("song", "music", "track") }
        val action = when {
            words.any { it.startsWith("sledec") || it.startsWith("preskoc") || it == "next" || it == "skip" } -> MusicAction.Next
            words.any { it.startsWith("prethodn") || it == "previous" } -> MusicAction.Previous
            starts("pauz", "pause") || about && starts("zaustav", "stop", "ugas", "prekin", "turn") -> MusicAction.Pause
            about && starts("pust", "pokren", "nastav", "play", "start", "resume", "continue") -> MusicAction.Play
            else -> return null
        }
        return Command.Music(action).takeIf { about || words.size <= 1 || action == MusicAction.Pause && words.size <= 2 }
    }

    fun call(): Command.Call? {
        if (word(0) !in setOf("pozovi", "nazovi", "zovi", "okreni", "cimni", "pozoves", "nazoves", "call", "phone", "ring", "dial")) return null
        return from(1).takeIf { it.isNotEmpty() && word(1) !in ME }?.let(Command::Call)
    }

    fun message(): Command.Message? {
        val sending = starts("posalj", "napis", "pisi", "poruc", "javi", "send", "text", "message", "tell", "write") || word(0) == "reci"
        if (!sending) return null
        // The name is what is left between the verb, "a message to" and "that".
        val that = words.withIndex().firstOrNull { (i, w) -> i > 1 && w in setOf("da", "that", "saying") }?.index
        val names = (1 until (that ?: words.size)).filter { !words[it].startsWith("poruk") && words[it] !in setOf("a", "an", "to", "sms", "message", "text", "za") }
        if (names.isEmpty() || words[names[0]] in ME) return null
        val aboutMessage = starts("text", "message", "poruc", "javi") || words.any { it.startsWith("poruk") || it == "sms" || it == "message" || it == "text" }
        if (that != null) return Command.Message(names.joinToString(" ") { said[it] }, from(that + 1).capital()).takeIf { that + 1 < said.size }
        // "Text Luka I am late" has nothing between the name and the words, so the name is one word.
        return Command.Message(said[names[0]], from(names[0] + 1).capital()).takeIf { aboutMessage && names.size > 1 }
    }

    fun alarm(now: LocalDateTime): Command? {
        val wake = starts("probud", "budi") || word(0) == "wake"
        if (!wake && words.none { it.startsWith("alarm") || it.startsWith("budilnik") }) return null
        return moment(words, now, wake = true)?.let { Command.Alarm(it.at.toLocalTime()) } ?: Command.When(null).takeIf { words.size <= 4 }
    }

    fun reminder(now: LocalDateTime): Command? {
        if (!starts("podset", "remind") && word(0) != "reminder") return null
        val time = moment(words, now, wake = false)
        val rest = words.indices.filter { it > 0 && it !in time?.words.orEmpty() && !(it == 1 && words[it] in ME) }
        val what = rest.dropWhile { words[it] in setOf("to", "that", "about", "za", "of") }.joinToString(" ") { said[it] }.capital()
        return when {
            // Without anything to do it is a timer, which counts down on the glasses.
            what.isEmpty() -> null
            time == null -> Command.When(what)
            else -> Command.Reminder(time.at, what)
        }
    }

    fun open(): Command.Open? {
        if (word(0) !in setOf("otvori", "otvoris", "open", "launch")) return null
        return from(1).removePrefix("the ").removePrefix("aplikaciju ").takeIf { it.isNotEmpty() }?.let(Command::Open)
    }

    /** About the user, and not about the stairs of a tower. */
    fun steps(): Command.Steps? {
        val asks = ("koliko" in words || "broj" in words) && words.any { it.startsWith("korak") } || "steps" in words && ("many" in words || "my" in words)
        val own = setOf("sam", "danas", "moj", "imam", "i", "my", "today")
        return Command.Steps.takeIf { asks && (words.size <= 2 || words.any(own::contains)) }
    }

    fun weather(now: LocalDateTime): Command.Weather? {
        if (starts("zasto", "kako", "why", "sta je", "od cega") || word(0) == "how" && word(1) in setOf("does", "do", "is")) return null
        fun any(vararg stems: String) = words.any { w -> stems.any(w::startsWith) }
        val falling = words.any { it in setOf("kisa", "kise", "kisu", "sneg", "snega", "rain", "raining", "snow", "snowing") }
        val (place, placed) = place()
        val here = placed || any("napolj", "danas", "sutra", "prekosutra", "trenutn", "sada", "outside", "today", "tomorrow", "now")
        val about = any("prognoz", "kisobran", "weather", "forecast", "umbrella") ||
            "vreme" in words && any("kakvo", "kakav") ||
            falling && any("pada", "bude", "biti", "hoce", "will", "is", "going", "ocekuje") ||
            here && any("stepen", "temperatur", "degrees")
        return if (about) Command.Weather(place, day(words, now, mutableSetOf())) else null
    }

    /** Where, and whether a place was named at all. Names stand after "u", "na", "in" or "at". */
    private fun place(): Pair<String?, Boolean> {
        for (i in words.indices) {
            if (words[i] !in setOf("u", "na", "in", "at", "za", "for")) continue
            val name = (i + 1 until words.size).takeWhile { words[it] !in NOT_PLACES && DAYS.keys.none(words[it]::startsWith) && words[it].none(Char::isDigit) }.take(3)
            if (name.isNotEmpty()) return name.joinToString(" ") { said[it].capital() } to true
        }
        return null to false
    }

    fun followUp(now: LocalDateTime, last: Command?): Command? {
        if (words.size > 6) return null
        if (last is Command.When) {
            val at = moment(words, now, wake = last.what == null)?.at ?: return null
            return if (last.what == null) Command.Alarm(at.toLocalTime()) else Command.Reminder(at, last.what)
        }
        if (last is Command.Where && words.isNotEmpty()) return destination(words.indices.toList(), last.by)
        // "A sutra?", "And in Paris?"
        if (last !is Command.Weather || !(starts("sta") || word(0) in setOf("a", "and", "what", "how"))) return null
        val place = place().first
        val day = day(words, now, mutableSetOf())
        return if (place == null && day == null) null else Command.Weather(place ?: last.place, day ?: last.day)
    }

    private fun String.capital() = replaceFirstChar { it.uppercaseChar() }

    private companion object {
        val WORD = Regex("""[\p{L}\d+]+(?:[:.]\d{2}(?!\d))?(?:['’]\p{L}+)?""")
        val ME = setOf("me", "mi", "mene", "nam", "nas", "us")
        val FILLERS = setOf("molim", "te", "hej", "ej", "ajde", "daj", "mozes", "li", "da", "please", "can", "could", "you", "hey", "ok", "okay", "asistent", "assistant")
        fun phrases(vararg all: String) = all.map { it.split(' ') }
        val WAYS = phrases(
            "vodi", "vodi me", "vodis", "odvedi", "odvedi me", "odvedes", "povedi me", "navigiraj", "navigiraj me", "navigacija", "navigaciju",
            "pokreni navigaciju", "ukljuci navigaciju", "navigate", "navigate me", "take me", "bring me", "guide me", "lead me", "navigation",
            "start navigation", "start navigating", "directions", "get directions", "give me directions", "show me directions",
        )
        val MAYBE_WAYS = phrases(
            "put", "pokazi put", "pokazi mi put", "prikazi put", "nadji put", "kako da dodjem", "kako da stignem", "kako da odem", "kako mogu da dodjem",
            "kako mogu da stignem", "kako se stize", "kako se ide", "how do i get", "how can i get", "show me the way", "find the way", "the way",
        )
        val TOWARDS = setOf("do", "na", "u", "ka", "prema", "kod", "to", "towards")
        val HOME = setOf("kuci", "kuce", "home")
        val TRAVEL = phrases("peske", "pesice", "pjeske", "walking", "on foot").map { it to Travel.Walk } +
            phrases("kolima", "autom", "automobilom", "driving", "by car").map { it to Travel.Drive } +
            phrases("biciklom", "cycling", "by bike", "by bicycle").map { it to Travel.Cycle }
        val NOT_PLACES = setOf(
            "danas", "sutra", "prekosutra", "trenutno", "sada", "sad", "ovog", "ovoj", "podne", "toku", "vikend", "nedelju", "napolju", "vreme", "ce", "li", "bude",
            "today", "tomorrow", "now", "right", "the", "this", "morning", "evening", "afternoon", "outside", "next", "a", "an", "is", "like", "it", "me",
        )
    }
}

internal class Moment(val at: LocalDateTime, val words: Set<Int>)

/**
 * Finds a time in plain words: "u pola 8", "sutra u podne", "za 20 minuta", "at half past six", "on Friday at 5 pm".
 * An hour without a part of the day is the next one to come. To [wake] somebody it is always in the morning.
 */
internal fun moment(words: List<String>, now: LocalDateTime, wake: Boolean): Moment? {
    val used = mutableSetOf<Int>()
    relative(words, used)?.let { return Moment(now.plusSeconds(it).withNano(0), used) }

    val evening = words.mark(used, "popodne", "poslepodne", "uvece", "vece", "veceras", "afternoon", "evening", "tonight", "pm", "p.m")
    val morning = words.mark(used, "ujutru", "ujutro", "jutros", "morning", "am", "a.m")
    val day = day(words, now, used)
    val named = day != null || "veceras" in words || "tonight" in words
    val clock = clock(words, used) ?: return null
    var hour = clock.first
    val open = hour in 1..11 && !morning && !evening // could be both
    if (evening && hour in 1..11) hour += 12
    if (open && !wake && named && hour < 7) hour += 12
    var at = (day ?: now.toLocalDate()).atTime(hour % 24, clock.second)
    if (hour == 24) at = at.plusDays(1)
    if (!named && !at.isAfter(now)) at = if (open && !wake && at.plusHours(12).isAfter(now)) at.plusHours(12) else at.plusDays(1)
    // The small words in front of a time belong to it. "in the morning" has two of them.
    repeat(2) { words.forEachIndexed { i, w -> if (i + 1 in used && w in BEFORE_TIME) used += i } }
    return Moment(at, used)
}

private fun List<String>.mark(used: MutableSet<Int>, vararg names: String): Boolean {
    val found = indices.filter { this[it] in names }
    used += found
    return found.isNotEmpty()
}

private fun day(words: List<String>, now: LocalDateTime, used: MutableSet<Int>): LocalDate? {
    val today = now.toLocalDate()
    if (words.mark(used, "prekosutra")) return today.plusDays(2)
    if (words.mark(used, "sutra", "tomorrow")) return today.plusDays(1)
    if (words.mark(used, "danas", "today")) return today
    for ((i, word) in words.withIndex()) {
        val day = DAYS.entries.firstOrNull { word.startsWith(it.key) }?.value ?: continue
        used += i
        return today.with(TemporalAdjusters.next(day))
    }
    return null
}

/** "za 20 minuta", "in an hour and a half": seconds from now. */
private fun relative(words: List<String>, used: MutableSet<Int>): Long? {
    for (start in words.indices) {
        if (words[start] != "za" && words[start] != "in") continue
        var i = start + 1
        var seconds = 0L
        var last = 0L
        while (i < words.size) {
            if (words[i] == "i" || words[i] == "and") {
                // "sat i po", "an hour and a half"
                val half = listOf(listOf("po"), listOf("a", "half"), listOf("half")).firstOrNull { words.subList(i + 1, words.size).take(it.size) == it }
                if (half != null && last > 0) {
                    seconds += last / 2
                    i += 1 + half.size
                    break
                }
                i++
            }
            val half = words.getOrNull(i) == "pola" || words.getOrNull(i) == "half"
            val number = if (half) null else number(words, i)
            var next = i + (number?.second ?: if (half) 1 else 0)
            if (half && words.getOrNull(next) in setOf("a", "an")) next++
            val unit = words.getOrNull(next)?.let(::unit) ?: break
            last = unit
            seconds += if (half) unit / 2 else (number?.first ?: 1).toLong() * unit
            i = next + 1
            if (words.getOrNull(i) == "vremena") i++
        }
        if (seconds > 0) {
            used += start until i
            return seconds
        }
    }
    return null
}

private fun unit(word: String): Long? = when {
    word.startsWith("sekund") || word.startsWith("second") -> 1
    word.startsWith("minut") -> 60
    word in setOf("sat", "sata", "sati") || word.startsWith("hour") -> 3600
    word in setOf("dan", "dana", "day", "days") -> 86_400
    else -> null
}

/** The hour and the minute. The hour may be 24. */
private fun clock(words: List<String>, used: MutableSet<Int>): Pair<Int, Int>? {
    fun hour(i: Int) = number(words, i)?.takeIf { it.first in 0..24 }
    fun take(from: Int, to: Int, hour: Int, minute: Int): Pair<Int, Int> {
        used += from until to
        return (if (hour < 0) hour + 24 else hour) to minute
    }
    for ((i, w) in words.withIndex()) {
        if (i in used) continue
        DIGITAL.matchEntire(w)?.let { m ->
            val (h, m2) = m.destructured
            if (h.toInt() <= 24 && m2.toInt() < 60) return take(i, i + 1, h.toInt(), m2.toInt())
        }
        when (w) {
            "podne", "noon", "midday" -> return take(i, i + 1, 12, 0)
            "ponoc", "midnight" -> return take(i, i + 1, 24, 0)
            "pola" -> hour(i + 1)?.let { (h, n) -> return take(i, i + 1 + n, h - 1, 30) }
            "half" -> {
                val past = if (words.getOrNull(i + 1) == "past") 1 else 0
                hour(i + 1 + past)?.let { (h, n) -> return take(i, i + 1 + past + n, h, 30) }
            }
        }
        val (first, length) = (if (w == "quarter" || w == "cetvrt") 15 to 1 else number(words, i)) ?: continue
        val after = words.getOrNull(i + length)
        if ((after == "do" || after == "to") && first < 60) hour(i + length + 1)?.let { (h, n) -> return take(i, i + length + 1 + n, h - 1, 60 - first) }
        if (after == "past" && first < 60) hour(i + length + 1)?.let { (h, n) -> return take(i, i + length + 1 + n, h, first) }
        // A bare number is only an hour when the words around it say so: "kupi 2 hleba u 6".
        val said = words.getOrNull(i - 1) in setOf("u", "za", "at", "for", "oko", "around", "by", "alarm") || after in HOURS || after in PARTS || words.size == length
        if (!said || first > 24) continue
        var end = i + length
        if (words.getOrNull(end) in HOURS) end++
        if (words.getOrNull(end) == "i") {
            if (words.getOrNull(end + 1) == "po") return take(i, end + 2, first, 30)
            number(words, end + 1)?.takeIf { it.first in 1..59 }?.let { (m, n) ->
                val tail = if (words.getOrNull(end + 1 + n)?.startsWith("minut") == true) 1 else 0
                return take(i, end + 1 + n + tail, first, m)
            }
        }
        number(words, end)?.takeIf { it.first in 10..59 }?.let { (m, n) -> return take(i, end + n, first, m) }
        return take(i, end, first, 0)
    }
    return null
}

/** A number in digits or words, and how many words it takes. */
private fun number(words: List<String>, i: Int): Pair<Int, Int>? {
    val word = words.getOrNull(i) ?: return null
    word.removeSuffix("h").toIntOrNull()?.let { return it to 1 }
    val value = COUNT[word] ?: return null
    if (value < 20 || value % 10 != 0) return value to 1
    // "dvadeset pet", "dvadeset i pet", "twenty five"
    val gap = if (words.getOrNull(i + 1) == "i" && value == 20) 2 else 1
    val ones = COUNT[words.getOrNull(i + gap)]?.takeIf { it in 1..9 } ?: return value to 1
    return value + ones to 1 + gap
}

private val DIGITAL = Regex("""(\d{1,2})[:.](\d{2})h?""")
private val HOURS = setOf("sati", "sata", "sat", "h", "casova", "casa", "cas", "o'clock", "oclock")
private val PARTS = setOf("ujutru", "ujutro", "popodne", "uvece", "am", "pm")
private val BEFORE_TIME = setOf("u", "na", "za", "at", "on", "for", "in", "the", "by", "oko", "around", "this")
private val DAYS = mapOf(
    "ponedelj" to DayOfWeek.MONDAY, "utor" to DayOfWeek.TUESDAY, "sred" to DayOfWeek.WEDNESDAY, "cetvrtak" to DayOfWeek.THURSDAY,
    "petak" to DayOfWeek.FRIDAY, "subot" to DayOfWeek.SATURDAY, "nedelj" to DayOfWeek.SUNDAY,
    "monday" to DayOfWeek.MONDAY, "tuesday" to DayOfWeek.TUESDAY, "wednesday" to DayOfWeek.WEDNESDAY, "thursday" to DayOfWeek.THURSDAY,
    "friday" to DayOfWeek.FRIDAY, "saturday" to DayOfWeek.SATURDAY, "sunday" to DayOfWeek.SUNDAY,
)
private val COUNT: Map<String, Int> = buildMap {
    val serbian = "jedan dva tri cetiri pet sest sedam osam devet deset jedanaest dvanaest trinaest cetrnaest petnaest sesnaest sedamnaest osamnaest devetnaest dvadeset"
    val english = "one two three four five six seven eight nine ten eleven twelve thirteen fourteen fifteen sixteen seventeen eighteen nineteen twenty"
    for (names in listOf(serbian, english)) names.split(' ').forEachIndexed { i, name -> put(name, i + 1) }
    putAll(mapOf("jednu" to 1, "jedno" to 1, "dve" to 2, "trideset" to 30, "cetrdeset" to 40, "pedeset" to 50, "thirty" to 30, "forty" to 40, "fifty" to 50))
}

/** Lower case without accents: "Pošalji" becomes "posalji", "đ" becomes "dj". */
internal fun plain(text: String): String = buildString {
    for (c in text.lowercase()) {
        when (c) {
            'č', 'ć' -> append('c')
            'š' -> append('s')
            'ž' -> append('z')
            'đ' -> append("dj")
            '’' -> append('\'')
            else -> append(c)
        }
    }
}
