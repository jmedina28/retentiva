/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/. */

package retentiva.course

/**
 * A number with the separators with which it was written. In some languages `1.000` is a thousand, and in others it is
 * one. The two readings are kept, and what decides is the sign that goes before the decimals.
 */
@CourseInternal
class WrittenNumber private constructor(
    /** The only comma or period that it has, or `null` if it has none or several. */
    private val sign: Char?,
    private val whole: String?,
    private val withDecimals: String?,
    /** How many zeros end its decimals, in that second reading. */
    private val zeros: Int,
    /** The sign that goes before the decimals where this was written, if it shows. */
    internal val decimalSign: Char?,
    /** Whether it could not be anything else. `3.1` can also be a chapter and its section. */
    internal val isCertain: Boolean,
) {
    /** Whether it can be a thousand or one, as `1.000`. */
    internal val isAmbiguous: Boolean get() = whole != null && withDecimals != null

    /** Whether its comma or period is read as the one before the decimals. */
    internal fun hasDecimalsAfter(decimalSign: Char): Boolean = sign == decimalSign

    /** Whether, read with decimals, the last of them is a zero, as in `2.500`. */
    internal val endsInZero: Boolean get() = zeros > 0

    /** With its zeros, 5.10 is not 5.1. They matter in what is not a quantity, such as the number of a section. */
    private fun decimalsWith(areZerosKept: Boolean): String =
        if (areZerosKept && zeros > 0) "$withDecimals and $zeros zeros" else withDecimals!!

    /**
     * What it has in common with every way of writing the same number. If it can be read in two ways, [decimalSign] is
     * asked. If nobody knows it, both readings have to be the same: `1.000` is `1.000`, but neither 1000 nor 1.
     */
    fun key(areZerosKept: Boolean, decimalSign: () -> Char?): String {
        if (withDecimals == null) return whole!!
        val decimals = decimalsWith(areZerosKept)
        if (whole == null) return decimals
        // Always written in the same way, if this is the sign that goes before the decimals.
        fun valueWith(known: Char) = if (sign == known) decimals else whole
        return decimalSign()?.let(::valueWith) ?: SIGNS.map(::valueWith).joinToString("|")
    }

    internal companion object {
        private const val SIGNS = ".,"

        /** The number that these [groups] of digits are with these [separators] between them, or `null` if none. */
        fun of(groups: List<String>, separators: String): WrittenNumber? {
            val signs = separators.filter { it in SIGNS }
            val isGrouped = separators.isNotEmpty() && separators.all { it == separators[0] } && isInGroups(groups)
            val whole = if (separators.isEmpty() || isGrouped) plain(groups.joinToString("")) else null
            // Of several different signs, only the last one can go before the decimals, and it is there once.
            val last = separators.lastOrNull()?.takeIf { it in SIGNS && separators.count { one -> one == it } == 1 }
            val before = separators.dropLast(1)
            val hasDecimals = last != null &&
                (before.isEmpty() || before.all { it == before[0] } && isInGroups(groups.dropLast(1)))
            val withDecimals = if (hasDecimals) plain(groups.dropLast(1).joinToString(""), groups.last()) else null
            if (whole == null && withDecimals == null) return null
            val decimalSign = when {
                whole != null && withDecimals != null -> null
                withDecimals != null -> last
                signs.isNotEmpty() -> SIGNS.first { it != signs[0] }
                else -> null
            }
            val zeros = if (hasDecimals) groups.last().run { length - trimEnd('0').length } else 0
            val isCertain = separators.length > 1
            return WrittenNumber(signs.singleOrNull(), whole, withDecimals, zeros, decimalSign, isCertain)
        }

        /** Three by three from the right, as in `1.234.567`, or by two after the first three, as in `12,34,567`. */
        private fun isInGroups(groups: List<String>): Boolean {
            val first = groups.first()
            if (groups.size == 1) return first.isNotEmpty()
            if (first.isEmpty() || first.length > 3 || first[0] == '0' || groups.last().length != 3) return false
            val middle = groups.subList(1, groups.size - 1)
            return middle.all { it.length == 3 } || first.length <= 2 && middle.all { it.length == 2 }
        }

        /** Without the zeros that say nothing. */
        private fun plain(whole: String, decimals: String = ""): String {
            val start = whole.trimStart('0').ifEmpty { "0" }
            val end = decimals.trimEnd('0')
            return if (end.isEmpty()) start else "$start.$end"
        }
    }
}

/** The digits that start at a place of a text, with what separates them. */
internal class DigitRun(val groups: List<String>, val separators: String, val end: Int) {
    val number: WrittenNumber? get() = WrittenNumber.of(groups, separators)

