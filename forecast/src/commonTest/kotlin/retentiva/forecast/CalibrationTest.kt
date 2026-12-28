/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/. */

package retentiva.forecast

import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import retentiva.memory.openSnapshot
import retentiva.memory.writeSnapshot
import retentiva.progress.WholeHistoryNeededException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull

class CalibrationTest {
    private fun compare(expected: JsonElement, rival: Rival, what: String) {
        val (answers, loss, lossOfTheEngine, outcome) = expected.asList
        assertEquals(answers.asInt, rival.answers, "Answers of $what")
        assertClose(loss.asNumber, rival.loss, "Loss of $what")
        assertClose(lossOfTheEngine.asNumber, rival.lossOfTheEngine, "Loss of the engine against $what")
        assertEquals(outcome.asText, rival.outcome.name, "Outcome of $what")
    }

    private fun compare(expected: JsonObject, actual: Calibration) {
        for ((name, value) in expected) when (name) {
            "answers" -> assertEquals(value.asInt, actual.answers, name)
            "expected" -> assertClose(value.asNumber, actual.expected, name)
            "recalled" -> assertClose(value.asNumber, actual.recalled, name)
            "bands" -> {
                val bands = value.asList.map { band -> band.asList.map { it.asNumber } }
                assertEquals(bands.size, actual.bands.size, name)
                for ((wanted, band) in bands.zip(actual.bands)) {
                    val found = listOf(band.from, band.to, band.answers.toDouble(), band.expected, band.recalled)
                    wanted.zip(found).forEach { (one, other) -> assertClose(one, other, "Band from ${wanted[0]}") }
                }
            }
            "withoutFactor" -> compare(value, actual.withoutFactor, name)
            "ownRate" -> compare(value, actual.ownRate, name)
            "againstWithoutFactor" -> assertEquals(value.asText, actual.withoutFactor.outcome.name, name)
            "againstOwnRate" -> assertEquals(value.asText, actual.ownRate.outcome.name, name)
            else -> error("Nothing is called $name")
        }
    }

    @Test
    fun whatWasExpectedIsComparedAsTheCasesSay() = runCases("calibration.json") { case ->
        compare(case.getValue("expect") as JsonObject, calibrationOf(calendarsOf(case)))
    }

    /** With other calendars in another order, the sums are the same, to the last digit. */
    @Test
    fun theOrderOfTheCoursesDoesNotChangeTheSums() {
        fun answers(vararg days: Pair<String, Int>) = days.flatMap { (item, day) ->
            listOf(eventOf(item, 0, "+"), eventOf(item, day, "+", arrived = 50))
        }
        // With three tenths, one and two, the order in which the last two are added changes the last digit.
        val one = calendarOf(answers("a" to 30, "b" to 10), "one")
        val two = calendarOf(answers("b" to 20), "two")
        val expected = (0.3 + 0.1 + 0.2) / 3
        assertEquals(expected.toRawBits(), calibrationOf(listOf(one, two)).expected.toRawBits())
        assertEquals(expected.toRawBits(), calibrationOf(listOf(two, one)).expected.toRawBits())
    }

    /** All the courses are added up in the logical order, and not one course after another. */
    @Test
    fun theAnswersOfAllTheCoursesAreInTheOrderInWhichTheyWereGiven() {
        fun answers(item: String, day: Int, arrived: Int) =
            listOf(eventOf(item, 0, "+"), eventOf(item, day, "+", arrived = arrived))
        val one = calendarOf(answers("a", 30, 40) + answers("c", 20, 60), "one")
        val two = calendarOf(answers("b", 10, 50), "two")
        assertEquals(((0.3 + 0.1 + 0.2) / 3).toRawBits(), calibrationOf(listOf(one, two)).expected.toRawBits())
    }

    @Test
    fun itNeedsTheWholeHistory() {
        val calendar = calendarOf(listOf(eventOf("a", 0, "+"), eventOf("a", 90, "+")))
        val text = writeSnapshot(listOf(calendar), "m")
        val courses = mapOf("c" to AnyItem(emptySet(), emptySet()))
        val saved = assertNotNull(openSnapshot(text, "s", courses, Straight()))
        assertFailsWith<WholeHistoryNeededException> { calibrationOf(listOf(saved.calendars.getValue("c"))) }
        assertEquals(1, calibrationOf(listOf(calendar)).answers)
    }
}
