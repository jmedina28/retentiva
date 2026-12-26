/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/. */

package retentiva.course

/*
 * The characters with which people write the same thing, and those that programs change for one another. `Accents.kt`
 * has the tables that come from Unicode, and this file, the ones that were chosen.
 */

/** The accents of a letter can come in any order. */
internal fun withSortedAccents(word: CharSequence): String {
    if (word.none(::isAccent)) return word.toString()
    val sorted = StringBuilder(word.length)
    var n = 0
    while (n < word.length) {
        val from = n
        while (n < word.length && isAccent(word[n])) n++
        if (n > from) for (accent in word.subSequence(from, n).toList().sorted()) sorted.append(accent)
        else sorted.append(word[n++])
    }
    return sorted.toString()
}

/** Not Korean, which has spaces, although a single character of it says as much as a word. */
internal fun isWrittenWithoutSpaces(character: Char) =
    character >= '\u0E00' && !character.isSurrogate() && isWithoutSpaces(character)

internal val Char?.isPlusOrMinus: Boolean get() = this != null && this in "+-\u2212"

/** From zero to nine. */
internal const val RAISED_DIGITS = "\u2070\u00B9\u00B2\u00B3\u2074\u2075\u2076\u2077\u2078\u2079"
internal const val RAISED_SIGNS = "\u207A\u207B"

internal fun isRaised(character: Char) = character in RAISED_DIGITS || character in RAISED_SIGNS

/** What can follow the base of a power: `^`, or something raised. */
internal fun isExponent(character: Char?) =
    character != null && (character == '^' || isRaised(character) || character in RAISED_LETTERS)

internal fun isPartOfWord(character: Char?) =
    character != null && character !in " '*" && character !in PUNCTUATION && character !in DASHES &&
        !isSymbol(character)

/** Whether the text is cut in the middle of a word at a place. With no spaces between the words, nobody knows. */
private fun isInsideWord(text: String, place: Int): Boolean {
    val (before, after) = text.getOrNull(place - 1) to text.getOrNull(place)
    return isPartOfWord(before) && isPartOfWord(after) && !isWrittenWithoutSpaces(before!!) &&
        !isWrittenWithoutSpaces(after!!)
}

/** Where some words are in a text, one place after another. `an` is not in `and`, and nothing is nowhere. */
@CourseInternal
fun placesOf(words: String, text: String): Sequence<IntRange> =
    generateSequence(if (words == "") -1 else text.indexOf(words)) { text.indexOf(words, it + 1) }.takeWhile { it >= 0 }
        .filter { !isInsideWord(text, it) && !isInsideWord(text, it + words.length) }
        .map { it until it + words.length }

/** It only makes an Arabic word longer. */
internal const val STRETCH = '\u0640'

/** Characters that are several, for a program that shows them together. Nobody types them. */
internal val IN_SEVERAL: Map<Char, String> = mapOf(
    'ﬀ' to "ff", 'ﬁ' to "fi", 'ﬂ' to "fl", 'ﬃ' to "ffi", 'ﬄ' to "ffl", 'ﬅ' to "st", 'ﬆ' to "st",
    'ŀ' to "l\u00B7", 'Ŀ' to "l\u00B7", '\u0E33' to "\u0E4D\u0E32", '\u0EB3' to "\u0ECD\u0EB2",
    '℃' to "°c", '℉' to "°f",
)

internal val FRACTIONS: Map<Char, String> = mapOf(
    '¼' to "1/4", '½' to "1/2", '¾' to "3/4", '⅓' to "1/3", '⅔' to "2/3", '⅕' to "1/5", '⅖' to "2/5", '⅗' to "3/5",
    '⅘' to "4/5", '⅙' to "1/6", '⅚' to "5/6", '⅛' to "1/8", '⅜' to "3/8", '⅝' to "5/8", '⅞' to "7/8",
)

/** What is typed instead of a character that keyboards do not have. */
internal val TYPED: Map<Char, String> = FRACTIONS + mapOf(
    '≥' to ">=", '≤' to "<=", '⩾' to ">=", '⩽' to "<=", '→' to "->", '⇒' to "=>", '÷' to "/", '⋅' to "×",
    '↔' to "<->", 'ᵒ' to "°", '\u2033' to "''", '♯' to "#", '♭' to "b",
)

/** A Roman numeral in small letters. The long ending goes first: JavaScript does not go back for it. */
@CourseInternal
val ROMAN_NUMERAL: Regex = Regex("m{0,3}(cm|cd|d?c{0,3})(xc|xl|l?x{0,3})(ix|iv|v?i{0,3})(e\u0300?me|e|th)?")

/** The letters of a Cyrillic keyboard that look like those of a Roman numeral. */
private val AS_IN_LATIN = mapOf('х' to 'x', 'і' to 'i', 'с' to 'c', 'м' to 'm')

