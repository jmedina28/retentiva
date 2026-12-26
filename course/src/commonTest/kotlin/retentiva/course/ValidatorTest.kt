/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/. */

package retentiva.course

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ValidatorTest {
    @Test
    fun everyWayOfBreakingACourseIsReportedInItsPlace() = runCases("problems.json") { case ->
        val result =
            readCourse(edited(case.text("from"), case["edits"]), mediaFiles = case.texts("mediaFiles")?.toSet())
        assertProblems(case, validate(result, forPublication = !case.isTrue("personal")))
    }

    @Test
    fun everyKindOfProblemHasACase() {
        val seen = listOf("problems.json", "folders.json", "published.json", "spreadsheets.json")
            .flatMap(::readCases).flatMap { it.texts("problems").orEmpty() }.flatMap { it.split(' ') }.toSet()
        // The one about repeated fields cannot be written as a case, because the case would have to repeat them.
        assertEquals(emptyList(), ProblemKind.entries.filter { it.name !in seen && it != ProblemKind.REPEATED_FIELD })
    }

    @Test
    fun aCourseBuiltByAProgramIsValidatedTheSame() {
        val exercise = Exercise("a-1", "b", Task.ShortAnswer(answers = emptyList()), Level.RECALL, "A?")
        val course = Course(1, "x", "X", items = listOf(Item("a")), exercises = listOf(exercise))
        val problems = validate(course, forPublication = false)
        val expected = listOf("DOES_NOT_EXIST a-1 item", "NO_EXERCISES a", "UNANSWERABLE a-1 answers")
        assertEquals(expected, problems.map { it.inOneLine() }.sorted())
        // It was never in a file, so there is no line to look at.
        assertEquals(listOf(null), problems.map { it.location.line }.distinct())
    }

    @Test
    fun aCourseBuiltByAProgramGetsItsWarningsAndIsCompared() {
        val exercise = Exercise("a-1", "a", Task.SelfAssessed("a"), Level.RECALL, "A?")
        val course = Course(1, "x", "X", items = listOf(Item("a")), exercises = listOf(exercise))
        assertEquals(listOf("SINGLE_EXERCISE"), findWarnings(course).map { it.kind.name })
        assertEquals(emptyList(), compareWithPublished(course, course))
        val without = course.copy(items = listOf(Item("b")), exercises = listOf(exercise.copy(id = "b-1", item = "b")))
        val gone = listOf("DISAPPEARED exercises", "DISAPPEARED items")
        assertEquals(gone, compareWithPublished(without, course).map { it.inOneLine() }.sorted())
    }

    /** Otherwise a program would write a course that nobody could open. */
    @Test
    fun aCourseBuiltByAProgramHasToMeetWhatEachFieldDemands() {
        val rules = Rules(targetRetention = 85.0, schedule = Schedule.Steps(listOf(30, 7)), maxIntervalDays = -5)
        val exercise = Exercise("a-1", "a", Task.GapFill("[[1]]", listOf(emptyList())), Level.COMPLETE, "A?")
        val items = listOf(Item("a", priority = 99), Item(""))
        val course = Course(
            7,
            "x",
            "X",
            version = "tomorrow",
            rules = rules,
            items = items,
            exercises = listOf(exercise),
        )
        assertEquals(listOf("WRONG_VALUE format"), validate(course).map { it.inOneLine() })
        val expected = listOf(
            "WRONG_VALUE a priority", "WRONG_VALUE a-1 gaps #1", "WRONG_VALUE id", "WRONG_VALUE rules, maxIntervalDays",
            "WRONG_VALUE rules, schedule", "WRONG_VALUE rules, targetRetention", "WRONG_VALUE version",
        )
        val problems = validate(course.copy(format = 1), forPublication = false).map { it.inOneLine() }.sorted()
        assertEquals(expected, problems)
        assertEquals(
            problems,
            readCourse(writeCourse(course.copy(format = 1))).problems.map { it.inOneLine() }.sorted(),
        )
        val extra = JsonObject(List(1001) { "$it" to JsonPrimitive(it) }.toMap())
        for (one in listOf(course.copy(format = 1, extra = extra), course.copy(format = 1, name = HALF_A_CHARACTER))) {
            assertEquals(listOf(ProblemKind.MALFORMED), validate(one).map { it.kind })
        }
        val withoutExercises = validate(course.copy(format = 1, exercises = emptyList())).map { it.inOneLine() }
        assertTrue("WRONG_VALUE exercises" in withoutExercises)
    }

    @Test
    fun nothingPublishedDisappearsOrChangesWithoutSayingSo() = runCases("published.json") { case ->
        val before = readCourse(edited(case.text("from"), case["before"])).course!!
        val edits = JsonArray((case["before"] as? JsonArray).orEmpty() + (case["edits"] as JsonArray))
        val result = readCourse(edited(case.text("from"), edits))
        assertProblems(case, compareWithPublished(result, before))
        case.texts("warnings")?.let { expected ->
            assertEquals(emptyList(), validate(result).map { it.inOneLine() })
            assertEquals(expected, findWarnings(result, before).map { it.inOneLine() }.sorted())
        }
    }

    @Test
    fun whatMakesACourseLessEffectiveIsAWarning() = runCases("warnings.json") { case ->
        val result = readCourse(edited(case.text("from"), case["edits"]))
        assertEquals(emptyList(), validate(result).map { it.inOneLine() })
        assertEquals(case.texts("warnings"), findWarnings(result).map { it.inOneLine() }.sorted())
    }

    @Test
    fun aWarningKnowsWhereItHappensEvenIfItIsAlmostEverywhere() {
        val warning = findWarnings(readCourse(SAMPLES.getValue("constitution"))).single()
        assertEquals(listOf(true, 5, 5), listOf(warning.isWidespread, warning.count, warning.outOf))
        assertEquals("a1.s1.houses", warning.locations.first().id)
        assertEquals(5, warning.locations.size)
    }

    @Test
    fun itWarnsIfTheLongestOptionIsCorrectMoreOftenThanByChance() {
        fun question(n: Int, correct: Int): Exercise {
            val options = List(4) { Option(if (it == 0) "longer option" else "option $it") }
            return Exercise("$n", "item", Task.Choice(options, correct), Level.RECOGNIZE, "$n?")
        }
        fun warnings(questions: Int, longest: Int): List<String> {
            val exercises = List(questions) { question(it, correct = if (it < longest) 0 else 1) }
            val course = Course(1, "x", "X", items = listOf(Item("item")), exercises = exercises)
            return findWarnings(readBuilt(course))
                .filter { it.kind == WarningKind.LONGEST_IS_CORRECT }
                .map { "${it.count}/${it.outOf}" }
        }
        // By chance it would be five out of twenty.
        assertEquals(listOf("8/20"), warnings(20, 8))
        assertEquals(emptyList(), warnings(20, 7))
        // With fewer questions it may be luck.
        assertEquals(emptyList(), warnings(19, 19))
    }
}
