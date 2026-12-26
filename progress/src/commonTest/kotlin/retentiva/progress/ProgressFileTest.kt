/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/. */

package retentiva.progress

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
import kotlin.test.assertTrue

class ProgressFileTest {
    /** The logs as they were read, ready to be written. */
    private fun ProgressReading.asWritten() = logs.map { EventLog(it.header!!, it.events) }

    @Test
    fun aFileIsWrittenBackCharacterByCharacter() {
        val reading = readProgress(COMPLETE)
        assertEquals(emptyList(), reading.problems)
        assertTrue(reading.isWhole)
        val written = writeProgress(reading.asWritten())
        for ((n, lines) in COMPLETE.lines().zip(written.lines()).withIndex()) {
            assertEquals(lines.first, lines.second, "Line ${n + 1}")
        }
        assertEquals(COMPLETE, written)
        assertTrue(reading.logs.flatMap { it.events }.none { it.fact is Fact.Unknown || it.unknownFields.isNotEmpty() })
    }

    /** If somebody adds a field to the format and not to the sample, nobody checks that it is read. */
    @Test
    fun theCompleteFileUsesEveryFieldAndEveryValue() {
        val used = mutableSetOf<String>()
        fun collect(value: JsonElement) {
            when (value) {
                is JsonObject -> { used += value.keys; value.values.forEach(::collect) }
                is JsonArray -> value.forEach(::collect)
                else -> used += value.asText.orEmpty()
            }
        }
        val lines = COMPLETE.trimEnd().lines().map { Json.parseToJsonElement(it) as JsonObject }
        lines.forEach(::collect)
        val values = AnswerResult.entries.map { it.written } + SessionKind.entries.map { it.written }
        assertEquals(emptySet(), values.toSet() - SessionKind.DAILY.written - used)
        for (shape in SHAPES.values) {
            val own = lines.filter { it["kind"].asText == shape.kind }.flatMap { it.keys }.toSet()
            assertEquals(emptySet(), shape.names - own, shape.kind)
        }
        assertEquals(emptySet(), CommonShape.names - lines.filter { "kind" in it }.flatMap { it.keys }.toSet())
        assertEquals(emptySet(), HeaderShape.names - lines.filter { "format" in it }.flatMap { it.keys }.toSet())
    }

    @Test
    fun whatIsWrongWithAFileIsReportedAndTheRestIsRead() = runCases("files.json") { case ->
        val reading = readProgress(case.text("text"))
        assertEquals(case.texts("problems"), reading.problems.map { "${it.kind} ${it.line}" }, "${reading.problems}")
        val logs = reading.logs.map { log ->
            val header = log.header?.run { "$study ${course ?: "-"}" } ?: "? ?"
            "$header ${log.events.size} ${if (log.isWhole) "whole" else "no"}"
        }
        assertEquals(case.texts("logs"), logs)
        assertEquals(case.isTrue("isWhole"), reading.isWhole)
        val damaged = reading.problems.count { it.kind == ProgressProblemKind.DAMAGED_EVENT }
        assertEquals(damaged, reading.logs.sumOf { it.damagedEvents })
    }

    /** It is not a problem of the file, so it has to be asked. */
    @Test
    fun aFileSaysThatTheProgramHasToBeUpdated() {
        fun reading(events: String) = readProgress("{\"format\":1,\"study\":\"s\"}\n$events").logs.single()
        val newer = """{"kind":"badge","time":1}"""
        assertTrue(reading(newer).needsUpdate)
        assertFalse(reading(newer.replace("}", ",\"skippable\":true}")).needsUpdate)
        assertFalse(readProgress(COMPLETE).logs.any { it.needsUpdate })
    }

    /** A power cut, or a full disk. What was written before is still there, and nobody takes the file for whole. */
    @Test
    fun aFileCutAnywhereGivesWhatItHas() {
        val all = readProgress(COMPLETE).logs.flatMap { it.events }
        for (length in 0 until COMPLETE.length - 1) {
            val reading = readProgress(COMPLETE.take(length))
            assertFalse(reading.isWhole, "Cut at $length")
            val events = reading.logs.flatMap { it.events }
            assertEquals(all.take(events.size), events, "Cut at $length")
            val finished = COMPLETE.take(length).split('\n').dropLast(1).count { it.startsWith("{\"kind\"") }
            assertTrue(events.size >= finished, "Cut at $length")
        }
        assertTrue(readProgress(COMPLETE.dropLast(1)).isWhole)
    }

    /** A damaged disk, or a file changed by hand. */
    @Test
    fun aFileWithAnyOtherCharacterIsNotTakenForWhole() {
        val others = listOf('0', ' ', '}', '"')
        for (n in 0 until COMPLETE.length - 1) {
            val other = others[n % others.size].takeIf { it != COMPLETE[n] } ?: 'x'
            assertFalse(readProgress(COMPLETE.replaceRange(n, n + 1, "$other")).isWhole, "\"$other\" at $n")
        }
    }

