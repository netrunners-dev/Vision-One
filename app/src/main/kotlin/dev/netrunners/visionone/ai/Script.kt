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

private fun String.neighbour(i: Int): Char? = getOrNull(i + 1)?.takeIf { it.isLetter() } ?: getOrNull(i - 1)?.takeIf { it.isLetter() }
