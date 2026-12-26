/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/. */

package retentiva.course

import kotlin.test.Test
import kotlin.test.assertEquals

/** The parts of an exercise that are answered one by one: they fit in the history, and stay in their order. */
class PartsTest {
    private fun courseWith(vararg exercises: String, version: Int = 1, id: String = "c") = readCourse("""{
        "format": 1, "id": "$id", "name": "C", "version": "2027-01-0$version", "items": [{ "id": "i" }],
        "readings": [{ "id": "r", "title": "R", "passages": [] }],
        "exercises": [${exercises.withIndex().joinToString { (n, own) ->
            """{ "id": "e$n", "item": "i", "level": "recall", "prompt": "?", $own }"""
        }}]
    }""")

    private fun gaps(vararg first: String) = """"type": "gap-fill", "gaps": [${first.joinToString { "[$it]" }}],
        "text": "${first.indices.joinToString(" ") { "[[${it + 1}]]" }}""""

    private fun pairs(vararg left: String) =
        """"type": "match", "pairs": [${left.joinToString { """{ "left": "$it", "right": "of $it" }""" }}]"""

    private fun entries(vararg texts: String) = """"type": "match", "categories": ["A", "B"],
        "entries": [${texts.withIndex().joinToString { (n, text) ->
            """{ "text": "$text", "category": ${n % 2} }"""
        }}]"""

    private fun steps(vararg texts: String) = """"type": "order", "steps": [${texts.joinToString { "\"$it\"" }}]"""

    private fun set(vararg questions: Pair<String, String>) = """"type": "question-set", "reading": "r", "passMark": 1,
        "questions": [${questions.joinToString { (id, own) -> """{ "id": "$id", "prompt": "?", $own }""" }}]"""

    @Test
    fun anAnswerHasAThousandPartsAtMost() {
        fun problemsWith(count: Int): List<String> {
            val names = Array(count) { "n$it" }
            val questions = Array(count) { "q$it" to """"type": "true-false", "statement": "s", "isTrue": true""" }
            val course = courseWith(
                gaps(*Array(count) { "\"n$it\"" }), pairs(*names), entries(*names), steps(*names), set(*questions),
            )
            return validate(course).filter { it.kind == ProblemKind.UNANSWERABLE }.map { "${it.location.path.last()}" }
        }
        assertEquals(emptyList(), problemsWith(1000))
        assertEquals(listOf("gaps", "pairs", "entries", "steps", "questions"), problemsWith(1001))
    }

    /** What each part was before is only known by its place. */
    @Test
    fun partsThatAreInAnotherPlace() {
        fun moved(before: String, after: String, id: String = "c"): Boolean {
            val published = courseWith(before).course!!
            val warnings = findWarnings(courseWith(after, version = 2, id = id), published)
            return warnings.any { it.kind == WarningKind.MOVED_PART }
        }
        val cases = listOf<(Array<String>) -> String>(
            { gaps(*it.map { "\"$it\"" }.toTypedArray()) }, { pairs(*it) }, { entries(*it) },
            { set("a" to gaps("\"x\""), "b" to pairs(*it)) },
        )
        for ((n, make) in cases.withIndex()) {
            fun hasMoved(vararg now: String) = moved(make(arrayOf("one", "two", "three")), make(arrayOf(*now)))
            assertEquals(false, hasMoved("one", "two", "three"), "The same, $n")
            assertEquals(false, hasMoved("One", "two!", "three", "four"), "One more at the end, $n")
            assertEquals(false, hasMoved("one", "other", "three"), "Another one in its place, $n")
            assertEquals(true, hasMoved("two", "one", "three"), "Two that change places, $n")
            assertEquals(true, hasMoved("TWO", "One.", "three"), "The same, in capital letters, $n")
            assertEquals(true, hasMoved("four", "one", "two", "three"), "One more at the start, $n")
            assertEquals(true, hasMoved("one", "three"), "One less, $n")
        }
        // In what is ordered, each part is stored with its text, and the questions with their identifier.
        assertEquals(false, moved(steps("one", "two"), steps("two", "one")))
        val (one, two) = ("a" to gaps("\"x\"")) to ("b" to gaps("\"y\""))
        assertEquals(false, moved(set(one, two), set(two, one)))
        assertEquals(false, moved(pairs("one", "two"), pairs("two", "one"), id = "another"))
        assertEquals(false, moved(pairs("one", "two"), pairs("two", "one") + """, "retired": true"""))
        // It says which, and is never taken for how the course is made.
        val (before, after) = courseWith(pairs("one", "two")) to courseWith(pairs("two", "one"), version = 2)
        val warning = findWarnings(after, before.course!!).single { it.kind == WarningKind.MOVED_PART }
        assertEquals(listOf(1, 1, false, 1), warning.run { listOf(count, outOf, isWidespread, locations.size) })
    }
}
