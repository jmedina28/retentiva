/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/. */

package retentiva.plan

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import retentiva.course.Course
import retentiva.course.readCourse
import retentiva.progress.Event
import retentiva.progress.Fact
import retentiva.progress.History
import retentiva.progress.SnapshotReader
import retentiva.progress.SnapshotWriter
import retentiva.progress.WholeHistoryNeededException
import retentiva.progress.historyFrom
import retentiva.progress.readEvent
import retentiva.progress.writeTo
import kotlin.math.abs
import kotlin.math.max
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

/*
 * The cases are data, in `src/commonTest/cases`, and the same ones run on the JVM and in JavaScript. Their events are
 * written as in a progress file, without what can be taken for granted.
 */

/** A file of the project, with its path from the root. */
internal expect fun readProjectFile(path: String): String

/** The first moment of a study day. */
private const val START = 1_799_971_200_000

/** What only the cases say of an event: it is not part of it. */
private val OF_THE_CASE = setOf("at", "after", "times", "course")

private val JsonElement.asNumber: Double get() = (this as JsonPrimitive).content.toDouble()
private val JsonElement?.asLong: Long? get() = (this as? JsonPrimitive)?.content?.toLong()

/** The events of a case, each one with its course. A minute goes by between two, unless the case says otherwise. */
private fun eventsOf(case: JsonObject): List<Pair<String, Event>> {
    var time = START
    var order = 0L
    return case["events"].asList.map { it as JsonObject }.flatMap { written ->
        List(written["times"].asLong?.toInt() ?: 1) {
            val at = written["at"].asLong
            time = if (at != null) START + at else time + (written["after"].asLong ?: 60_000)
            // As a device does, although its clock goes back.
            order = if (at != null) time else max(time, order + 1)
            val fields = LinkedHashMap<String, JsonElement>()
            fun usually(name: String, value: Any) {
                if (name !in fields) {
                    fields[name] = if (value is Number) JsonPrimitive(value) else JsonPrimitive("$value")
                }
            }
            for ((name, value) in written) if (name !in OF_THE_CASE) fields[name] = value
            usually("kind", "answer")
            usually("time", time)
            if (order != time) usually("order", order)
            usually("device", "a")
            val kind = fields["kind"].asText
            if (kind in listOf("answer", "introduction", "reading", "activity")) usually("day", time / 86_400_000)
            if (kind == "answer") {
                usually("item", fields.getValue("exercise").asText!!)
                usually("result", "correct")
            }
            val event = readEvent(JsonObject(fields).toString()).event
            assertTrue(event != null && event.fact !is Fact.Unknown, "Not an event: $fields")
            (written["course"].asText ?: "c") to event
        }
    }
}

private fun studied(courses: List<Course>, history: History) = courses.map { StudiedCourse(it, history.log(it.id)) }

private fun Pace.say(course: Course, what: String): List<Double> {
    val words = what.split(" ")
    fun exercise() = course.exercises.single { it.id == words[1] }
    return when (words[0]) {
        "ask" -> listOf(toAsk(exercise(), isRecalled = true), toAsk(exercise(), isRecalled = false))
        "review" -> listOf(toReview(exercise(), words[2].toDouble()))
        "read" -> listOf(toRead(course.readings!!.single { it.id == words[1] }))
        "introduce" -> listOf(toIntroduce(course.items.single { it.id == words[1] }))
        "again" -> listOf(moreTimesAfterFailure)
        else -> error("What is $what?")
    }
}

class PaceCasesTest {
    private val file = Json.parseToJsonElement(readProjectFile("plan/src/commonTest/cases/pace.json")) as JsonObject

    private val courses = (file.getValue("courses") as JsonObject).mapValues { (name, written) ->
        assertTrue(readCourse(written.toString()).course != null, "The course $name cannot be read")
        readCourse(written.toString()).course!!
    }

    @Test
    fun everyCaseHolds() {
        val cases = file["cases"].asList.map { it as JsonObject }
        val failures = cases.mapNotNull { case ->
            val failure = runCatching { check(case) }.exceptionOrNull() ?: return@mapNotNull null
            "- ${case["name"].asText}\n    ${failure.message?.replace("\n", "\n    ") ?: failure}"
        }
        assertEquals("", failures.joinToString("\n"), "${failures.size} of the ${cases.size} cases fail")
    }