    @Test
    fun noMessageQuotesTheHistory() {
        val secret = "secret"
        val right = mapOf("kind" to "answer", "item" to secret, "exercise" to secret, "result" to "correct")
            .mapValues { JsonPrimitive(it.value) } + mapOf("time" to JsonPrimitive(1), "day" to JsonPrimitive(1))
        assertEquals(null, readEvent(JsonObject(right).toString()).problem)
        val wrong = JsonArray(listOf(JsonPrimitive(secret)))
        val fields = right.keys - "kind" + CommonShape.names - "extra" + "due" + "parts" + "targetRetention" + "hints"
        val lines = fields.map { field ->
            JsonObject(right + (field to if (field == "origin") JsonPrimitive(secret) else wrong)).toString()
        }
        val (header, event) = COMPLETE.lines()
        val file = listOf(header, event) + lines + secret + "{\"format\":1,\"study\":[\"$secret\"]}"
        val problems = readProgress(file.joinToString("\n")).problems
        // One for each line and, besides, two logs that nobody closes.
        assertEquals(lines.size + 4, problems.size, "$problems")
        for (problem in problems) assertFalse(secret in problem.message, problem.message)
    }

    @Test
    fun aFileWithTooManyProblemsListsTheFirstOnes() {
        val header = """{"format":1,"study":"s"}"""
        val reading = readProgress(header + "\n{".repeat(5000))
        assertEquals(1000, reading.problems.size)
        assertEquals(5000, reading.logs.single().damagedEvents)
        assertFalse(reading.isWhole)
        // And it is still known that it is from a newer version.
        val newer = readProgress(header + "\n{".repeat(5000) + "\n{\"format\":2}")
        assertEquals(ProgressProblemKind.NEWER_FORMAT, newer.problems.single().kind)
    }

    @Test
    fun whatCouldNotBeReadAgainIsNotWritten() {
        assertFailsWith<IllegalArgumentException> { writeProgress(emptyList()) }
        assertFailsWith<IllegalArgumentException> { writeProgress(EventLog(LogHeader(""), emptyList())) }
        assertFailsWith<IllegalArgumentException> { writeProgress(EventLog(LogHeader("s", course = ""), emptyList())) }
        val log = EventLog(LogHeader("s"), listOf(Event(1, Fact.Withdrawal(""))))
        val message = assertFailsWith<IllegalArgumentException> { writeProgress(log) }.message
        assertContains(message.orEmpty(), "\"exercise\" cannot be written")
    }

    @Test
    fun everyDevicePutsAnEventInTheSameMonth() {
        val times = mapOf(
            0L to "1970-01", -1L to "1969-12", 1_800_000_000_000 to "2027-01", 1_801_439_999_999 to "2027-01",
            1_801_440_000_000 to "2027-02", 951_782_400_000 to "2000-02", 951_868_800_000 to "2000-03",
            4_107_542_399_999 to "2100-02", 4_107_542_400_000 to "2100-03", 1_835_395_200_000 to "2028-02",
            1_861_919_999_999 to "2028-12", -62_167_219_200_000 to "0000-01", -62_167_219_200_001 to "-0001-12",
            8_640_000_000_000_000 to "275760-09", -8_640_000_000_000_000 to "-271821-04",
        )
        for ((time, month) in times) assertEquals(month, monthOf(time), "$time")
        // Day by day for more than four hundred years: the month is the same or the next one.
        var before = "1969-12"
        for (day in 0L..150_000L) {
            val month = monthOf(day * 86_400_000)
            if (month == before) continue
            val (year, number) = before.split('-').map { it.toInt() }
            val next = if (number == 12) "${year + 1}-01" else "$year-${(number + 1).toString().padStart(2, '0')}"
            assertEquals(next, month)
            before = month
        }
        assertEquals("2380-09", before)
    }

    /** The checksum is a standard one, and these values come from its definition and from other programs. */
    @Test
    fun theChecksumIsTheUsualCrc32() {
        fun of(vararg lines: String) = Checksum().apply { for (line in lines) addLine(line) }.toString()
        assertEquals("00000000", Checksum().toString())
        assertEquals("32d70693", of(""))
        assertEquals("e0117757", of("123456789"))
        assertEquals("d3f9ee10", of("a", "ñ€😀"))
        assertEquals(of("a\uFFFDb"), of("a${HALF_A_CHARACTER}b"))
        assertEquals(of("\uFFFD"), of(HALF_A_CHARACTER))
        assertEquals(of("b"), Checksum().apply { addLine("abc", 1, 2) }.toString())
    }
}
