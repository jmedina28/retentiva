/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/. */

package retentiva.grading

import kotlinx.serialization.json.JsonPrimitive
import retentiva.course.AnswerKind
import retentiva.course.Confusable
import retentiva.course.Piece
import retentiva.course.PieceKind
import retentiva.course.ReadAs
import retentiva.course.WrittenText
import retentiva.course.editDistance
import retentiva.course.hasAccent
import retentiva.progress.AnswerResult

/** What an exercise asks the learner to write, and what is known about it. */
internal class Wanted(
    val asked: Asked,
    val nearMisses: List<String> = emptyList(),
    val confusables: List<Confusable> = emptyList(),
    val unit: String? = null,
    val language: Language?,
    /** The sign that goes before the decimals, if it is known. */
    val decimalSign: () -> Char?,
    val words: () -> CourseWords,
)

/** Grades what a learner wrote. The checks go from the closest match to the most distant, and the first one decides. */
internal class WrittenAnswer(private val written: String, private val wanted: Wanted) {
    private val asked = wanted.asked
    private val text = WrittenText(written)
    private val answers = asked.answers.map(::WrittenText)
    private val unit = wanted.unit?.let(::WrittenText)
    private val how = when (asked.answerKind) {
        AnswerKind.NUMBER -> ReadAs.NUMBERS
        AnswerKind.EXACT -> ReadAs.EXACTLY
        else -> ReadAs.WORDS
    }

    private fun isSame(other: WrittenText) = text.isSameAs(other, how, unit, wanted.decimalSign)

    private fun same(others: List<String>): Int? = others.indexOfFirst { isSame(WrittenText(it)) }.takeIf { it >= 0 }

    fun grade(): Verdict {
        if (text.isBlank) return verdict(AnswerResult.INCORRECT, Reason.BLANK, answers.first())
        answers.firstOrNull(::isSame)?.let { return verdict(AnswerResult.CORRECT, Reason.ACCEPTED, it) }
        // What the author lists goes before what anybody else could think of it.
        if (same(asked.validButNotAsked) != null) return verdict(AnswerResult.NOT_ASKED, Reason.NOT_ASKED)
        if (same(wanted.nearMisses) != null) return verdict(AnswerResult.PARTIAL, Reason.NEAR_MISS)
        same(wanted.confusables.map { it.value })?.let {
            return verdict(AnswerResult.INCORRECT, Reason.CONFUSABLE, confusable = it)
        }
        if (how == ReadAs.EXACTLY) return verdict(AnswerResult.INCORRECT, Reason.DIFFERENT)
        answers.firstOrNull { isEquivalent(it.text) }
            ?.let { return verdict(AnswerResult.CORRECT, Reason.EQUIVALENT, it) }
        if (asked.validButNotAsked.any(::isEquivalent)) return verdict(AnswerResult.NOT_ASKED, Reason.NOT_ASKED)
        return gradeSlips()
    }

    private fun isEquivalent(other: String) = wanted.language?.areEquivalent(written, other, asked) == true

    private fun gradeSlips(): Verdict {
        var isAnotherWord = false
        val almost = answers.mapNotNull { answer ->
            val slips = slipsFrom(answer) ?: return@mapNotNull null
            // Nothing of what is asked was wrong, as in `seven!`
            if (slips.isEmpty()) return verdict(AnswerResult.CORRECT, Reason.ACCEPTED, answer)
            if (slips.any { isAnotherWord(it, answer) }) { isAnotherWord = true; null }
            else answer to slips
        }
        fun kindsOf(slips: List<WordPair>) = slips.flatMap { it.kinds }.toSet()
        // An accent is what is asked for, or else the slightest of the slips.
        fun isWrong(slips: List<WordPair>) = asked.trains == ACCENTS && slips.any(::hasAnotherAccent)
        val closest = almost.minByOrNull { (_, slips) ->
            kindsOf(slips).maxOf { it.ordinal } + if (isWrong(slips)) 10 else 0
        }
        if (closest != null) {
            val (answer, slips) = closest
            val (kinds, isWrong) = kindsOf(slips) to isWrong(slips)
            val reason = when {
                isWrong -> Reason.ACCENTS
                SlipKind.TYPO in kinds -> Reason.TYPO
                SlipKind.HYPHEN in kinds -> Reason.HYPHEN
                else -> Reason.ACCENTS
            }
            if (isWrong) return verdict(AnswerResult.INCORRECT, reason, answer)
            return verdict(AnswerResult.PARTIAL, reason, answer, isSlip = true)
        }
        val isNotAsked = asked.validButNotAsked.map(::WrittenText).any { other ->
            slipsFrom(other)?.none { isAnotherWord(it, other) } == true
        }
        if (isNotAsked) return verdict(AnswerResult.NOT_ASKED, Reason.NOT_ASKED, isSlip = true)
        return verdict(AnswerResult.INCORRECT, if (isAnotherWord) Reason.ANOTHER_WORD else Reason.DIFFERENT)
    }

