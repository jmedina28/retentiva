/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/. */

package retentiva.course

/*
 * A text without what does not change what it says: capital letters, accents and punctuation. What does change it, such
 * as the sign of an operation, stays.
 *
 * Permanent identifiers come from here, and they must be the same on every device and with every version of the system.
 * That is why the accents come from a table of our own, and why the platform only provides the lowercase of alphabets
 * that have been stable for many years.
 */

/** The words of a text, in lowercase and without accents or punctuation. Each symbol is a word of its own. */
internal fun words(original: String): List<String> = buildList {
    val text = prepared(original)
    val word = StringBuilder()
    fun endWord() {
        if (word.isNotEmpty()) add(word.toString())
        word.clear()
    }
    for (n in text.indices) {
        val character = text[n]
        when {
            character in LOOSE_ACCENTS -> joinAccent(word, character)
            character in NOT_WRITTEN || isInsideAbbreviation(text, n) || isInsideNumber(text, n) -> Unit
            character in PUNCTUATION || character.isWhitespace() || character <= ' ' -> endWord()
            character in DASHES -> { endWord(); if (isMinus(text, n)) add("-") }
            character == '*' -> { endWord(); if (isTimes(text, n)) add("*") }
            isSymbol(character) -> { endWord(); add(character.toString()) }
            else -> for (letter in character.toLowercase()) {
                if (letter !in LOOSE_ACCENTS) word.append(WITHOUT_ACCENT[letter] ?: letter)
            }
        }
    }
    endWord()
}

/** The text without what nobody sees, and with a single way of writing what can be written in several. */
private fun prepared(text: String): String {
    if (text.all { it in ' '..'~' }) return text
    val result = StringBuilder(text.length)
    var n = 0
    while (n < text.length) {
        val character = text[n]
        val low = text.getOrNull(n + 1)?.takeIf { character.isHighSurrogate() && it.isLowSurrogate() }
        val crossed = if (character == LONG_STROKE) CROSSED_SIGNS[result.lastOrNull()] else null
        when {
            isInvisible(character, low) -> Unit
            crossed != null -> result[result.lastIndex] = crossed
            character in WIDE -> result.append(character - 0xFEE0)
            else -> { result.append(character); low?.let(result::append) }
        }
        n += if (low == null) 1 else 2
    }
    return result.toString()
}

/** Some characters take two places. The second one is [low]. */
internal fun isInvisible(character: Char, low: Char?): Boolean {
    val code = if (low == null) character.code else 0x10000 + (character.code - 0xD800) * 0x400 + (low.code - 0xDC00)
    return code !in 0xAE..0x34E && code !in 0x20..0x7E && INVISIBLE.any { code in it }
}

/** `？` and `Ａ` are the wide versions of `?` and `A`, used with Chinese and Japanese. */
internal val WIDE = '\uFF01'..'\uFF5E'

/** The one that turns `=` into `≠`. */
internal const val LONG_STROKE = '\u0338'

/** Only for alphabets whose capital letters were in every version of Unicode that is still in use. */
internal fun Char.toLowercase(): String =
    if (this < '\u0590' || this in '\u1E00'..'\u1FFF') lowercase() else toString()

/** An accent that comes after its letter is dropped, unless the two of them are another letter, like `й`. */
private fun joinAccent(word: StringBuilder, accent: Char) {
    val letter = word.lastOrNull() ?: return
    LETTERS_IN_TWO_PIECES["$letter$accent"]?.let { word[word.lastIndex] = it }
}

/** The period of `U.S.`, `e.g.` and `1.º`, which are the same word as `US`, `eg` and `1º`. */
internal fun isInsideAbbreviation(text: String, n: Int): Boolean {
    if (text[n] != '.') return false
    val (before, after) = text.getOrNull(n - 1) to text.getOrNull(n + 1)
    return before != null && !isBoundary(before) && after != null && !isBoundary(after) && !after.isDigit
}

/** The comma of `1,000`, which is the same number as `1000`. In other languages it is a period or a space. */
private fun isInsideNumber(text: String, n: Int): Boolean {
    if (text[n] !in THOUSANDS_SEPARATORS || !text.getOrNull(n - 1).isDigit || !text.getOrNull(n + 1).isDigit) {
        return false
    }
    // The whole number, from the first digit to the last one. In `10 100 1000` there are three, not one.
    val (first, last) = endOfNumber(text, n, step = -1) to endOfNumber(text, n, step = 1)
    if (first == null || last == null) return false
    val groups = text.substring(first, last + 1).split(text[n])
    // `0.125` has decimals.
    return groups.first().length in 1..3 && groups.first().first() != '0' && groups.drop(1).all { it.length == 3 }
}

/** The last digit in one direction, passing over the separator at [n]. `null` if it is too far to be a number. */
private fun endOfNumber(text: String, n: Int, step: Int): Int? {
    var end = n
    while (true) {
        val next = text.getOrNull(end + step)
        val goesOn = next.isDigit || next == text[n] && text.getOrNull(end + 2 * step).isDigit
        if (!goesOn) return end
        end += step
        if (end == n + step * LONGEST_NUMBER) return null
    }
}

/** A dash is a minus sign only if it touches the number that follows, and nothing that comes before. */
internal fun isMinus(text: String, n: Int): Boolean {
    val before = text.getOrNull(n - 1)
    val isFree = before == null || isBoundary(before) && before !in DASHES && before !in CLOSING
    return isFree && text.getOrNull(n + 1).isDigit
}

/** The asterisk of `2*3` or `2 * 3`. Those of bold and italic type touch the text on one side only, or punctuation. */
internal fun isTimes(text: String, n: Int): Boolean {
    val left = text.getOrNull(n - 1) ?: return false
    val right = text.getOrNull(n + 1) ?: return false
    if (left.isWhitespace() || right.isWhitespace()) return left.isWhitespace() && right.isWhitespace()
    return (!isBoundary(left) || left in ")]") && (!isBoundary(right) || right in "([" || right in DASHES)
}

