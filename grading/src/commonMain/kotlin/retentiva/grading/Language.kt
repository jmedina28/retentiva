/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/. */

package retentiva.grading

import retentiva.course.AnswerKind
import retentiva.progress.AnswerResult

/**
 * What the engine does not know about a language. The app writes it, and the rule `grader` of a course names it.
 *
 * Every function can be left out. The engine asks only when the answer can change something.
 */
interface Language {
    /** The sign that goes before the decimals: a comma, a period, or `null` if there is nothing to say. */
    val decimalSign: Char? get() = null

    /** Whether [written] is another way of writing [accepted], such as `color` and `colour`. */
    fun areEquivalent(written: String, accepted: String, asked: Asked): Boolean = false

    /**
     * Whether what looks like a slip is another word, such as `a` for `à` or `poison` for `poisson`. It is asked about
     * accents, hyphens and typing errors, one word at a time.
     */
    fun isAnotherWord(slip: Slip, asked: Asked): Boolean = false

    /** Has to be `true` to use [gradeText]. If not, exercises that ask for a sentence or a dictation cannot be used. */
    val gradesTexts: Boolean get() = false

    /** Grades a whole sentence, or a dictation. */
    fun gradeText(written: String, asked: Asked): TextGrading =
        throw UnsupportedOperationException("This language plug-in does not grade sentences or dictations")
}

/** What was asked, for a language plug-in that needs more than the two texts. */
class Asked internal constructor(
    val exercise: String,
    /** In a question set, which of its questions. */
    val question: String?,
    /** In an exercise with gaps, which one, counting from 1. */
    val gap: Int?,
    val answerKind: AnswerKind,
    /** What is accepted. The first one is shown as the solution. */
    val answers: List<String>,
    /** What is right, but is not what is practiced. */
    val validButNotAsked: List<String>,
    /** What the exercise trains, such as `accents`. */
    val trains: String?,
)

/** How a language plug-in grades a sentence or a dictation. */
class TextGrading(
    /** Any of them except `easy`, which only the learner can say. */
    val result: AnswerResult,
    /** In a dictation, the result of each word, in order. */
    val parts: List<AnswerResult>? = null,
    /** What the learner should know about it, in the words of the plug-in. */
    val explanation: String? = null,
    /** The accepted answer that is closest to what was written. By default, the engine looks for it. */
    val solution: String? = null,
) {
    init {
        require((parts.orEmpty() + result).none { it == AnswerResult.EASY }) {
            "A language plug-in cannot say that something was easy. Only the learner knows it"
        }
    }
}

/** What a slip is about. */
enum class SlipKind { ACCENTS, HYPHEN, TYPO }

/** Something that was written almost as it should: a word or, if a hyphen or an apostrophe is wrong, several. */
class Slip internal constructor(
    val kinds: Set<SlipKind>,
    /** As the learner wrote it. */
    val written: String,
    /** As the accepted answer has it. */
    val expected: String,
    /** The whole text of the learner, and the accepted answer with which it is compared. */
    val writtenText: String,
    val expectedText: String,
)
