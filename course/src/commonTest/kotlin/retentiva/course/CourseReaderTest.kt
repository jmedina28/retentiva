/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/. */

package retentiva.course

import kotlinx.serialization.descriptors.SerialDescriptor
import kotlinx.serialization.descriptors.SerialKind
import kotlinx.serialization.descriptors.StructureKind
import kotlinx.serialization.descriptors.elementNames
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull

class CourseReaderTest {
    @Test
    fun aCourseIsWrittenBackCharacterByCharacter() {
        for ((name, text) in SAMPLES) {
            val written = writeCourse(assertNotNull(readCourse(text).course, name))
            text
                .lines()
                .zip(written.lines())
                .forEachIndexed { n, (before, after) -> assertEquals(before, after, "$name, line ${n + 1}") }
            assertEquals(text.length, written.length, name)
        }
    }

    /** If somebody adds a field to the format and not to the sample, nobody checks that it is read. */
    @Test
    fun theCompleteSampleUsesEveryFieldAndEveryValue() {
        val used = mutableSetOf<String>()
        fun collect(value: JsonElement) {
            when (value) {
                is JsonObject -> { used += value.keys; value.values.forEach(::collect) }
                is JsonArray -> value.forEach(::collect)
                else -> used += value.asText.orEmpty()
            }
        }
        collect(Json.parseToJsonElement(SAMPLES.getValue("complete")))
        assertEquals(emptySet(), namesInTheFormat() - used)
    }

    /** The names of every field, and the accepted values of those that have a closed list. */
    private fun namesInTheFormat(): Set<String> {
        val names = mutableSetOf<String>()
        fun collect(shape: SerialDescriptor, inside: List<String>) {
            val name = shape.serialName.removeSuffix("?")
            if (name.startsWith("kotlinx.serialization.json") || name in inside) return
            // The names that the library gives to the contents of a list, or to each type, do not belong to the format.
            if (shape.kind == StructureKind.CLASS || shape.kind == SerialKind.ENUM) names += shape.elementNames
            if (shape.kind == SerialKind.ENUM) return
            val here = if (shape.kind == StructureKind.CLASS) inside + name else inside
            for (n in 0 until shape.elementsCount) collect(shape.getElementDescriptor(n), here)
        }
        collect(Course.serializer().descriptor, emptyList())
        return names - "task"
    }

    @Test
    fun dataThatOnlyAnAppUnderstandsIsNotTouched() {
        val extra = readCourse(SAMPLES.getValue("complete")).course!!.extra as JsonObject
        // As a JavaScript number it would lose its last digits.
        assertEquals("12345678901234567890", (extra.getValue("large") as JsonPrimitive).content)
    }

    @Test
    fun aWholeNumberWrittenWithDecimalsIsWhole() {
        val text = SAMPLES.getValue("constitution")
        val withDecimals =
            text.replace("\"correct\": 0", "\"correct\": 0.0").replace("\"priority\": 3", "\"priority\": 3e0")
        assertFalse(text == withDecimals)
        assertEquals(readCourse(text).course, readCourse(withDecimals).course)
    }

    /** Each platform has its own idea of when to use an exponent. */
    @Test
    fun numbersAreWrittenTheSameOnEveryPlatform() {
        val text = SAMPLES.getValue("complete")
        val numbers = mapOf(
            "0.0001" to "0.0001", "1.25e-7" to "0.000000125", "-1.5E3" to "-1500", "2e22" to "20000000000000000000000",
            "1.0" to "1", "0.1" to "0.1", "1234567.125" to "1234567.125",
        )
        for ((read, written) in numbers) {
            val course = readCourse(text.replace("\"wrong\": -0.33", "\"wrong\": $read")).course!!
            assertEquals(written, Regex("\"wrong\": (.*),").find(writeCourse(course))!!.groupValues[1])
        }
    }

    /** A course belongs to its author, whatever program it was made with. */
    @Test
    fun theNameOfTheEngineIsNeverWritten() {
        val exercise = Exercise("a-1", "a", Task.SelfAssessed("a"), Level.RECALL, "A?")
        val built = Course(1, "x", "X", items = listOf(Item("a")), exercises = listOf(exercise))
        val sheet = readSpreadsheet("question,answer\none,1\n", "sheet.csv").course!!
        for (course in listOf(built, sheet)) assertFalse("retentiva" in writeCourse(course).lowercase())
    }

    private fun optionsOf(text: String) = (readCourse(text).course!!.exercises[1].task as Task.Choice).options

    /** The usual way of editing an option: a copy with something more. */
    @Test
    fun whatIsAddedToAnOptionThatWasOnlyATextIsWritten() {
        val course = readCourse(SAMPLES.getValue("constitution")).course!!
        val exercise = course.exercises[1]
        val task = exercise.task as Task.Choice
        val options = task.options.map { it.copy(rationale = "Because of ${it.text}") }
        val exercises =
            course.exercises.map { if (it == exercise) it.copy(task = task.copy(options = options)) else it }
        assertEquals(options, optionsOf(writeCourse(course.copy(exercises = exercises))))
    }