internal val Char?.isDigit: Boolean get() = this != null && this in '0'..'9'

private fun isBoundary(character: Char): Boolean =
    character.isWhitespace() || character in PUNCTUATION || character in DASHES || character == '*' ||
        isSymbol(character)

/** Signs that say something: with another one, the question would be another question. */
internal fun isSymbol(character: Char): Boolean = when (character) {
    in "+/=<>%&#@$^~|\\" -> true
    in '\u00A1'..'\u00BF' -> character !in "ªº²³¹¼½¾µ"
    '×', '÷' -> true
    // Currencies, arrows, mathematical and technical signs.
    in '\u20A0'..'\u20CF', in '\u2190'..'\u23FF', in '\u2030'..'\u2031', '\u2044' -> true
    else -> false
}

/** Apostrophes, and accents that stand on their own. They go away without splitting the word: `it's` is `its`. */
internal val NOT_WRITTEN: Set<Char> = (
    "'`\u2018\u2019\u00A8\u00AF\u00B4\u00B8\u02D8\u02D9\u02DA\u02DB\u02DC\u02DD" +
        // What stands for a letter in a transliteration, such as the one of `Qurʾān`.
        "\u02B9\u02BA\u02BB\u02BC\u02BD\u02BE\u02BF" +
        // Greek.
        "\u0374\u0384\u0385\u1FBD\u1FBF\u1FC0\u1FC1\u1FCD\u1FCE\u1FCF\u1FDD\u1FDE\u1FDF\u1FED\u1FEE\u1FEF\u1FFD\u1FFE"
    ).toSet()

/** What separates words or decorates them, in the scripts that have signs of their own. */
internal val PUNCTUATION: Set<Char> = (
    ".,;:!?\"()[]{}_¡¿«»·…" + "\u201A\u201B\u201C\u201D\u201E\u201F\u2039\u203A\u2022\u2032\u2033" +
        // Greek, Armenian, Hebrew, Arabic and Indian scripts.
        "\u037E\u0387\u0589\u055B\u055C\u055D\u055E\u05BE\u05C3\u060C\u061B\u061F\u06D4\u0964\u0965" +
        // Chinese and Japanese, and the angle brackets that some programs change for theirs.
        "\u2329\u232A" +
        "\u3001\u3002\u3003\u3008\u3009\u300A\u300B\u300C\u300D\u300E\u300F\u3010\u3011\u3014\u3015\u301C\u30FB" +
        "\uFF61\uFF62\uFF63\uFF64\uFF65" +
        // Spaces and line breaks.
        "\u0085\u00A0\u2028\u2029\u2800\u3000"
    ).toSet()

internal const val DASHES = "-\u2010\u2011\u2012\u2013\u2014\u2015\u2212"

/** After these, a dash is not the sign of the number that follows: `(1914)-1918`. */
private const val CLOSING = ")]}%\u201D»"

/** A comma, a period, and the spaces that are used between thousands. */
private const val THOUSANDS_SEPARATORS = ",. \u00A0\u2009\u202F"

/** In characters, on each side of a separator. */
private const val LONGEST_NUMBER = 40

/** Accents that follow their letter instead of being part of it, as some programs write them. */
internal val LOOSE_ACCENTS = '\u0300'..'\u036F'

internal val WITHOUT_ACCENT: Map<Char, Char> =
    LETTERS_WITH_ACCENTS.flatMap { letters -> letters.drop(1).map { it to letters.first() } }.toMap()

/**
 * What can be compared to know whether two texts have anything in common: their words or, in the scripts that do not
 * separate them, such as Chinese or Thai, their characters.
 */
internal fun pieces(text: String): List<String> = words(text).flatMap { word ->
    if (word.any(::isWithoutSpaces)) word.map { it.toString() } else listOf(word)
}

internal fun isWithoutSpaces(character: Char): Boolean = when (character) {
    // Thai, Lao, Burmese and Khmer.
    in '\u0E00'..'\u0EFF', in '\u1000'..'\u109F', in '\u1780'..'\u17FF' -> true
    // Chinese, Japanese and Korean, which does have spaces, but glues to each word what goes with it.
    in '\u2E80'..'\u9FFF', in '\uAC00'..'\uD7FF', in '\uF900'..'\uFAFF' -> true
    else -> character.isSurrogate()
}

/**
 * An identifier taken from a text: the same text always gives the same one, on any device. It is readable and, if the
 * text is long, it ends in a checksum of all of it. It is empty if the text has nothing but punctuation.
 */
internal fun identifierFrom(text: String): String {
    val all = words(text)
    val whole = all.joinToString("-")
    if (whole.length <= LONGEST_IDENTIFIER) return whole
    val start = StringBuilder()
    for (word in all) {
        if (start.length + 1 + word.length > LONGEST_IDENTIFIER) break
        if (start.isNotEmpty()) start.append('-')
        start.append(word)
    }
    if (start.isEmpty()) {
        start.append(whole, 0, LONGEST_IDENTIFIER)
        // Some characters take two places, and half of one cannot be written.
        if (start.last().isHighSurrogate()) start.setLength(start.length - 1)
    }
    return "$start-${checksum(whole)}"
}

private const val LONGEST_IDENTIFIER = 48

/** 32-bit FNV-1a. It protects from nothing: it only tells apart two long texts that start the same. */
private fun checksum(text: String): String {
    var sum = 0x811C9DC5.toInt()
    for (character in text) sum = (sum xor character.code) * 0x01000193
    return sum.toUInt().toString(16).padStart(8, '0')
}
