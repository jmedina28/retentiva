/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/. */

package retentiva.grading

import kotlin.test.Test
import kotlin.test.assertEquals

/** What a course says is a word, and so is not another one with a typing error. */
class CourseWordsTest {
    /** Asks for `poisson` in a course with another exercise, and says what `poison` is there. */
    private fun reasonWith(fields: String, reading: String = ""): Reason {
        val course = """{
            "items": [{ "id": "x" }, { "id": "y" }],
            "readings": [{ "id": "r", "title": "Poison", "passages": [{ "id": "1", "text": "$reading" }] }],
            "exercises": [{ "id": "y", "item": "y", "level": "recall", "prompt": "Poison?", $fields }]
        }"""
        return Grader(courseAsking("poisson", course = course)).write("poison").verdict.reason
    }

    private val word = """"type": "short-answer", "answers""""

    @Test
    fun whatIsRightInAnotherExerciseIsAWord() {
        val exercises = listOf(
            """"type": "choice", "options": ["water", "a poison"], "correct": 1""",
            """"type": "choice", "options": ["water", "a poison"], "correctOptions": [0, 1]""",
            """"type": "true-false", "statement": "It is water", "isTrue": false, "correctWords": "a poison"""",
            """"type": "gap-fill", "text": "[[1]] [[2]]", "gaps": [["water"], ["wine", "poison"]]""",
            """$word: ["water", "poison"]""",
            """$word: ["water"], "validButNotAsked": ["poison"]""",
            """$word: ["water"], "confusables": [{ "value": "poison", "meaning": "it kills" }]""",
            """$word: ["It is a poison"], "answerKind": "exact"""",
            """"type": "spot-error", "text": "It is water", "wrongWord": "water", "correctWord": "poison"""",
            """"type": "match", "pairs": [{ "left": "poison", "right": "a" }, { "left": "water", "right": "b" }]""",
            """"type": "match", "pairs": [{ "left": "a", "right": "poison" }, { "left": "b", "right": "water" }]""",
            """"type": "match", "categories": ["a", "b"],
                "entries": [{ "text": "poison", "category": 0 }, { "text": "water", "category": 1 }]""",
            """"type": "order", "steps": ["water", "poison"]""",
            """"type": "self-assessed", "answer": "It is a poison"""",
            """"type": "question-set", "reading": "r", "passMark": 1,
                "questions": [{ "id": "q", "prompt": "?", $word: ["poison"] }]""",
        )
        assertEquals(exercises.map { it to Reason.ANOTHER_WORD }, exercises.map { it to reasonWith(it) })
    }

    /** What is wrong can be there precisely because nobody writes it like that. */
    @Test
    fun whatIsWrongInAnotherExerciseIsNot() {
        val exercises = listOf(
            """"type": "choice", "options": ["water", "a poison"], "correct": 0""",
            """"type": "true-false", "statement": "It is poison", "isTrue": false, "correctWords": "water"""",
            """"type": "gap-fill", "text": "[[1]] poison", "gaps": [["water"]], "distractors": ["poison"]""",
            """"type": "gap-fill", "text": "[[1]] poison", "gaps": [["water"]], "nearMisses": ["poison"]""",
            """"type": "spot-error", "text": "It is poison", "wrongWord": "poison", "correctWord": "water"""",
        )
        assertEquals(exercises.map { it to Reason.TYPO }, exercises.map { it to reasonWith(it) })
        assertEquals(Reason.ANOTHER_WORD, reasonWith(exercises[0], reading = "Le poison est mortel."))
    }
}