/** `ХХ` typed with those is `XX`. A letter on its own can be a word, as the Russian `с`, so it stays. */
internal fun inLatinIfNumeral(word: String): String {
    if (word.length < 2 || word.none { it in AS_IN_LATIN }) return word
    val latin = word.map { AS_IN_LATIN[it] ?: it }.joinToString("")
    return if (ROMAN_NUMERAL.matches(latin)) latin else word
}

internal val RAISED_LETTERS: Map<Char, Char> = "ᵃᵇᶜᵈᵉᶠᵍʰⁱʲᵏˡᵐⁿᵖʳˢᵗᵘᵛʷˣʸᶻ".zip("abcdefghijklmnprstuvwxyz").toMap()

/** What goes on a letter: accents and, in Hebrew and Arabic, the vowels, which are seldom written. */
internal fun isAccent(character: Char): Boolean =
    character in LOOSE_ACCENTS || character in '\u0591'..'\u06ED' && VOWELS.any { character in it }

internal val VOWELS = listOf(
    // Hebrew.
    '\u0591'..'\u05BD', '\u05BF'..'\u05BF', '\u05C1'..'\u05C2', '\u05C4'..'\u05C5', '\u05C7'..'\u05C7',
    // Arabic.
    '\u0610'..'\u061A', '\u064B'..'\u065F', '\u0670'..'\u0670', '\u06D6'..'\u06DC', '\u06DF'..'\u06E4',
    '\u06E7'..'\u06E8', '\u06EA'..'\u06ED',
)

/** What each letter that can be written in several pieces is made of. */
internal val IN_PIECES: Map<Char, String> =
    WRITTEN_IN_PIECES.flatMap { (accents, letters) -> letters.chunked(2).map { it[0] to it[1] + accents } }.toMap()

/** A letter and its accents in a single character, if there is one. */
@CourseInternal
fun composed(letter: String): String = if (letter.length < 2) letter else IN_ONE_PIECE[letter] ?: letter

internal val IN_ONE_PIECE: Map<String, String> by lazy {
    // Of two characters that look the same, the first one is the usual one.
    buildMap { for ((letter, pieces) in IN_PIECES) if (pieces !in this) put(pieces, letter.toString()) }
}

/** Characters that look the same, or that programs change for one another without asking. */
internal val SAME_AS: Map<Char, Char> = buildMap {
    fun same(character: Char, others: String) = others.forEach { put(it, character) }
    same('-', "\u2010\u2011\u2012\u2013\u2212\u05BE")
    same('\'', "\u2018\u2019\u00B4\u02B9\u02BB\u02BC\u02BD\u2032\u05F3")
    same('"', "\u201C\u201D\u201E\u201F\u2033\u05F4")
    // Each keyboard has one of them, and it is used for both things: `20 °C` and `n.º 5`.
    same('°', "\u00BA\u02DA")
    // Those of Arabic numbers.
    same(',', "\u066B")
    same('.', "\u066C")
    same('%', "\u066A")
    same('s', "\u017F")
    // The other shapes of some Greek letters. The first one is only for the end of a word.
    same('σ', "\u03C2")
    same('μ', "\u00B5")
    same('β', "\u03D0")
    same('θ', "\u03D1")
    same('φ', "\u03D5")
    same('π', "\u03D6")
    same('κ', "\u03F0")
    same('ρ', "\u03F1")
    same('ε', "\u03F5")
}

/** Some are not spaces for every platform. */
internal fun isSpace(character: Char) = character <= ' ' || character.isWhitespace() || character in "\u0085\u2800"

/** The digits of a formula, such as those of `H₂O`, and those of other scripts, from the zero of each one. */
internal const val ZEROS = "\u2080\u0660\u06F0\u0966\u09E6\u0A66\u0AE6\u0B66\u0BE6\u0C66\u0CE6\u0D66" +
    "\u0E50\u0ED0\u0F20\u1040\u17E0\u1810"

/** `３` and `٣` are 3, and `Ａ` is `A`. */
internal fun withCommonDigits(character: Char): Char {
    if (character in WIDE) return character - 0xFEE0
    if (character < '\u0660') return character
    val zero = ZEROS.firstOrNull { character - it in 0..9 } ?: return character
    return '0' + (character - zero)
}

internal val KOREAN_SYLLABLES = '\uAC00'..'\uD7A3'
internal val KOREAN_LETTERS = '\u1100'..'\u11FF'

/** A syllable is made of two or three letters, and some programs write them one by one. */
internal fun koreanLetters(syllable: Char): String {
    val n = syllable - KOREAN_SYLLABLES.first
    val end = n % 28
    return "${'\u1100' + n / 588}${'\u1161' + n % 588 / 28}${if (end == 0) "" else ('\u11A7' + end).toString()}"
}
