/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/. */

package retentiva.grading

import retentiva.course.Course
import retentiva.course.Piece
import retentiva.course.PieceKind
import retentiva.course.Task
import retentiva.course.WrittenText
import retentiva.textmap.textMap

/**
 * What a course says about its language without knowing it. If it uses `poison` in a reading, or as an answer, then it
 * is not `poisson` with a letter missing.
 */
internal class CourseWords(course: Course) {
    private val used = textMap<Unit>()
    private val asked = textMap<Unit>()

    init {
        for (reading in course.readings.orEmpty()) for (passage in reading.passages) {
            add(passage.text)
            for (example in passage.examples.orEmpty()) add(example.text)
        }
        // A word that a passage had before a change is still a word.
        for (change in course.changes.orEmpty()) for (passage in change.passages) add(passage.before)
        for (introduction in course.items.mapNotNull { it.introduction }) {
            add(introduction.text)
            introduction.example?.let { add(it.text) }
        }
        for (exercise in course.exercises) addAnswers(exercise.task)
    }

    /** Whether a word is in its readings, in its introductions or in its answers. */
    fun isUsed(word: Piece): Boolean = used[word.text] != null

    /**
     * Whether some exercise asks to write exactly this. Accents are too often left out to look at them in every text,
     * but a course that asks for `a` and for `à` teaches that they are two words.
     */
    fun isAsked(text: WrittenText): Boolean = asked[keyOf(text)] != null

    private fun keyOf(text: WrittenText) = text.words.joinToString("") { "${it.joint.ordinal}${it.text}" }

    private fun add(text: String) = add(WrittenText(text))

    private fun add(text: WrittenText) {
        for (piece in text.words) if (piece.kind == PieceKind.WORD && piece.text != "") used[piece.text] = Unit
    }

    private fun addAnswers(task: Task) {
        when (task) {
            is Task.Choice -> (task.correctOptions ?: listOfNotNull(task.correct))
                .forEach { n -> task.options.getOrNull(n)?.let { add(it.text) } }
            is Task.TrueFalse -> task.correctWords?.let(::add)
            is Task.GapFill -> task.gaps.forEach(::addAccepted)
            is Task.ShortAnswer -> {
                addAccepted(task.answers)
                task.validButNotAsked.orEmpty().forEach(::add)
                task.confusables.orEmpty().forEach { add(it.value) }
            }
            is Task.SpotError -> add(task.correctWord)
            is Task.Match -> {
                for (pair in task.pairs.orEmpty()) { add(pair.left); add(pair.right) }
                for (entry in task.entries.orEmpty()) add(entry.text)
            }
            is Task.Order -> for (step in task.steps) add(step.text)
            is Task.SelfAssessed -> task.answer?.let(::add)
            is Task.QuestionSet -> for (question in task.questions) addAnswers(question.task)
            is Task.External, is Task.Generated -> Unit
        }
    }

    /**
     * Some authors accept an answer also without its accents, or with a common typing error. That does not make it a
     * word.
     */
    private fun addAccepted(answers: List<String>) {
        val all = answers.map(::WrittenText)
        for ((n, answer) in all.withIndex()) {
            val isSlip = all.take(n).any { other ->
                pairsOf(listOf(answer.words), listOf(other.words)) { null }?.any { it.kinds.isNotEmpty() } == true
            }
            if (isSlip) continue
            add(answer)
            asked[keyOf(answer)] = Unit
        }
    }
}
