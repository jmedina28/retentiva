/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/. */

package retentiva.grading

import retentiva.course.Joint
import retentiva.course.Piece
import retentiva.course.PieceKind
import retentiva.course.ROMAN_NUMERAL
import retentiva.course.WrittenText

/*
 * What a learner wrote, next to an accepted answer. They are compared word by word, and each word can have one slip:
 * its accents, a letter, or the hyphen or the apostrophe that joins it to the next one. A word too many or too few, or
 * a digit that is not the same, is never a slip.
 */

/** Some pieces of what was written, and those of the accepted answer that go with them. */
internal class WordPair(
    val ones: List<Piece>,
    val others: List<Piece>,
    val kinds: Set<SlipKind>,
) {
    /** No word has so many hyphens, and joining them one by one would take forever. */
    val isTooLong: Boolean get() = ones.size + others.size > 2 * MOST_JOINED

    /** The two together, because what joins them is not the same in both texts. */
    fun joinedTo(next: WordPair) =
        WordPair(ones + next.ones, others + next.others, kinds + next.kinds + SlipKind.HYPHEN)
}

/**
 * The pairs of two texts, or `null` if there is something in them that is not a slip. Each text can be read in several
 * ways, and it is enough that one of them goes with one of the other's.
 */
internal fun pairsOf(
    written: List<List<Piece>>, accepted: List<List<Piece>>, decimalSign: () -> Char?,
): List<WordPair>? = written.firstNotNullOfOrNull { ones ->
    accepted.firstNotNullOfOrNull { others -> pairsBetween(ones, others, decimalSign) }
}

private fun pairsBetween(ones: List<Piece>, others: List<Piece>, decimalSign: () -> Char?): List<WordPair>? {
    val pairs = mutableListOf<WordPair>()
    var n = 0
    var m = 0
    while (n < ones.size && m < others.size) {
        val next = pairAt(ones, n, others, m, decimalSign) ?: return null
        val isJoinedTheSame = pairs.isEmpty() || ones[n].joint == others[m].joint
        if (isJoinedTheSame) pairs += next
        else {
            if (!canChangeJoint(ones, n, others, m) || pairs.last().isTooLong) return null
            pairs += pairs.removeAt(pairs.lastIndex).joinedTo(next)
        }
        n += next.ones.size
        m += next.others.size
    }
    if (pairs.isEmpty()) return null
    // One of the two can end in an apostrophe or in a hyphen, with nothing behind it.
    val (rest, otherRest) = ones.drop(n) to others.drop(m)
    if (rest.isEmpty() && otherRest.isEmpty()) return pairs
    if ((rest + otherRest).singleOrNull()?.text != "") return null
    val last = pairs.removeAt(pairs.lastIndex)
    return pairs + last.joinedTo(WordPair(rest, otherRest, emptySet()))
}

/** What goes together from these two places on, or `null` if they are two different things. */
private fun pairAt(
    ones: List<Piece>, n: Int, others: List<Piece>, m: Int, decimalSign: () -> Char?,
): WordPair? {
    val (one, other) = ones[n] to others[m]
    if (one.kind != PieceKind.WORD || other.kind != PieceKind.WORD) {
        return if (one.isSameAs(other, decimalSign)) WordPair(listOf(one), listOf(other), emptySet()) else null
    }
    // `grandmother` is `grand-mother` without its hyphen, and `dont` is `don't` without its apostrophe.
    var (end, otherEnd) = n + 1 to m + 1
    var (text, otherText) = one.plain to other.plain
    while (text.length != otherText.length && end - n + otherEnd - m < MOST_JOINED) {
        if (text.length < otherText.length) text += joined(ones, end++) ?: break
        else otherText += joined(others, otherEnd++) ?: break
    }
    if (text != otherText) {
        val isTypo = isTypo(one, other)
        return if (isTypo) WordPair(listOf(one), listOf(other), setOf(SlipKind.TYPO)) else null
    }
    val own = ones.subList(n, end)
    val expected = others.subList(m, otherEnd)
    // `ab` is not `a-b`, which has two variables.
    val isOneAFormula = hasOperation(ones, n, end) || hasOperation(others, m, otherEnd)
    if (own.size != expected.size && isOneAFormula) return null
    val isAccented = own.joinToString("") { it.text } != expected.joinToString("") { it.text }
    return WordPair(own, expected, buildSet {
        if (isAccented) add(SlipKind.ACCENTS)
        if (own.map { it.plain } != expected.map { it.plain }) add(SlipKind.HYPHEN)
    })
}

