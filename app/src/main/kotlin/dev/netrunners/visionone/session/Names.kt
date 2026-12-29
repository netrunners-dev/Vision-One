package dev.netrunners.visionone.session

/**
 * Finds what somebody means by a name. In a Serbian sentence names have endings, so "Luku Rakića" is Luka Rakić
 * and "kameru" is Kamera. Returns more than one when several fit equally well.
 */
internal fun <T> List<T>.named(spoken: String, name: (T) -> String): List<T> {
    val scored = map { it to likeness(spoken, name(it)) }.filter { it.second > 0 }
    val best = scored.maxOfOrNull { it.second } ?: return emptyList()
    return scored.filter { it.second == best }.map { it.first }.distinctBy { plain(name(it)) }
}

/** 0 when the names have nothing to do with each other. */
private fun likeness(spoken: String, name: String): Int {
    val said = plain(spoken).split(SPACES).filter { it.isNotEmpty() }
    val rest = plain(name).split(SPACES).filter { it.isNotEmpty() }.toMutableList()
    if (said.isEmpty() || rest.isEmpty()) return 0
    var score = 0
    for (word in said) {
        val (match, points) = rest.map { it to sameWord(word, it) }.maxByOrNull { it.second } ?: return 0
        if (points == 0) return 0
        score += points
        rest -= match
    }
    // "Nikola" is rather Nikola than Nikola Ranđelović.
    return score * 10 - rest.size.coerceAtMost(9)
}

private fun sameWord(spoken: String, name: String): Int = when {
    declined(spoken, name) -> 3
    // Many write đ as a plain d.
    declined(spoken.replace("dj", "d"), name.replace("dj", "d")) -> 2
    else -> 0
}

private fun declined(spoken: String, name: String): Boolean {
    if (spoken == name) return true
    val stem = name.trimEnd('a', 'e', 'i', 'o', 'u').ifEmpty { return false }
    val stems = buildList {
        add(stem)
        // Svekar becomes svekra, Čačak becomes Čačka.
        if (stem == name && stem.length > 3 && stem[stem.length - 2] == 'a') add(stem.removeRange(stem.length - 2, stem.length - 1))
    }
    return stems.any { spoken.startsWith(it) && spoken.substring(it.length) in ENDINGS }
}

/** "Nišu" and "Novom Sadu" are how places sound in a sentence. These are the names they may have on a map, the likely ones first. */
internal fun placeNames(spoken: String): List<String> {
    val words = spoken.split(SPACES)
    val last = words.last()
    val names = buildList {
        val stem = last.dropLast(1)
        when {
            last.length < 4 -> Unit
            last.endsWith("cima") -> add(last.dropLast(3) + "i") // Karlovcima
            last.endsWith("ci") -> addAll(listOf(stem + "a", last.dropLast(2) + "ka")) // Subotici, Palanci
            last.endsWith("i") -> add(stem + "a")
            last.endsWith("u") -> {
                if (stem.last() in "ck" && stem[stem.length - 2] !in "aeiou") add(stem.dropLast(1) + "a" + stem.last()) // Leskovcu, Čačku
                addAll(listOf(stem, stem + "o", stem + "e")) // Nišu, Pančevu, Vranju
            }
        }
        add(last)
    }
    val before = words.dropLast(1).map {
        when {
            it.endsWith("om") || it.endsWith("em") -> it.dropLast(2) + "i" // Novom, Gornjem
            it.endsWith("oj") -> it.dropLast(2) + "a" // Vrnjačkoj
            it.endsWith("im") -> it.dropLast(1) // Sremskim
            else -> it
        }
    }
    return names.map { (before + it).joinToString(" ") }.distinct().map { ABROAD[plain(it)] ?: it }
}

private val SPACES = Regex("[\\s-]+")
private val ENDINGS = setOf("", "a", "u", "e", "i", "o", "om", "em", "oj")

/** Names that only Serbian writes this way, so maps do not know them. */
private val ABROAD = mapOf(
    "njujork" to "New York", "vasington" to "Washington", "cikago" to "Chicago", "majami" to "Miami", "los andjeles" to "Los Angeles",
    "minhen" to "München", "keln" to "Köln", "cirih" to "Zürich", "banjaluka" to "Banja Luka", "hjuston" to "Houston", "dablin" to "Dublin",
)
