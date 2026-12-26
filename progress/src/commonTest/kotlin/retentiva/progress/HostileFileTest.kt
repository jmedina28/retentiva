/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/. */

package retentiva.progress

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds
import kotlin.time.measureTimedValue

/**
 * Files of several megabytes made to take forever, or all the memory. Each one takes much less than the limit, which is
 * for a busy computer.
 */
class HostileFileTest {
    private val header = """{"format":1,"study":"s"}"""

    private fun soon(what: String, text: String): ProgressReading {
        val (reading, time) = measureTimedValue { readProgress(text) }
        println("$what: ${text.length / 1000} thousand characters in ${time.inWholeMilliseconds} ms")
        assertTrue(time < 10.seconds, "$what took $time")
        assertFalse(reading.isWhole, what)
        return reading
    }

    /** Texts that are stored in the same place in a table, in Java and in Kotlin for JavaScript. */
    private fun sameHash(count: Int): List<String> =
        List(count) { n -> n.toString(2).padStart(10, '0').map { if (it == '0') "Aa" else "BB" }.joinToString("") }

    @Test
    fun aFileFullOfNothing() {
        val files = mapOf(
            "Braces" to "{".repeat(5_000_000),
            "Lines" to "x\n".repeat(2_000_000),
            "Blanks" to " \n".repeat(2_000_000),
            "A blank line" to " ".repeat(5_000_000),
        )
        for ((what, text) in files) {
            assertEquals(ProgressProblemKind.NOT_PROGRESS, soon(what, text).problems.single().kind)
        }
    }

    @Test
    fun aFileWithMillionsOfDamagedEvents() {
        val damaged = "\n{\"a\"}"
        assertEquals(1_000_000, soon("Damaged events", header + damaged.repeat(1_000_000)).logs.single().damagedEvents)
        val almost = "\n{\"kind\":\"answer\",\"time\":1}"
        assertEquals(200_000, soon("Incomplete events", header + almost.repeat(200_000)).logs.single().damagedEvents)
    }

    @Test
    fun aFileWithThousandsOfLogs() {
        assertEquals(200_000, soon("Headers", "$header\n".repeat(200_000)).logs.size)
        val part = """{"format":1,"study":"s","part":1,"parts":2147483647}"""
        assertEquals(100_000, soon("Parts", "$part\n".repeat(100_000)).logs.size)
    }

    @Test
    fun listsInsideListsDoNotExhaustTheStack() {
        fun event(extra: String) = "\n{\"kind\":\"badge\",\"time\":1,\"extra\":$extra}"
        assertEquals(1, soon("Lists", header + event("[".repeat(3_000_000))).logs.single().damagedEvents)
        assertEquals(1, soon("Objects", header + event("{\"a\":".repeat(1_000_000))).logs.single().damagedEvents)
        val deepest = event("[".repeat(200) + "]".repeat(200))
        assertEquals(10_000, soon("The deepest lists", header + deepest.repeat(10_000)).logs.single().events.size)
        assertEquals(1, readProgress(header + event("[".repeat(201) + "]".repeat(201))).logs.single().damagedEvents)
    }

    @Test
    fun namesChosenToBeStoredInTheSamePlace() {
        val names = sameHash(990)
        assertEquals(1, names.map { it.hashCode() }.toSet().size)
        val fields = names.joinToString(",") { "\"$it\":0" }
        val inTheEvent = "\n{\"kind\":\"badge\",\"time\":1,$fields}"
        val inside = "\n{\"kind\":\"badge\",\"time\":1,\"extra\":{$fields}}"
        val inAReference = "\n{\"kind\":\"void\",\"time\":1,\"event\":{\"kind\":\"badge\",\"time\":1,$fields}}"
        val lines = mapOf(
            "Fields of an event" to inTheEvent,
            "Fields of its data" to inside,
            "Fields of a reference" to inAReference,
        )
        for ((what, line) in lines) {
            assertEquals(100, soon(what, header + line.repeat(100)).logs.single().events.size)
        }
        val twice = inTheEvent.dropLast(1) + ",\"${names.last()}\":0}"
        assertEquals(100, soon("A field twice", header + twice.repeat(100)).logs.single().damagedEvents)
        // One more than the limit.
        val many = "\n{\"kind\":\"badge\",\"time\":1," + sameHash(999).joinToString(",") { "\"$it\":0" } + "}"
        assertEquals(1, readProgress(header + many).logs.single().damagedEvents)
    }

    @Test
    fun valuesThatNeverEnd() {
        val number = "9".repeat(3_000_000)
        for (value in listOf(number, "0.$number", "\"${"\\u0041".repeat(500_000)}\"", "\"${"a".repeat(3_000_000)}\"")) {
            val event = """{"kind":"answer","time":1,"item":"a","exercise":"b","day":1,"result":"easy","due":$value}"""
            soon("A value of ${value.length} characters", "$header\n$event")
        }
        val list = "\n{\"kind\":\"reset\",\"time\":1,\"items\":[${"\"a\",".repeat(1_000_000)}\"a\"]}"
        assertEquals(1, soon("A long list", header + list).logs.single().events.size)
    }
}