    private fun check(case: JsonObject) {
        val own = case["courses"]?.asList?.map { courses.getValue(it.asText!!) } ?: listOf(courses.getValue("c"))
        val events = eventsOf(case)
        val history = History("s")
        for (course in own) history.add(course.id, events.filter { it.first == course.id }.map { it.second })
        if (case["snapshot"] != null) {
            val snapshot = SnapshotWriter().also { history.writeTo(it) }.finish()
            val opened = historyFrom("s", SnapshotReader(snapshot))
            assertFailsWith<WholeHistoryNeededException> { paceOf(studied(own, opened)) }
            return
        }
        // The same events, arriving the other way round and with the courses in another order.
        val again = History("s")
        for ((course, event) in events.asReversed()) again.add(course, listOf(event))
        val pace = paceOf(studied(own, history))
        val other = paceOf(studied(own.asReversed(), again))
        val margin = if (case["exactly"] != null) 0.0 else 1e-9
        for ((what, expected) in case.getValue("expect") as JsonObject) {
            val numbers = if (expected is JsonArray) expected.map { it.asNumber } else listOf(expected.asNumber)
            val said = pace.say(own.first(), what)
            assertTrue(
                said.size == numbers.size && said.indices.all { abs(said[it] - numbers[it]) <= margin },
                "$what is $said and not $numbers",
            )
            assertEquals(said, other.say(own.first(), what), "$what depends on how things arrived")
        }
    }

    @Test
    fun whatMakesNoSenseCannotBeAssumed() {
        val numbers = listOf<Pair<String, (Double) -> AssumedTimes>>(
            "trueFalse" to { AssumedTimes(trueFalse = it) },
            "choice" to { AssumedTimes(choice = it) },
            "severalAnswers" to { AssumedTimes(severalAnswers = it) },
            "shortAnswer" to { AssumedTimes(shortAnswer = it) },
            "sentence" to { AssumedTimes(sentence = it) },
            "spotError" to { AssumedTimes(spotError = it) },
            "selfAssessed" to { AssumedTimes(selfAssessed = it) },
            "gapFill" to { AssumedTimes(gapFill = it) },
            "eachGap" to { AssumedTimes(eachGap = it) },
            "matchOrOrder" to { AssumedTimes(matchOrOrder = it) },
            "eachPart" to { AssumedTimes(eachPart = it) },
            "generated" to { AssumedTimes(generated = it) },
            "external" to { AssumedTimes(external = it) },
            "timesIfFailed" to { AssumedTimes(timesIfFailed = it) },
            "correctionIfRecalled" to { AssumedTimes(correctionIfRecalled = it) },
            "correctionIfFailed" to { AssumedTimes(correctionIfFailed = it) },
            "leastForText" to { AssumedTimes(leastForText = it) },
            "introduction" to { AssumedTimes(introduction = it) },
            "moreTimesAfterFailure" to { AssumedTimes(moreTimesAfterFailure = it) },
        )
        val never = listOf(-1.0, Double.NaN, Double.POSITIVE_INFINITY, Double.NEGATIVE_INFINITY)
        fun refused(name: String, demand: String, number: Double, assume: (Double) -> AssumedTimes) {
            val said = assertFailsWith<IllegalArgumentException>("$name = $number") { assume(number) }.message!!
            assertTrue(said.startsWith("$name must be") && demand in said, said)
        }
        for ((name, assume) in numbers) {
            for (number in never) refused(name, "0 or more", number, assume)
            // A 0 is accepted.
            assertEquals(180.0, assume(0.0).wordsPerMinute)
        }
        for (number in never + 0.0) refused("wordsPerMinute", "above 0", number) { AssumedTimes(wordsPerMinute = it) }
        AssumedTimes(wordsPerMinute = 0.5)
    }

    /** The table of the characters is a shortcut: it has to say what the ranges say. */
    @Test
    fun everyCharacterIsWhatItsRangeSays() {
        val others = (0..0xFFFF).filter { kindOf(it) != kindInRanges(it) }
        assertEquals(emptyList(), others)
        // Those of two places: a Chinese character, a face and a mathematical letter.
        assertEquals(listOf(3, 2, 0), listOf(0x2000B, 0x1F600, 0x1D400).map { kindOf(it).toInt() })
    }

    @Test
    fun anAppCanAssumeOtherTimes() {
        val course = courses.getValue("c")
        fun exercise(id: String) = course.exercises.single { it.id == id }
        val assumed = AssumedTimes(trueFalse = 4.0, correctionIfRecalled = 1.0, moreTimesAfterFailure = 2.0)
        val pace = paceOf(emptyList(), assumed)
        assertEquals(5.0, pace.toAsk(exercise("tf"), isRecalled = true))
        assertEquals(25.0, pace.toAsk(exercise("tf"), isRecalled = false))
        assertEquals(2.0, pace.moreTimesAfterFailure)
        assertEquals(20.0, pace.toReview(exercise("tf"), 0.5))
        // What nothing is assumed to take is not measured, instead of dividing by nothing.
        val history = History("s")
        val events = eventsOf(Json.parseToJsonElement(
            """{ "events": [{ "exercise": "tf", "milliseconds": 8000, "sessionStart": 1 },
                { "exercise": "tf", "milliseconds": 8000, "sessionStart": 1 }] }""",
        ) as JsonObject)
        history.add("c", events.map { it.second })
        val none = AssumedTimes(correctionIfRecalled = 0.0)
        assertEquals(8.0, paceOf(studied(listOf(course), history), none).toAsk(exercise("tf"), isRecalled = true))
    }
}
