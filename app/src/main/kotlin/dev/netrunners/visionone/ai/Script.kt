package dev.netrunners.visionone.ai

import java.text.Normalizer

private val LATIN = mapOf(
    'А' to "A", 'Б' to "B", 'В' to "V", 'Г' to "G", 'Д' to "D", 'Ђ' to "Đ", 'Е' to "E", 'Ж' to "Ž", 'З' to "Z", 'И' to "I",
    'Ј' to "J", 'К' to "K", 'Л' to "L", 'Љ' to "Lj", 'М' to "M", 'Н' to "N", 'Њ' to "Nj", 'О' to "O", 'П' to "P", 'Р' to "R",
    'С' to "S", 'Т' to "T", 'Ћ' to "Ć", 'У' to "U", 'Ф' to "F", 'Х' to "H", 'Ц' to "C", 'Ч' to "Č", 'Џ' to "Dž", 'Ш' to "Š",
)

private val CYRILLIC = LATIN.entries.associate { (cyrillic, latin) -> latin.uppercase() to cyrillic }

/** Serbian Cyrillic to Latin. Other text stays as it is. */
fun String.toLatin(): String = buildString {
    for ((i, c) in this@toLatin.withIndex()) {
        val latin = LATIN[c.uppercaseChar()]
        when {
            latin == null -> append(c)
            c.isLowerCase() -> append(latin.lowercase())
            // "ЉУБАВ" becomes "LJUBAV", but "Љубав" becomes "Ljubav".
            latin.length > 1 && neighbour(i)?.isUpperCase() == true -> append(latin.uppercase())
            else -> append(latin)
        }
    }
}

/** Serbian Latin to Cyrillic. "nj", "lj" and "dž" always become one letter, which is right for nearly all words. */
fun String.toCyrillic(): String = buildString {
    val text = Normalizer.normalize(this@toCyrillic, Normalizer.Form.NFC)
    var i = 0
    while (i < text.length) {
        val pair = if (i + 1 < text.length) CYRILLIC[text.substring(i, i + 2).uppercase()] else null
        val letter = pair ?: CYRILLIC[text[i].uppercase()]
        append(if (letter == null) text[i] else if (text[i].isLowerCase()) letter.lowercaseChar() else letter)
        i += if (pair != null) 2 else 1
    }
}

/**
 * Serbian for the translator, which only knows it in Cyrillic. Foreign names stay in Latin letters: from "Блиндинг Лигхтс"
 * the song Blinding Lights came back as "Blinging Lights".
 */
fun String.forTranslation(): String = NAME_OR_WORD.replace(this) { match ->
    // The capital letter of the first word in a sentence says nothing.
    val opens = take(match.range.first).trimEnd().let { it.isEmpty() || it.last() in ".!?…" }
    val first = match.value.substringBefore(' ')
    val before = if (opens && !first.isForeign()) first else ""
    val rest = match.value.drop(before.length)
    before.toCyrillic() + if (rest.isForeign()) rest else rest.toCyrillic()
}

/**
 * The translator writes names that it does not know letter by letter, so The Weeknd becomes "Тхе Веекнд". They get their
 * spelling back from the [english] sentence, with the Serbian ending that they may have now.
 */
fun String.withNamesFrom(english: String): String {
    val names = NAME.findAll(english).map { it.value }.filter { it.lowercase() !in SERBIAN_NAMES }.associateBy { it.rewritten() }
        .filter { (rewritten, name) -> rewritten.length > 3 && !rewritten.equals(name, ignoreCase = true) }
    if (names.isEmpty()) return this
    return NAME.replace(this) { match ->
        val latin = match.value.toLatin()
        val rewritten = names.keys.filter { latin.startsWith(it, ignoreCase = true) && latin.length - it.length <= 3 }.maxByOrNull { it.length }
        if (rewritten == null) match.value else names.getValue(rewritten) + latin.drop(rewritten.length)
    }
}

private fun String.isForeign() = FOREIGN.containsMatchIn(lowercase()) && none { it.lowercaseChar() in "čćđšž" }
private fun String.rewritten() = lowercase().replace("w", "v").replace("y", "i").replace("q", "k").replace("x", "ks")

private val NAME = Regex("(?<!\\p{L})\\p{Lu}\\p{L}+")
private val NAME_OR_WORD = Regex("(?<!\\p{L})\\p{Lu}\\p{L}*(?: \\p{Lu}\\p{L}*)*|\\p{L}+")

/** Letters and pairs of letters that Serbian words do not have. */
private val FOREIGN = Regex("[wxyq]|th|gh|ph|ck|ee|oo|ll|mm|ss|tt|ff|pp|rr")

/** Their Serbian form looks as if it was only written letter by letter. */
private val SERBIAN_NAMES = setOf("tokyo", "texas", "krakow", "wuhan", "luxor", "zimbabwe", "malawi", "july")

private fun String.neighbour(i: Int): Char? = getOrNull(i + 1)?.takeIf { it.isLetter() } ?: getOrNull(i - 1)?.takeIf { it.isLetter() }
