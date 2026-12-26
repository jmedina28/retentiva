/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/. */

/* The example of `docs/using-the-library.md`, from the first import to the end. A test compares them. */
package retentiva.example

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import retentiva.course.Course
import retentiva.grading.Asked
import retentiva.grading.Attempt
import retentiva.grading.Effort
import retentiva.grading.Grader
import retentiva.grading.Grading
import retentiva.grading.Language
import retentiva.grading.SelfAssessment
import retentiva.grading.Slip
import retentiva.grading.TextGrading
import retentiva.grading.regrade
import retentiva.memory.ReviewCalendar
import retentiva.progress.AnswerResult
import retentiva.progress.Event
import retentiva.progress.Fact

object French : Language {
    override val decimalSign get() = ','
    override fun isAnotherWord(slip: Slip, asked: Asked) = slip.written == "a" && slip.expected == "à"

    // Without this, sentences and dictations cannot be used, although `gradeText` is there.
    override val gradesTexts get() = true

    override fun gradeText(written: String, asked: Asked) =
        if (asked.answers.any { bare(it) == bare(written) }) TextGrading(AnswerResult.CORRECT)
        else TextGrading(AnswerResult.INCORRECT, explanation = "Look at the verb")

    // Without capital letters, punctuation or spaces at the ends.
    private fun bare(text: String) = text.lowercase().replace(Regex("[.,;:!?\"]"), "").trim()
}

/** One way of answering for each kind of screen. [record] saves what happened and adds it, as in the README. */
class Exercises(course: Course, private val calendar: ReviewCalendar, private val record: (Fact) -> Unit) {
    private val grader = Grader(course, mapOf("fr" to French))

    fun fillGaps(exercise: String, texts: List<String>, hints: Int, day: Int, milliseconds: Long): Grading {
        val grading = grader.grade(exercise, Attempt(JsonArray(texts.map(::JsonPrimitive)), hints = hints))
        record(grading.answerOn(day).copy(milliseconds = milliseconds))
        return grading
    }

    fun judge(exercise: String, knewIt: Boolean, wasHard: Boolean, day: Int): Grading {
        val said = SelfAssessment(knewIt, if (wasHard) Effort.HARD else Effort.NORMAL)
        return grader.grade(exercise, Attempt(assessment = said)).also { record(it.answerOn(day)) }
    }

    /** With the numbers of all the gaps that the learner says are right. Gives whether the result has changed. */
    fun appeal(answer: Event, gaps: Set<Int>): Boolean {
        val amendment = grader.appeal(calendar, answer, gaps.map { "$it" }.toSet()) ?: return false
        record(amendment)
        return true
    }

    /** The first time that a new version of the course is opened. */
    fun courseHasChanged() = grader.regrade(calendar).amendments.forEach { record(it) }
}