/** The text of a word that a hyphen or an apostrophe joins to the one before it. */
private fun joined(pieces: List<Piece>, n: Int): String? =
    pieces.getOrNull(n)?.takeIf { it.kind == PieceKind.WORD && it.joint != Joint.SPACE }?.plain

/** Whether there is a hyphen between two variables, as in `x-y`. In `a-t-il` they are two letters of a longer word. */
private fun isOperation(pieces: List<Piece>, n: Int): Boolean {
    fun isLongAfterHyphen(place: Int, word: Int) =
        pieces.getOrNull(place)?.joint == Joint.HYPHEN && (pieces.getOrNull(word)?.size ?: 0) > 1
    return pieces[n].joint == Joint.HYPHEN && pieces[n - 1].size == 1 && pieces[n].size == 1 &&
        !isLongAfterHyphen(n + 1, n + 1) && !isLongAfterHyphen(n - 1, n - 2)
}

private fun hasOperation(pieces: List<Piece>, from: Int, to: Int) = (from + 1 until to).any { isOperation(pieces, it) }

/** More words than these are not joined by hyphens. */
private const val MOST_JOINED = 12

/**
 * Between two numbers, a hyphen is a range or a sign, and next to a single letter it can be a sign too. `covid 19` is
 * `covid-19`, `t shirt` is `t-shirt` and `b12` is `B-12`, but `x 5` is not `x-5`, and `x y` is not `x-y`.
 */
private fun canChangeJoint(ones: List<Piece>, n: Int, others: List<Piece>, m: Int): Boolean =
    listOf(ones to n, others to m).all { (pieces, place) ->
        val (before, after) = pieces[place - 1] to pieces[place]
        val hasNumber = before.kind == PieceKind.NUMBER || after.kind == PieceKind.NUMBER
        // The author writes `B-12` with a capital letter and `x-5` with a small one, and `N - 1` with spaces.
        val isTogether = others[m].from <= others[m - 1].to + 1
        val isName = isTogether && (others[m - 1].isCapital || others[m].isCapital)
        if (hasNumber) before.size > 1 || after.size > 1 || isName else !isOperation(pieces, place)
    }

/**
 * Whether one word is the other with a single typing error: a letter that is missing, that is not needed or that is
 * another one, or two that changed places. `docs/grading.md` says why the word has to be this long, and why its first
 * letter and its last one have to be right.
 */
internal fun isTypo(one: Piece, other: Piece): Boolean {
    if (one.kind != PieceKind.WORD || other.kind != PieceKind.WORD) return false
    if (one.isWithoutSpaces || other.isWithoutSpaces) return false
    val (written, expected) = one.letters to other.letters
    return minOf(written.size, expected.size) >= SHORTEST_WITH_TYPO && isOneChange(written, expected) &&
        written.first() == expected.first() && written.last() == expected.last() &&
        // XVII and XVIII are two numbers, also with their ordinal ending, and a digit is never forgiven. Two that are
        // one letter apart and end in the same letter have the same ending, so it is not compared.
        !(ROMAN_NUMERAL.matches(one.text) && ROMAN_NUMERAL.matches(other.text))
}

private const val SHORTEST_WITH_TYPO = 5

private fun isOneChange(one: List<String>, other: List<String>): Boolean {
    if (one.size !in other.size - 1..other.size + 1) return false
    var same = 0
    while (same < one.size && same < other.size && one[same] == other[same]) same++
    fun isTheRestSame(from: Int, otherFrom: Int) = one.size - from == other.size - otherFrom &&
        (from until one.size).all { one[it] == other[it - from + otherFrom] }
    val isSwapped = same + 1 < one.size && same + 1 < other.size &&
        one[same] == other[same + 1] && one[same + 1] == other[same]
    return when {
        one.size > other.size -> isTheRestSame(same + 1, same)
        one.size < other.size -> isTheRestSame(same, same + 1)
        else -> isTheRestSame(same + 1, same + 1) || isSwapped && isTheRestSame(same + 2, same + 2)
    }
}

/** A slip as a language plug-in sees it: with the words as they were written. */
internal fun WordPair.slip(written: WrittenText, accepted: WrittenText) = Slip(
    kinds,
    written.text.substring(ones.first().from, ones.last().to),
    accepted.text.substring(others.first().from, others.last().to),
    written.text,
    accepted.text,
)
