/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/. */

package retentiva.course

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds
import kotlin.time.measureTimedValue

/**
 * Files made to take forever, by accident or on purpose. Each one takes a few seconds at most, and took minutes, or all
 * the memory, when the time grew with the square of the size.
 */
class HostileCourseTest {
    private fun <T> soon(test: () -> T): T {
        val (value, time) = measureTimedValue(test)
        assertTrue(time < 10.seconds, "It took $time")
        return value
    }

    @Test
    fun aVeryLongQuestionGivesAnIdentifier() {
        val identifier = soon { identifierFrom("word ".repeat(300_000)) }
        assertEquals("word-word-word-word-word-word-word-word-word-", identifier.dropLast(8))
    }

    @Test
    fun aLineOfDashesIsRead() {
        val dashes = "- ".repeat(1_000_000) + "-".repeat(1_000_000)
        assertEquals("what", soon { identifierFrom("What $dashes") })
    }

    @Test
    fun sectionsInsideSectionsAreRead() {
        val sections = List(40_000) { n -> Section("$n", "$n", parent = if (n == 0) null else "${n - 1}") }
        val items = sections.map { Item(it.id, section = it.id) }
        val exercises = items.map { Exercise(it.id, it.id, Task.SelfAssessed("a"), Level.RECALL, "A?") }
        val course = Course(1, "x", "X", sections = sections, items = items, exercises = exercises)
        assertEquals(emptyList(), soon { validate(course, forPublication = false) })
        val circle = listOf(sections.first().copy(parent = "39999")) + sections.drop(1)
        val problems = soon { validate(course.copy(sections = circle), forPublication = false) }
        assertEquals(40_000, problems.count { it.kind == ProblemKind.INSIDE_ITSELF })
    }

    @Test
    fun manyQuestionsWithTheSamePromptAreCompared() {
        fun sheet(more: String) = List(20_000) { "$it,Translate,answer $it$more" }
            .joinToString("\n", prefix = "id,question,answer\n")
        val published = readSpreadsheet(sheet(""), "s.csv").course!!
        val new = readSpreadsheet(sheet(" more"), "s.csv")
        assertEquals(emptyList(), soon { compareWithPublished(new, published) })
        assertEquals(emptyList(), soon { findWarnings(new, published) }.filter { it.kind == WarningKind.MOVED_ANSWER })
    }

    @Test
    fun manyCitationsOfManyPassagesAreLookedUp() {
        val passages = List(20_000) { Passage("$it", "Passage number $it") }
        val changes = passages.map {
            val before = listOf(EarlierText(it.id, "Old ${it.id}"))
            Change(it.id, ChangeKind.CORRECTION, "2027-01-01", "r", "2027", before)
        }
        val citations = passages.map { Citation("r", it.id, "Old ${it.id}", version = "2026") }
        val exercise = Exercise("a-1", "a", Task.SelfAssessed(), Level.RECALL, "A?", citations = citations)
        val readings = listOf(Reading("r", "R", version = "2027", passages = passages))
        val course = Course(
            1,
            "x",
            "X",
            readings = readings,
            items = listOf(Item("a")),
            exercises = listOf(exercise),
            changes = changes,
        )
        assertEquals(emptyList(), soon { validate(course, forPublication = false) })
    }
}
