/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/. */

package retentiva.progress

import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** `docs/progress-format.md` is what others will read to write a program of their own, so it has to be true. */
class DocumentationTest {
    private val document = readProjectFile("docs/progress-format.md").lines()

    private fun blocks(language: String, lines: List<String> = document): List<String> {
        val blocks = mutableListOf<String>()
        var block: StringBuilder? = null
        for (line in lines) {
            when {
                block == null -> if (line == "```$language") block = StringBuilder()
                line == "```" -> { blocks += block.toString(); block = null }
                else -> block.append(line).append('\n')
            }
        }
        return blocks
    }

    /** What is under a heading, up to the next one of the same level or higher. */
    private fun section(heading: String): List<String> {
        val from = document.indexOf(heading)
        assertTrue(from >= 0, "There is no \"$heading\"")
        val level = heading.substringBefore(' ').length
        val isEnd = { line: String -> Regex("#{1,$level} .*").matches(line) }
        return document.drop(from + 1).takeWhile { !isEnd(it) }
    }

    private fun cells(row: String) = row.trim('|', ' ').split(Regex("(?<!\\\\) \\| ")).map { it.trim() }
    private fun codes(cell: String) = Regex("`([^`]+)`").findAll(cell).map { it.groupValues[1] }.toList()

    /** The rows of the tables that start with these columns. */
    private fun rows(lines: List<String>, vararg columns: String): List<List<String>> {
        val header = "| ${columns.joinToString(" | ")} |"
        return lines.indices.filter { lines[it].startsWith(header.dropLast(1)) }.flatMap { n ->
            lines.drop(n + 2).takeWhile { it.startsWith("|") }.map(::cells)
        }
    }

    /** The fields that a table explains, and whether they are always required. */
    private fun documented(lines: List<String>): List<Pair<String, Boolean>> =
        rows(lines, "Field", "Type", "Required", "Meaning").filter { codes(it[0]).isNotEmpty() }
            .map { codes(it[0]).single() to (it[2] == "Yes") }

    private fun declared(shape: Shape<*>) = shape.fields.map { it.name to it.isRequired }

    @Test
    fun eachTableHasTheFieldsOfTheCodeInTheSameOrder() {
        for (shape in SHAPES.values) {
            assertEquals(declared(shape), documented(section("### `${shape.kind}`")), shape.kind)
        }
        val common = listOf(KIND to true) + declared(CommonShape)
        assertEquals(common, documented(section("## Fields of every event").takeWhile { !it.startsWith("### ") }))
        val header = listOf("format" to true) + declared(HeaderShape)
        assertEquals(header, documented(section("### The header")))
        assertEquals(declared(EndShape), documented(section("### The end line")))
    }

    @Test
    fun eachDefaultAndEachListOfValuesIsThatOfTheCode() {
        for (shape in SHAPES.values + CommonShape) {
            val lines = section(if (shape is FactShape<*>) "### `${shape.kind}`" else "## Fields of every event")
            val rows = rows(lines, "Field", "Type", "Required", "Meaning").associateBy { codes(it[0]).firstOrNull() }
            for (field in shape.fields) {
                val (_, type, _, meaning) = rows.getValue(field.name)
                val default = field.default
                // Without a default in the table, what is missing is false, empty or nothing.
                val says = Regex("The default is `?([^`. ]+)|`(\\w+)` is the default").find(meaning)
                    ?.groupValues?.drop(1)?.first { it.isNotEmpty() }
                val expected = if (default is SessionKind) default.written else "$default"
                if (says != null) assertEquals(expected, says, field.name)
                else assertTrue(default == null || default == false || default == emptyList<String>(), field.name)
                val values = when (field.type) {
                    ResultValue -> AnswerResult.entries.map { "\"${it.written}\"" }
                    SessionValue -> SessionKind.entries.map { "\"${it.written}\"" }
                    else -> continue
                }
                if ("the same as in" !in type) assertEquals(values, codes(type), field.name)
            }
        }
    }

    @Test
    fun everyKindIsListedAndSaysWhatItIsAbout() {
        val kinds = rows(section("## Kinds of event"), "Kind", "What happened").map { codes(it[0]).single() }
        assertEquals(SHAPES.keys, kinds.toSet())
        assertEquals(kinds.size, kinds.toSet().size)
        val subjects = rows(section("### References"), "Kind", "Fields that say what it is about")
            .flatMap { (kinds, fields) -> codes(kinds).map { it to codes(fields) } }.toMap()
        assertEquals(SHAPES.mapValues { (_, shape) -> shape.subject.map { it.name } }, subjects)
        val settings = rows(section("### `setting`"), "Setting", "Where", "Value").map { codes(it[0]).single() }
        assertEquals(SettingShape.known.keys, settings.toSet())
    }

