/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/. */

package retentiva.validator

import retentiva.course.Course
import retentiva.course.Location
import retentiva.course.Problem
import retentiva.course.ProblemKind
import retentiva.course.ReadResult
import retentiva.course.Task
import retentiva.course.Warning
import retentiva.course.WarningKind
import java.io.PrintStream
import java.util.Locale

/** Prints what was found. Windows consoles lack some characters, so only those that they have are used here. */
internal class Report(private val console: PrintStream) {
    /** Control characters in a course could move the cursor or change the colors of the terminal. */
    private inner class Output {
        fun println(text: String = "") =
            console.println(text.map { if (it.isISOControl()) '?' else it }.joinToString(""))
    }

    private val output = Output()

    /** Each problem, with its location. */
    fun problems(problems: List<Problem>) {
        for ((file, own) in problems.groupBy { it.location.file }) {
            output.println()
            output.println(file)
            for (problem in own) {
                output.println("  ${describe(problem.location)}")
                output.println("    ${sentence(problem.message)}")
            }
        }
        output.println()
    }

    /**
     * How many problems there are of each kind, with nothing that comes from the course: no text, no name and no
     * identifier. That way a report can be shared without sharing the course.
     */
    fun count(problems: List<Problem>) {
        val byKind =
            problems.groupBy { it.kind.description + inWhichField(it) }.entries.sortedByDescending { it.value.size }
        for ((what, own) in byKind) output.println("  ${number(own.size)}: $what")
    }

    /**
     * The name of a field belongs to the format, unless the problem is that it does not exist or that the author chose
     * it.
     */
    private fun inWhichField(problem: Problem): String {
        val part = problem.location.part
        val path = problem.location.path
        val field = path.lastOrNull { it is String }
        val isChosenByAuthor = field == null || problem.kind in FIELD_IS_FROM_THE_FILE ||
            path.getOrNull(path.indexOf(field) - 1) == "overrides" || part == "row"
        val isOfTheList = part.isNotEmpty() && path.size <= 2 && path.last() !is String
        val where = if (part.isEmpty()) "" else ", in ${if (part.first() in "aeiou") "an" else "a"} $part"
        return where + if (isChosenByAuthor || isOfTheList) "" else " ($field)"
    }

    fun warnings(warnings: List<Warning>, onlyCount: Boolean, all: Boolean) {
        if (warnings.isEmpty()) return
        output.println()
        output.println("Warnings. The course can be used, but these things usually make it less effective:")
        for (warning in warnings) {
            output.println()
            output.println("  ${headline(warning)}.")
            output.println("    ${warning.kind.reason}")
            val evidence = if (warning.kind.evidence.isEmpty()) "" else " See docs/evidence.md#${warning.kind.evidence}"
            output.println("    Support: ${warning.kind.support.replaceFirstChar { it.lowercase() }}.$evidence")
            if (onlyCount || warning.locations.isEmpty()) continue
            if (warning.isWidespread && !all) {
                output.println("    They are more than half, so they are not listed. Use --all to see them.")
                continue
            }
            val shown = if (all) warning.locations else warning.locations.take(LOCATIONS_PER_WARNING)
            for (location in shown) {
                output.println("    - ${if ('/' in location.file) "${location.file}, " else ""}${describe(location)}")
            }
            val rest = warning.locations.size - shown.size
            if (rest > 0) output.println("    and ${number(rest)} more. Use --all to see them.")
        }
    }

    private fun headline(warning: Warning): String {
        val description = warning.kind.description.replaceFirstChar { it.uppercase() }
        val isAboutTheCourse = warning.kind == WarningKind.NO_COURSE_IDENTIFIER
        return if (isAboutTheCourse) description
        else "$description: ${number(warning.count)} of ${number(warning.outOf)}"
    }

    private fun describe(location: Location): String {
        val line = if (location.part == "row") "row ${location.line}" else location.line?.let { "line $it" }
        val what = location.id?.let { "${location.part} $it" }
        return listOfNotNull(line, what, location.field.ifEmpty { null }).joinToString(" · ")
            .ifEmpty { if (location.file.isEmpty()) "the whole course" else "the whole file" }
    }

    fun contents(result: ReadResult) {
        val course = result.course ?: return
        val contents = totals(course).filter { it.third > 0 }.joinToString { (one, several, count) ->
            "${number(count)} ${if (count == 1) one else several}"
        }
        output.println("It has $contents.")
    }

    private fun totals(course: Course): List<Triple<String, String, Int>> {
        val questions = course.exercises.flatMap { (it.task as? Task.QuestionSet)?.questions.orEmpty() }
        val citations = course.exercises.sumOf { it.citations.orEmpty().size } +
            questions.sumOf { it.citations.orEmpty().size }
        val types = course.exercises.map { it.task::class }.toSet().size
        return listOf(
            Triple("section", "sections", course.sections.orEmpty().size),
            Triple("reading", "readings", course.readings.orEmpty().size),
            Triple("item", "items", course.items.size),
            Triple("exercise", if (types == 1) "exercises" else "exercises of $types types", course.exercises.size),
            Triple("question in sets", "questions in sets", questions.size),
            Triple("citation", "citations", citations),
            Triple("change", "changes", course.changes.orEmpty().size),
            Triple("mock exam", "mock exams", course.mockExams.orEmpty().size),
        )
    }

    private companion object {
        const val LOCATIONS_PER_WARNING = 5
        val FIELD_IS_FROM_THE_FILE = listOf(ProblemKind.UNKNOWN_FIELD, ProblemKind.REPEATED_FIELD)
    }
}

/** With its final period, unless it already ends in a question mark. */
internal fun sentence(text: String): String = if (text.endsWith("?")) text else "$text."

internal fun number(n: Int): String = String.format(Locale.US, "%,d", n)