    companion object {
        private const val SEPARATORS = ".,' \u00A0\u2009\u202F"

        /** Between two groups there is a single separator. All the spaces are the same one. */
        fun at(text: CharSequence, start: Int): DigitRun {
            val groups = mutableListOf<String>()
            val separators = StringBuilder()
            var n = start
            while (true) {
                val from = n
                while (n < text.length && text[n].isDigit) n++
                groups += text.substring(from, n)
                val goesOn = n + 1 < text.length && text[n] in SEPARATORS && text[n + 1].isDigit
                if (!goesOn) return DigitRun(groups, separators.toString(), n)
                separators.append(if (text[n] in ".,'") text[n] else ' ')
                n++
            }
        }
    }
}

/**
 * The sign that goes before the decimals in some texts: a comma, a period, or `null` if they do not show it or do not
 * agree. No language is asked. In `Article 9.3` or in `at 10.30` it is not a number with decimals, so they count only
 * if [areQuantities] and there is nothing better.
 */
internal fun decimalSignIn(texts: Sequence<String>, areQuantities: Boolean = false): Char? {
    val certain = mutableSetOf<Char>()
    val likely = mutableSetOf<Char>()
    for (text in texts) {
        var n = 0
        while (n < text.length) {
            if (!text[n].isDigit) { n++; continue }
            val run = DigitRun.at(text, n)
            val number = run.number
            number?.decimalSign?.let { sign ->
                val isCertain = number.isCertain || isMeasured(text, n, run.end)
                (if (isCertain) certain else likely) += sign
            }
            n = run.end
        }
    }
    return if (certain.isNotEmpty() || !areQuantities) certain.singleOrNull() else likely.singleOrNull()
}

/** Whether a number is a percentage or a price. */
private fun isMeasured(text: String, from: Int, to: Int): Boolean {
    val after = text.getOrNull(if (text.getOrNull(to)?.isWhitespace() == true) to + 1 else to)
    return after == '%' || isCurrency(after) || isCurrency(text.getOrNull(from - 1))
}

internal fun isCurrency(character: Char?): Boolean =
    character != null && (character in "$¢£¤¥" || character in '\u20A0'..'\u20CF')

/** The languages whose numbers are written in the same way everywhere, or almost, by the sign before the decimals. */
private val DECIMAL_SIGNS = mapOf(
    '.' to "en he hi ja ko th ur zh bn ta te mr gu kn ml pa ne si fil",
    ',' to "az be bg bs ca cs da de el et eu fi fr gl hr hu hy id is it ka kk lt lv mk nb nl nn no pl pt ro ru sk sl " +
        "sq sr sv tr uk vi",
)

/** In these countries it is not as in the rest: Switzerland, Liechtenstein and South Africa. */
private val OTHER_COUNTRIES = setOf("ch", "li", "za")

/**
 * The sign that goes before the decimals in a language such as `en` or `en-GB`, or `null` if it depends on the country,
 * as in Spanish or in Arabic.
 */
internal fun usualDecimalSign(language: String): Char? {
    val parts = language.lowercase().split('-', '_')
    if (parts.any { it in OTHER_COUNTRIES }) return null
    return DECIMAL_SIGNS.entries.firstOrNull { parts[0] in it.value.split(' ') }?.key
}

/** How a course writes its numbers. It is looked at only once, and only if some number can be read in two ways. */
@CourseInternal
class CourseWritings(private val course: Course) {
    /**
     * The sign that goes before the decimals in its language or, if that one does not say it, in its texts. A single
     * quotation in another language would otherwise change how all its numbers are read.
     */
    val ownDecimalSign: Char? by lazy(LazyThreadSafetyMode.NONE) { signOfLanguage ?: signOfTexts }

    /** The language is that of the explanations, and the answers can be in the one that the course teaches. */
    internal val signOfLanguage: Char? by lazy(LazyThreadSafetyMode.NONE) {
        val sign = course.language?.let(::usualDecimalSign)
        val taught = course.teaches
        sign.takeIf { taught == null || usualDecimalSign(taught) == sign }
    }

    internal val signOfTexts: Char? by lazy(LazyThreadSafetyMode.NONE) { decimalSignIn(textsOf(course)) }

    /** The same in the answers that an exercise accepts, and whether what they say is how much. */
    fun decimalSignIn(answers: List<String>, areQuantities: Boolean): Char? =
        decimalSignIn(answers.asSequence(), areQuantities)

    private fun textsOf(course: Course): Sequence<String> = sequence {
        for (reading in course.readings.orEmpty()) for (passage in reading.passages) yield(passage.text)
        for (exercise in course.exercises) {
            yield(exercise.prompt)
            exercise.context?.let { yield(it) }
            exercise.explanation?.let { yield(it) }
            yieldAll(textsOf(exercise.task))
        }
    }

    private fun textsOf(task: Task): List<String> = when (task) {
        is Task.TrueFalse -> listOf(task.statement)
        is Task.GapFill -> task.gaps.flatten() + task.text
        is Task.QuestionSet -> task.questions.flatMap { textsOf(it.task) + it.prompt }
        else -> task.answers()
    }
}
