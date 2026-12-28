/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/. */

package retentiva.memory

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import retentiva.course.Course
import retentiva.course.readCourse
import retentiva.course.validate
import retentiva.progress.Event
import retentiva.progress.History
import retentiva.progress.NEVER
import kotlin.test.Test
import kotlin.test.assertEquals

class CalendarCasesTest {
    /** The course of a case, with what it does not say. */
    private fun courseOf(case: JsonObject): Course {
        val items = case["items"] ?: JsonArray(listOf(JsonObject(mapOf("id" to JsonPrimitive("p")))))
        val exercises = items.asList.map {
            JsonObject(mapOf(
                "id" to JsonPrimitive("${(it as JsonObject)["id"].asText}-1"), "item" to it.getValue("id"),
                "type" to JsonPrimitive("self-assessed"), "level" to JsonPrimitive("recall"),
                "prompt" to JsonPrimitive("?"), "answer" to JsonPrimitive("!"),
            ))
        }
        val fields = mapOf("format" to JsonPrimitive(1), "id" to JsonPrimitive("c"), "name" to JsonPrimitive("C")) +
            listOf("version", "rules", "sections", "readings", "changes")
                .mapNotNull { name -> case[name]?.let { name to it } } +
            mapOf("items" to items, "exercises" to JsonArray(exercises))
        val reading = readCourse(JsonObject(fields).toString())
        return checkNotNull(reading.course) { "The course of the case cannot be read: ${validate(reading)}" }
    }

    private fun eventsOf(list: JsonElement?): List<Event> = list.asList.map { Device.read(it.toString()) }

    /** What a case expects of an item, and the same fields of what there is. */
    private fun compare(expected: JsonElement, state: ItemState?, what: String) {
        if (expected is JsonNull) return assertEquals(null, state, what)
        val actual = checkNotNull(state) { "$what: nothing is known" }
        val fields = mapOf(
            "due" to if (actual.due == NEVER) "never" else actual.due, "isAnswered" to actual.isAnswered,
            "isMastered" to actual.isMastered, "isFailing" to actual.isFailing, "isExcluded" to actual.isExcluded,
            "memorySpan" to actual.memorySpan, "level" to actual.level.name, "step" to actual.step,
            "lastDay" to actual.lastDay, "firstSeen" to actual.firstSeen, "successes" to actual.successes,
            "failures" to actual.failures,
        )
        val names = (expected as JsonObject).keys
        assertEquals(
            names.associateWith { (expected.getValue(it) as JsonPrimitive).content },
            names.associateWith { fields.getValue(it).toString() }, what,
        )
    }

    /** What is sampled is what the model was tried on, and nothing that the replay leaves out. */
    @Test
    fun theAnswersThatSayHowWellItWasExpectedAreThoseOfTheCases() = runCases("predictions.json") { case ->
        val syllabus = courseOf(case).syllabus()
        val events = eventsOf(case["events"])
        for (inOrder in listOf(events, events.reversed())) {
            val history = History("s").apply { add("c", inOrder) }
            val actual = ReviewCalendar(history, "c", syllabus).predictions()
                .map { "${it.item} ${it.day} ${if (it.isRecalled) "recalled" else "failed"}" }
            assertEquals(case.getValue("predictions").asList.map { it.asText }, actual)
        }
    }

    /** Each case says when its items come back, and why. The days were computed apart, with the published formulas. */
    @Test
    fun theItemsComeBackWhenTheCasesSay() = runCases("calendar.json") { case ->
        val syllabus = courseOf(case).syllabus()
        val events = eventsOf(case["events"])
        val study = eventsOf(case["study"])
        fun check(calendar: ReviewCalendar, how: String) {
            for ((item, expected) in case.getValue("expect") as JsonObject) {
                compare(expected, calendar.state(item), "$item, $how")
            }
            val own = calendar.historyOf("p")
            case["effects"]?.let { effects ->
                assertEquals(effects.asList.map { it.asText }, own.map { it.effect.name }, "Effects, $how")
            }
            case["fingerprints"]?.let { fingerprints ->
                val known = own.filter { it.effect == Effect.CHANGED }.map { it.fingerprint }
                assertEquals(fingerprints.asList.map { it.asText }, known, "Fingerprints, $how")
            }
        }
        val history = History("s").apply { add(null, study); add("c", events) }
        check(ReviewCalendar(history, "c", syllabus), "from the beginning")
        for ((how, inOrder) in listOf("as they happened" to events, "from the last one" to events.reversed())) {
            val another = History("s")
            val calendar = ReviewCalendar(another, "c", syllabus)
            for (event in inOrder) calendar.update(another.add("c", listOf(event)))
            calendar.update(another.add(null, study))
            check(calendar, "one by one, $how")
        }
    }
}