    @Test
    fun theFilesOfTheDocumentAreWholeAndWrittenAsTheEngineWould() {
        val files = blocks("jsonl")
        assertEquals(2, files.size)
        for (file in files) {
            val reading = readProgress(file)
            assertEquals(emptyList(), reading.problems)
            assertEquals(file, writeProgress(reading.logs.map { EventLog(it.header!!, it.events) }))
        }
    }

    /** The object on one line, as it would be in a file. */
    private fun oneLine(block: String) = Json.parseToJsonElement(block).toString()

    @Test
    fun theEventsOfTheDocumentAreWrittenAsTheEngineWould() {
        val (reference, events) = blocks("json").map(::oneLine).run { first() to drop(1) }
        for (event in events) {
            val reading = readEvent(event)
            assertEquals(event, writeEvent(assertNotNull(reading.event, "${reading.problem}: $event")))
        }
        val kinds = events.map { readEvent(it).event!!.fact.kind }.toSet()
        assertEquals(SHAPES.keys, kinds)
        // The reference is that of an answer of the first example.
        val (answer) = readProgress(blocks("jsonl").first()).logs.single().events.filter { it.fact is Fact.Answer }
        assertEquals(EventReferenceValue.read(Json.parseToJsonElement(reference)), answer.reference)
        assertEquals(reference, buildString { EventReferenceValue.write(answer.reference, this) })
    }

    @Test
    fun theFingerprintOfTheExampleIsThatOfItsText() {
        fun fingerprintOf(text: String) = Checksum().apply { text.trimEnd().lines().forEach(::addLine) }.toString()
        val (short, long) = blocks("text", section("## The fingerprint"))
        val (introduction, answer) = readProgress(blocks("jsonl").first()).logs.single().events
        assertEquals("introduction ${introduction.order}\n", short)
        assertEquals((answer.fact as Fact.Answer).fingerprint, fingerprintOf(short))
        assertEquals("00000000", Checksum().toString())
        // The longer one starts with the baseline that the document shows, and its fingerprint is written before it.
        val baseline = readEvent(oneLine(section("### `baseline`").last { it.startsWith("{") })).event!!.fact
        val (due, step) = (baseline as Fact.Baseline).run { due to (step ?: "-") }
        val numbers = baseline.run { "$stability $difficulty $successes $failures" }
        assertEquals("baseline $due $step $numbers", long.lines().first())
        assertTrue(section("## The fingerprint").any { "`${fingerprintOf(long)}`" in it }, fingerprintOf(long))
    }

    @Test
    fun theChecksumOfTheExampleIsThatOfItsAnswer() {
        val lines = section("#### Answers without a device")
        val documented = rows(lines, "Kind", "Fields")
            .associate { (kind, fields) -> codes(kind).single() to codes(fields) }
        assertEquals(SHAPES.mapValues { (_, shape) -> shape.saidNames }.filterValues { it.isNotEmpty() }, documented)
        val (amendment, answer) = blocks("json", lines).map { readEvent(oneLine(it)).event!! }
        val expected = (amendment.fact as Fact.Amendment).answer
        assertTrue(expected.isOf(answer))
        assertEquals(expected.checksum, answer.checksum)
        val line = blocks("text", lines).single().trimEnd()
        assertEquals(expected.checksum, Checksum().apply { addLine(line) }.toString())
    }

    /** A range never reaches what sorts after its void. */
    @Test
    fun theVoidsOfTheDocumentSortAfterWhatTheyName() {
        val voids = blocks("json").drop(1).map { readEvent(oneLine(it)).event!! }.filter { it.fact is Fact.Void }
        assertEquals(2, voids.size)
        for (void in voids) {
            val last = when (val target = (void.fact as Fact.Void).target) {
                is VoidTarget.OneEvent -> target.event.order
                is VoidTarget.Range -> target.order.last
                is VoidTarget.WholeImport -> error("An import has no order")
            }
            assertTrue(void.order > last)
        }
    }

    @Test
    fun everyProblemOfTheCodeIsInTheDocument() {
        val documented = rows(section("## Problems in a file"), "Problem", "What it means").map { it[0] }
        assertEquals(ProgressProblemKind.entries.size, documented.size, "$documented")
    }
}
