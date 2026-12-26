/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/. */

package retentiva.grading

import retentiva.course.Joint
import retentiva.course.Piece
import retentiva.course.ReadAs
import retentiva.course.WrittenText
import retentiva.course.composed

/** What happened with some words. */
enum class DifferenceKind { SAME, ACCENTS, HYPHEN, TYPO, CHANGED, MISSING, EXTRA }

/** Some words that were written, and those that had to be there. One of the two is missing if there is nothing. */
class Difference internal constructor(
    val kind: DifferenceKind,
    val written: Stretch?,
    val expected: Stretch?,
    /** The same, letter by letter. Empty if they are the same, or if there is only one of the two. */
    val letters: List<LetterDifference>,
)

/** A stretch of a text, and where it is. The place [to] is not included. */
class Stretch internal constructor(val text: String, val from: Int, val to: Int)

enum class LetterChange { SAME, ACCENT, CHANGED, MISSING, EXTRA }

/** One letter, in lowercase. [written] is empty if it is missing, and [expected] if it is not needed. */
class LetterDifference internal constructor(val kind: LetterChange, val written: String, val expected: String)

/** How a text differs from the answer that is shown as its solution. */
internal fun differencesOf(
    written: WrittenText, expected: WrittenText, how: ReadAs = ReadAs.WORDS, decimalSign: () -> Char?,
): List<Difference> {
    if (written.isFarLongerThan(expected)) return emptyList()
    // Where only punctuation is asked for, it is what is compared.
    val own = if (how == ReadAs.WORDS && expected.words.isEmpty()) ReadAs.EXACTLY else how
    val pairs = if (own == ReadAs.WORDS) {
        val (ones, others) = written.waysOf(expected) to expected.waysOf(expected)
        pairsOf(ones, others, decimalSign) ?: Alignment(ones[0], others[0], decimalSign).pairs()
    } else Alignment(written.piecesAs(own), expected.piecesAs(own), decimalSign).pairs()
    if (pairs == null) return emptyList()
    return pairs.map { pair ->
        Difference(
            kindOf(pair, decimalSign),
            stretchOf(written, pair.ones),
            stretchOf(expected, pair.others),
            if (isTheSame(pair, decimalSign)) emptyList() else lettersOf(pair.ones, pair.others),
        )
    }
}

private fun stretchOf(text: WrittenText, pieces: List<Piece>): Stretch? {
    if (pieces.isEmpty()) return null
    val (from, to) = pieces.first().from to pieces.last().to
    return Stretch(text.text.substring(from, to), from, to)
}

private fun isTheSame(pair: WordPair, decimalSign: () -> Char?) =
    pair.kinds.isEmpty() && pair.ones.size == 1 && pair.others.size == 1 &&
        pair.ones[0].isSameAs(pair.others[0], decimalSign)

private fun kindOf(pair: WordPair, decimalSign: () -> Char?): DifferenceKind = when {
    pair.others.isEmpty() -> DifferenceKind.EXTRA
    pair.ones.isEmpty() -> DifferenceKind.MISSING
    SlipKind.TYPO in pair.kinds -> DifferenceKind.TYPO
    SlipKind.HYPHEN in pair.kinds -> DifferenceKind.HYPHEN
    SlipKind.ACCENTS in pair.kinds -> DifferenceKind.ACCENTS
    isTheSame(pair, decimalSign) -> DifferenceKind.SAME
    else -> DifferenceKind.CHANGED
}

