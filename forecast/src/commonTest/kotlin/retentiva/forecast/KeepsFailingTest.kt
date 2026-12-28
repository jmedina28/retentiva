/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/. */

package retentiva.forecast

import retentiva.memory.openSnapshot
import retentiva.memory.writeSnapshot
import retentiva.progress.WholeHistoryNeededException
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class KeepsFailingTest {
    @Test
    fun whatResistsIsWhatTheCasesSay() = runCases("keeps-failing.json") { case ->
        val actual = keepsFailing(calendarsOf(case).single())
        case["items"]?.let { items -> assertEquals(items.asList.map { it.asText }, actual.map { it.item }) }
        case["expect"]?.let { expect ->
            assertEquals(expect.asList.size, actual.size, "How many")
            for ((wanted, found) in expect.asList.zip(actual)) {
                val (item, answers, failures, expected, chance) = wanted.asList
                assertEquals(
                    listOf(item.asText, answers.asInt, failures.asInt),
                    listOf(found.item, found.answers, found.failures),
                )
                assertClose(expected.asNumber, found.expected, "Expected failures of ${found.item}")
                assertClose(chance.asNumber, found.chance, "Chance of ${found.item}")
            }
        }
    }

    /** With the same probability in every answer, the chance is that of the binomial distribution. */
    @Test
    fun aThousandAnswersOfAnItem() {
        // Each is answered ninety days after the one before, so nine out of ten are expected to be recalled.
        val events = listOf(eventOf("a", 0, "+")) +
            (1..1000).map { eventOf("a", 90 * it, if (it % 5 == 0) "-" else "+") }
        val found = keepsFailing(calendarOf(events)).single()
        assertEquals(1000 to 200, found.answers to found.failures)
        assertClose(100.0, found.expected, "Expected")
        var term = 1.0
        repeat(1000) { term *= 0.9 }
        var chance = 0.0
        for (failures in 0..1000) {
            if (failures >= 200) chance += term
            term *= (1000 - failures) / (failures + 1.0) / 9
        }
        assertClose(chance, found.chance, "Chance")
    }

    /** With many items, some are failed a lot by luck, and that says nothing about them. */
    @Test
    fun whatIsFailedAsExpectedIsNotShown() {
        val random = Random(7)
        val events = (0 until 300).flatMap { item ->
            listOf(eventOf("p$item", 0, "+")) +
                (1..20).map { eventOf("p$item", 85 * it, if (random.nextDouble() < 0.15) "-" else "+") }
        }
        val calendar = calendarOf(events)
        // Some of them, looked at on their own, would seem to resist.
        val alone = (0 until 300).count { item ->
            keepsFailing(calendarOf(events.subList(21 * item, 21 * item + 21))).isNotEmpty()
        }
        assertTrue(alone > 3, "$alone")
        assertEquals(emptyList(), keepsFailing(calendar).map { it.item })
    }

    @Test
    fun itNeedsTheWholeHistory() {
        val calendar = calendarOf(listOf(eventOf("a", 0, "+"), eventOf("a", 90, "-"), eventOf("a", 180, "-")))
        val text = writeSnapshot(listOf(calendar), "m")
        val courses = mapOf("c" to AnyItem(emptySet(), emptySet()))
        val saved = assertNotNull(openSnapshot(text, "s", courses, Straight()))
        assertFailsWith<WholeHistoryNeededException> { keepsFailing(saved.calendars.getValue("c")) }
        assertEquals(listOf("a"), keepsFailing(calendar).map { it.item })
    }
}
