/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/. */

package retentiva.forecast

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import retentiva.memory.MemoryModel
import retentiva.memory.MemoryState
import retentiva.memory.Rating
import retentiva.memory.ReviewCalendar
import retentiva.memory.ScheduleRules
import retentiva.memory.Syllabus
import retentiva.memory.SyllabusItem
import retentiva.progress.AnswerResult
import retentiva.progress.Event
import retentiva.progress.Fact
import retentiva.progress.History
import kotlin.math.abs
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/*
 * The cases are data, in `src/commonTest/cases`, and the same ones run on the JVM and in JavaScript. The answers of a
 * course are lines of "item day mark", with the personal factor after it if it is not 1, and "t" and a day if the
 * answer arrived on another one. The marks are + correct, - incorrect, * easy, x set aside and o taken back. An object
 * stands for many answers: `items` items of a `group`, each answered once and then `times` more, every `gap` days, of
 * which `recalled` are so many out of so many. With `then`, each gets that mark one more time at the end.
 */

/** A file of the project, with its path from the root. */
internal expect fun readProjectFile(path: String): String

/**
 * A memory model with which a case can say what is expected: a hundredth of the days since the last answer, times the
 * factor. An easy answer makes the item last twenty times more, so that it is mastered.
 */
internal class Straight : MemoryModel {
    override val name: String get() = "straight"
    override fun first(rating: Rating) = MemoryState(if (rating == Rating.EASY) 20.0 else 1.0, 5.0)
    override fun next(before: MemoryState, days: Int, rating: Rating) = first(rating)
    override fun recall(stability: Double, days: Int): Double = minOf(1.0, days * stability / 100)
    override fun interval(stability: Double, retention: Double, longest: Int): Int =
        minOf(longest, maxOf(1, stability.toInt()))
    override fun recallAfter(times: Double): Double = 0.9
    override fun timesUntil(recall: Double): Double = 1.0
}

/** A course with any item: in no section, or in one with a fixed schedule. */
internal class AnyItem(private val fixed: Set<String>, private val retired: Set<String>) : Syllabus {
    override fun find(item: String) =
        SyllabusItem(if (item in fixed) "fixed" else null, isRetired = item in retired)
    override fun parentOf(section: String): String? = null
    override fun rulesOf(section: String?) = ScheduleRules(steps = if (section == null) null else listOf(2, 10))
}

internal const val DAY = 86_400_000L
private const val FIRST_DAY = 20_000

/** Each item is as if answered on its own device, so that two of them can have the same time. */
internal fun eventOf(item: String, day: Int, mark: String, factor: Double? = null, arrived: Int = day): Event {
    val fact = when (mark) {
        "x", "o" -> Fact.Exclusion(item, mark == "x")
        else -> {
            val result = when (mark) {
                "+" -> AnswerResult.CORRECT
                "*" -> AnswerResult.EASY
                "-" -> AnswerResult.INCORRECT
                else -> error("No mark $mark")
            }
            Fact.Answer(item, "$item-1", FIRST_DAY + day, result, personalFactor = factor)
        }
    }
    return Event((FIRST_DAY + arrived) * DAY, fact, device = item)
}

private fun eventOf(line: String): Event {
    val words = line.split(' ')
    val day = words[1].toInt()
    val arrived = words.drop(3).find { it.startsWith('t') }?.drop(1)?.toInt() ?: day
    return eventOf(words[0], day, words[2], words.drop(3).find { !it.startsWith('t') }?.toDouble(), arrived)
}

private fun eventsOf(group: JsonObject): List<Event> {
    fun number(name: String) = group.getValue(name).asInt
    val times = number("times")
    val (recalled, outOf) = group.getValue("recalled").asList.map { it.asInt }
    val factor = group["factor"]?.asNumber
    return (0 until number("items")).flatMap { n ->
        val item = group.getValue("group").asText + n
        val last = group["then"].asText?.let { eventOf(item, (times + 1) * number("gap"), it, factor) }
        listOfNotNull(eventOf(item, 0, "+", factor), last) + (1..times).map { k ->
            val which = n * times + k - 1
            val isRecalled = (which + 1) * recalled / outOf > which * recalled / outOf
            eventOf(item, k * number("gap"), if (isRecalled) "+" else "-", factor)
        }
    }
}

internal fun calendarOf(
    events: List<Event>,
    course: String = "c",
    syllabus: Syllabus = AnyItem(emptySet(), emptySet()),
): ReviewCalendar {
    val history = History("s")
    history.add(course, events)
    return ReviewCalendar(history, course, syllabus, Straight())
}

/** The calendars of the courses of a case. */
internal fun calendarsOf(case: JsonObject): List<ReviewCalendar> {
    fun names(field: String) = case[field].asList.map { it.asText!! }.toSet()
    val syllabus = AnyItem(names("fixed"), names("retired"))
    return (case.getValue("courses") as JsonObject).map { (course, answers) ->
        val events = answers.asList.flatMap { one ->
            if (one is JsonObject) eventsOf(one) else listOf(eventOf(one.asText!!))
        }
        calendarOf(events, course, syllabus)
    }
}

internal val JsonElement?.asText: String? get() = (this as? JsonPrimitive)?.takeIf { it.isString }?.content
internal val JsonElement.asNumber: Double get() = (this as JsonPrimitive).content.toDouble()
internal val JsonElement.asInt: Int get() = (this as JsonPrimitive).content.toInt()
internal val JsonElement?.asList: List<JsonElement> get() = (this as? JsonArray).orEmpty()

/** The numbers of the cases were worked out apart, and the last digits of a computer are not theirs. */
internal fun assertClose(expected: Double, actual: Double, what: String = "") =
    assertTrue(abs(expected - actual) <= 1e-9 * maxOf(abs(expected), 1e-3), "$what: $expected, but it is $actual")

/** Runs every case of a file and reports all those that fail, not only the first one. */
internal fun runCases(file: String, test: (JsonObject) -> Unit) {
    val text = readProjectFile("forecast/src/commonTest/cases/$file")
    val cases = Json.parseToJsonElement(text).asList.map { it as JsonObject }
    val failures = cases.mapNotNull { case ->
        val failure = runCatching { test(case) }.exceptionOrNull() ?: return@mapNotNull null
        "- ${case["name"].asText}\n    ${failure.message?.replace("\n", "\n    ") ?: failure}"
    }
    assertEquals("", failures.joinToString("\n"), "${failures.size} of the ${cases.size} cases in $file fail")
}