/** Two texts that are not the same answer: the words that they share, and what each one has between them. */
private class Alignment(
    private val ones: List<Piece>, private val others: List<Piece>, private val decimalSign: () -> Char?,
) {
    private fun areAlike(n: Int, m: Int) =
        ones[n].kind == others[m].kind && ones[n].plain == others[m].plain || ones[n].isSameAs(others[m], decimalSign)

    /** `null` if there are so many words that finding them would take too long. */
    fun pairs(): List<WordPair>? {
        var start = 0
        while (start < ones.size && start < others.size && areAlike(start, start)) start++
        var end = 0
        val most = minOf(ones.size, others.size) - start
        while (end < most && areAlike(ones.lastIndex - end, others.lastIndex - end)) end++
        val (last, otherLast) = ones.size - end to others.size - end
        if ((last - start).toLong() * (otherLast - start) > LARGEST_TABLE) return null
        val pairs = buildList {
            for (n in 0 until start) add(pairOf(n, n))
            between(start, last, start, otherLast, this)
            for (n in 0 until end) add(pairOf(last + n, otherLast + n))
        }
        return withJoints(pairs)
    }

    /** If two words are right and what joins them is not, they go together. */
    private fun withJoints(pairs: List<WordPair>): List<WordPair> = buildList {
        for (pair in pairs) {
            val last = lastOrNull()
                ?.takeIf { listOf(it.ones, it.others, pair.ones, pair.others).none(List<Piece>::isEmpty) }
            if (last != null && !last.isTooLong && pair.ones[0].joint != pair.others[0].joint) {
                removeAt(lastIndex)
                add(last.joinedTo(pair))
            } else add(pair)
        }
    }

    private fun pairOf(n: Int, m: Int): WordPair {
        val isAccented = ones[n].text != others[m].text && ones[n].plain == others[m].plain
        return WordPair(listOf(ones[n]), listOf(others[m]), if (isAccented) setOf(SlipKind.ACCENTS) else emptySet())
    }

    /** The longest list of words that both have in the same order, and the rest, two by two. */
    private fun between(from: Int, to: Int, otherFrom: Int, otherTo: Int, pairs: MutableList<WordPair>) {
        val (rows, columns) = to - from to otherTo - otherFrom
        val shared = Array(rows + 1) { IntArray(columns + 1) }
        for (n in rows - 1 downTo 0) for (m in columns - 1 downTo 0) {
            shared[n][m] = if (areAlike(from + n, otherFrom + m)) shared[n + 1][m + 1] + 1
            else maxOf(shared[n + 1][m], shared[n][m + 1])
        }
        var (n, m) = 0 to 0
        val extra = mutableListOf<Int>()
        val missing = mutableListOf<Int>()
        fun flush() {
            for (k in 0 until maxOf(extra.size, missing.size)) {
                val one = extra.getOrNull(k)?.let { ones[it] }
                val other = missing.getOrNull(k)?.let { others[it] }
                val isTypo = one != null && other != null && isTypo(one, other)
                val kinds = if (isTypo) setOf(SlipKind.TYPO) else emptySet()
                pairs += WordPair(listOfNotNull(one), listOfNotNull(other), kinds)
            }
            extra.clear()
            missing.clear()
        }
        while (n < rows || m < columns) when {
            n < rows && m < columns && areAlike(from + n, otherFrom + m) -> {
                flush()
                pairs += pairOf(from + n++, otherFrom + m++)
            }
            n < rows && (m == columns || shared[n + 1][m] >= shared[n][m + 1]) -> extra += from + n++
            else -> missing += otherFrom + m++
        }
        flush()
    }
}

private const val LARGEST_TABLE = 40_000L

/** The letters of two stretches, with what separates their words. */
private fun lettersOf(ones: List<Piece>, others: List<Piece>): List<LetterDifference> {
    val (written, expected) = spelled(ones) to spelled(others)
    if (written.isEmpty() || expected.isEmpty() || written.size.toLong() * expected.size > LARGEST_TABLE) {
        return emptyList()
    }
    // What it costs to go from what follows in one to what follows in the other. An accent costs less than a letter.
    val costs = Array(written.size + 1) { n -> IntArray(expected.size + 1) { m ->
        if (n == written.size) (expected.size - m) * LETTER else (written.size - n) * LETTER
    } }
    fun change(n: Int, m: Int) = when {
        written[n] == expected[m] -> 0
        written[n].first() == expected[m].first() -> ACCENT
        else -> LETTER
    }
    for (n in written.indices.reversed()) for (m in expected.indices.reversed()) {
        costs[n][m] =
            minOf(costs[n + 1][m + 1] + change(n, m), costs[n + 1][m] + LETTER, costs[n][m + 1] + LETTER)
    }
    return buildList {
        var (n, m) = 0 to 0
        while (n < written.size || m < expected.size) {
            val isPair = n < written.size && m < expected.size && costs[n][m] == costs[n + 1][m + 1] + change(n, m)
            when {
                isPair -> {
                    val kind = when (change(n, m)) {
                        0 -> LetterChange.SAME
                        ACCENT -> LetterChange.ACCENT
                        else -> LetterChange.CHANGED
                    }
                    add(LetterDifference(kind, composed(written[n++]), composed(expected[m++])))
                }
                n < written.size && costs[n][m] == costs[n + 1][m] + LETTER ->
                    add(LetterDifference(LetterChange.EXTRA, composed(written[n++]), ""))
                else -> add(LetterDifference(LetterChange.MISSING, "", composed(expected[m++])))
            }
        }
    }
}

private const val ACCENT = 1
private const val LETTER = 2

private fun spelled(pieces: List<Piece>): List<String> = buildList {
    for ((n, piece) in pieces.withIndex()) {
        if (n > 0) add(when (piece.joint) { Joint.SPACE -> " "; Joint.HYPHEN -> "-"; Joint.APOSTROPHE -> "'" })
        addAll(piece.letters)
    }
}