    /** What is not as it should in a text that is almost another one, or `null` if it is not. */
    private fun slipsFrom(other: WrittenText): List<WordPair>? {
        if (text.isFarLongerThan(other)) return null
        val isNumber = asked.answerKind == AnswerKind.NUMBER
        fun waysOf(one: WrittenText) = one.waysOf(other).map { if (isNumber) one.without(unit, it) else it }
        val pairs = pairsOf(waysOf(text), waysOf(other), wanted.decimalSign)
        val slips = pairs?.filter { it.kinds.isNotEmpty() } ?: return null
        if (!isNumber) return slips
        // A digit is never forgiven, and `sixty` could be `sixth`. What is asked for is a number and not how it is
        // written, so an accent or a hyphen that does not make another one says nothing: `twenty-five`.
        val isInLetters = other.words.none { it.kind == PieceKind.NUMBER }
        return if (isInLetters && slips.none { SlipKind.TYPO in it.kinds }) emptyList() else null
    }

    private fun isAnotherWord(slip: WordPair, other: WrittenText): Boolean {
        val words = wanted.words()
        // A hyphen can join the word that has the error to others that are right.
        val changed = slip.ones.filter { one -> slip.others.none { it.plain == one.plain } }
        if (SlipKind.TYPO in slip.kinds && changed.any(words::isUsed) || words.isAsked(text)) return true
        return wanted.language?.isAnotherWord(slip.slip(text, other), asked) == true
    }

    private fun verdict(
        result: AnswerResult,
        reason: Reason,
        solution: WrittenText = closestAnswer(),
        confusable: Int? = null,
        isSlip: Boolean = false,
    ) = Verdict(
        result,
        reason,
        JsonPrimitive(solution.text),
        confusable = confusable,
        isWritten = reason != Reason.BLANK,
        isSlip = isSlip,
        findDifferences = {
            val isClear = reason == Reason.ACCEPTED || reason == Reason.EQUIVALENT || reason == Reason.BLANK
            if (isClear) emptyList() else differencesOf(text, solution, how, wanted.decimalSign)
        },
    )

    private fun closestAnswer() = closest(text, answers)
}

internal const val ACCENTS = "accents"

/** Whether an accent is wrong in a slip, or the letter that has it is not there. That of `Fuesse` for `Füße` is. */
private fun hasAnotherAccent(slip: WordPair): Boolean {
    fun textOf(pieces: List<Piece>) = pieces.joinToString("") { it.withoutJoinedLetters }
    fun accentsOf(pieces: List<Piece>) = pieces.flatMap { it.letters }.filter(::hasAccent)
    val (written, accepted) = slip.ones to slip.others
    val isMisspelled = SlipKind.TYPO in slip.kinds
    return if (isMisspelled) accentsOf(written) != accentsOf(accepted) else textOf(written) != textOf(accepted)
}

/** The answer that looks most like a text or, if it looks like none, the first one. */
internal fun closest(text: WrittenText, answers: List<WrittenText>): WrittenText {
    if (answers.size == 1) return answers.first()
    fun lettersOf(one: WrittenText) = one.words.joinToString(" ") { it.plain }
    val written = if (answers.all { text.isFarLongerThan(it) }) "" else lettersOf(text)
    if (written.length > LONGEST_TO_COMPARE) return answers.first()
    var best = answers.first()
    // At least half of the letters have to be the same.
    var least = 0.5
    for (answer in answers.take(MOST_TO_COMPARE)) {
        val expected = lettersOf(answer)
        val longest = maxOf(written.length, expected.length)
        if (longest == 0 || expected.length > LONGEST_TO_COMPARE) continue
        val share = editDistance(written, expected).toDouble() / longest
        if (share < least) {
            least = share
            best = answer
        }
    }
    return best
}

/** Looking for the closest answer only serves to show it, and with more than this it would take too long. */
private const val LONGEST_TO_COMPARE = 400
private const val MOST_TO_COMPARE = 50