    @Test
    fun anOptionIsTheSameWrittenAsATextOrAsAnObjectAndEachGoesBackAsItWas() {
        val asText = SAMPLES.getValue("constitution")
        val asObject = asText.replaceFirst("\"The President\"", "{\n          \"text\": \"The President\"\n        }")
        assertFalse(asText == asObject)
        val (before, after) = listOf(asText, asObject).map { readCourse(it).course!! }
        assertEquals(before, after)
        assertEquals(asObject, writeCourse(after))
        assertEquals(emptyList(), compareWithPublished(readCourse(asObject), before))
        // Built by a program, one that has nothing but its text is written as a text.
        val step =
            Exercise("a-1", "a", Task.Order(steps = listOf(Step("one"), Step("two", date = "2027"))), Level.APPLY, "A?")
        val written = writeCourse(Course(1, "x", "X", items = listOf(Item("a")), exercises = listOf(step)))
        val steps = ((Json.parseToJsonElement(written) as JsonObject)["exercises"] as JsonArray).first() as JsonObject
        assertEquals("""["one",{"text":"two","date":"2027"}]""", steps["steps"].toString())
    }

    /** Its file is a sheet, and saving a course over it would lose the sheet. */
    @Test
    fun aSpreadsheetIsNotWrittenBackAsACourse() {
        val result = readSpreadsheet("question,answer\none,1\n", "sheet.csv")
        assertContains(assertFailsWith<IllegalStateException> { result.write() }.message.orEmpty(), "writeCourse")
    }

    @Test
    fun aMalformedFileSaysWhichLineAndWhy() = runCases("malformed.json") { case ->
        // Only one problem: if nobody knows what the file says, it cannot be said that the license is missing.
        val problem = validate(readCourse(case.text("text"))).single()
        assertEquals((case.getValue("line") as JsonPrimitive).content, problem.location.line.toString())
        check(case.text("says") in problem.message) { "It says: ${problem.message}" }
    }

    @Test
    fun everyProblemSaysItsLine() {
        val text = """
            {
              "format": 1,
              "id": "x",
              "name": "X",
              "items": [
                { "id": "a",
                  "priority": 9 },
                { "id": "b" }
              ],
              "exercises": []
            }
        """.trimIndent()
        val lines = validate(readCourse(text), forPublication = false).associate { it.inOneLine() to it.location.line }
        assertEquals(
            mapOf<String,
            Int?>("WRONG_VALUE a priority" to 7, "NO_EXERCISES b" to 8, "WRONG_VALUE exercises" to 10),
            lines,
        )
    }

    @Test
    fun aRepeatedFieldIsAProblemBecauseOneOfThemWouldBeLost() {
        val twice = SAMPLES.getValue("constitution").replaceFirst("\"name\"", "\"id\": \"other\",\n  \"name\"")
        val (problem) = readCourse(twice).problems
        assertEquals(ProblemKind.REPEATED_FIELD to 4, problem.kind to problem.location.line)
    }

    @Test
    fun escapedCharactersAreRead() {
        val text = """{ "extra": { "a": "\"\\\/\b\f\n\r\t\u00e9\uD83D\uDE00" } }"""
        val extra = (JsonParser(text).parse() as JsonObject)["extra"] as JsonObject
        assertEquals("\"\\/\b\u000C\n\r\t\u00e9\uD83D\uDE00", extra["a"].asText)
    }

    @Test
    fun halfACharacterIsNotAccepted() {
        for (half in listOf("\\ud83d", "\\ude00", "\\ud83dx", "\\ude00\\ud83d")) {
            val problem = readCourse("""{ "extra": "$half" }""").problems.first()
            assertEquals(ProblemKind.MALFORMED, problem.kind, half)
        }
        // Neither is it if it comes as it is, from a program.
        assertEquals(ProblemKind.MALFORMED, readCourse("{ \"extra\": \"$HALF_A_CHARACTER\" }").problems.first().kind)
        assertFalse(ProblemKind.MALFORMED in readCourse("{ \"extra\": \"\uD83D\uDE00\" }").problems.map { it.kind })
    }

    @Test
    fun aHostileFileDoesNotExhaustTheStack() {
        assertEquals(ProblemKind.MALFORMED, readCourse("[".repeat(100_000)).problems.single().kind)
        assertEquals(ProblemKind.MALFORMED, readCourse("{\"a\":".repeat(100_000)).problems.single().kind)
    }

    @Test
    fun anObjectHasALimitOfFields() {
        fun withFields(count: Int) =
            readCourse(List(count) { "\"f$it\": 0" }.joinToString(prefix = "{ \"extra\": { ", postfix = " } }"))
        assertFalse(ProblemKind.MALFORMED in withFields(1000).problems.map { it.kind })
        assertContains(withFields(1001).problems.single().message, "more than 1000 fields")
    }

    @Test
    fun aCourseSpreadOverAFolderIsReadWhole() = runCases("folders.json") { case ->
        val files = (case.getValue("files") as JsonObject).mapValues { (_, value) -> value.asText ?: value.toString() }
        val result = readCourseFolder(files)
        assertProblems(case, validate(result, forPublication = false)) { "${it.location.file} ${it.inOneLine()}" }
        case.texts("exercises")?.let { expected ->
            assertEquals(expected, result.course!!.exercises.map { it.id })
            // And each thing goes back to its own file.
            assertEquals(
                files.mapValues { Json.parseToJsonElement(it.value) },
                result.write().mapValues { Json.parseToJsonElement(it.value) },
            )
        }
    }

    @Test
    fun filesAreReadInTheOrderThatAPersonExpects() {
        val inOrder = listOf(
            "a.json",
            "unit-1/z.json",
            "unit-1.json",
            "unit-01b.json",
            "unit-2.json",
            "unit-010.json",
            "unit-10.json",
            "Unit-11.json",
            "unix.json",
        )
        assertEquals(inOrder, inOrder.reversed().sortedWith(NaturalOrder))
    }
}
