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
import retentiva.course.Exercise
import retentiva.course.Item
import retentiva.course.Reading
import retentiva.course.readCourse
import retentiva.memory.ReviewCalendar
import retentiva.memory.Workload
import retentiva.memory.syllabus
import retentiva.progress.AnswerResult
import retentiva.progress.Event
import retentiva.progress.Fact
import retentiva.progress.History
import retentiva.progress.SessionKind
import kotlin.test.assertEquals

internal const val DAY = 86_400_000L

internal val JsonElement?.asText: String? get() = (this as? JsonPrimitive)?.takeIf { it.isString }?.content
internal val JsonElement.asInt: Int get() = (this as JsonPrimitive).content.toInt()
internal val JsonElement?.asList: List<JsonElement> get() = (this as? JsonArray).orEmpty()
internal val JsonElement?.asObject: JsonObject get() = this as? JsonObject ?: JsonObject(emptyMap())

/** Runs every case of a file and reports all those that fail, not only the first one. */
internal fun runCases(file: String, test: (JsonObject) -> Unit) {
    val text = readProjectFile("plan/src/commonTest/cases/$file")
    val cases = Json.parseToJsonElement(text).asList.map { it as JsonObject }
    val failures = cases.mapNotNull { case ->
        val failure = runCatching { test(case) }.exceptionOrNull() ?: return@mapNotNull null
        "- ${case["name"].asText}\n    ${failure.message?.replace("\n", "\n    ") ?: failure}"
    }
    assertEquals("", failures.joinToString("\n"), "${failures.size} of the ${cases.size} cases in $file fail")
}

/**
 * Times that are easy to add up: half a minute to recall something and a minute if it is not recalled, and nothing for
 * the correction if it is not said. An exercise whose `context` is a number takes those seconds, and so does a reading.
 */
internal class RoundTimes(private val correction: Double = 0.0) : TimeEstimates {
    override val moreTimesAfterFailure: Double get() = 0.0
    override fun toCorrect(isRecalled: Boolean) = correction
    override fun toAsk(exercise: Exercise, isRecalled: Boolean): Double =
        (exercise.context?.toDouble() ?: 30.0) * if (isRecalled) 1 else 2

    override fun toAskFirst(exercise: Exercise, recall: Double): Double = toAsk(exercise, isRecalled = true)
    override fun toRead(reading: Reading): Double = reading.context?.toDouble() ?: 60.0
    override fun toIntroduce(item: Item): Double = 10.0
}

/**
 * A course written in few words. An item is its name, or an object that says what is not usual: `exercises` has the
 * level of each one, and by default there is one of each of the first three.
 */
internal fun smallCourse(short: JsonObject): Course {
    val levels = listOf("recognize", "complete", "recall")
    val items = short["items"].asList.map { it as? JsonObject ?: JsonObject(mapOf("id" to it)) }
    val exercises = items.flatMap { item ->
        val own = item["exercises"]?.asList ?: levels.map(::JsonPrimitive)
        own.mapIndexed { n, one ->
            val fields = one as? JsonObject ?: JsonObject(mapOf("level" to one))
            val id = item.getValue("id").asText!!
            val usual = if ("type" in fields) emptyMap() else mapOf(
                "type" to JsonPrimitive("true-false"), "statement" to JsonPrimitive("$id $n"),
                "isTrue" to JsonPrimitive(true),
            )
            val always = mapOf(
                "id" to JsonPrimitive("$id-${n + 1}"), "item" to JsonPrimitive(id), "prompt" to JsonPrimitive("?"),
            )
            JsonObject(always + usual + fields)
        }
    }
    fun named(field: String, more: Map<String, JsonElement> = emptyMap()) = JsonArray(
        short[field].asList.map { one ->
            val fields = one as? JsonObject ?: JsonObject(mapOf("id" to one))
            JsonObject(more + fields)
        },
    )
    val text = JsonObject(
        mapOf(
            "format" to JsonPrimitive(1), "id" to (short["id"] ?: JsonPrimitive("course")),
            "name" to JsonPrimitive("Course"),
            "sections" to named("sections", mapOf("name" to JsonPrimitive("Section"))),
            "readings" to named(
                "readings",
                mapOf(
                    "title" to JsonPrimitive("Reading"),
                    "passages" to Json.parseToJsonElement(
                        """[{"id":"1","text":"One."},{"id":"2","text":"Two."},{"id":"3","text":"Three."}]""",
                    ),
                ),
            ),
            "items" to JsonArray(items.map { JsonObject(it - "exercises") }),
            "exercises" to JsonArray(exercises),
        ) + short.filterKeys { it in listOf("rules", "studyPlan", "version", "changes", "mockExams") },
    )
    val result = readCourse(text.toString())
    return checkNotNull(result.course) { "The course cannot be read: ${result.problems.map { it.message }}" }
}

/** A study in which things are recorded as an app does. */
internal class SmallStudy(
    val courses: List<Course>,
    val numbers: PlanNumbers = PlanNumbers(),
    /** If not, items come back exactly when the model says, and cases are easier to write. */
    private val isBalanced: Boolean = false,
    activities: ActivitiesOfTheApp? = null,
    correction: Double = 0.0,
    notGraded: List<String> = emptyList(),
) {
    val history = History("study")
    val calendars = courses.map { ReviewCalendar(history, it.id, it.syllabus()) }
    val planner = StudyPlanner(
        courses.indices.map { n -> CourseToPlan(courses[n], calendars[n]) { it !in notGraded } }, numbers, activities,
        estimate = { RoundTimes(correction) },
    )
    private var time = 0L

    fun record(course: String?, fact: Fact, day: Int, device: String = "d"): Event {
        time = maxOf(time + 1000, day * DAY + 9 * 3_600_000)
        val event = if (course == null) history.whole.eventFor(fact, time, device)
        else {
            val own = calendars[courses.indexOfFirst { it.id == course }]
            val workload = if (!isBalanced || fact !is Fact.Answer) Workload { 0.0 }
                else own.workloadWith(calendars - own, fact.item)
            own.eventFor(fact, time, device, workload = workload)
        }
        val change = history.add(course, listOf(event))
        for (one in calendars) one.update(change)
        planner.update(change)
        return event
    }

    /**
     * Something that was done, in one text: the day, what and about which thing. For an answer, the exercise and its
     * result, and how many seconds it took if it matters: `3 a-1 incorrect 30`. With `untimed`, nobody knows. A version
     * of the course goes after `v`.
     */
    fun record(text: String, course: String = courses.first().id) {
        val parts = text.split(' ')
        val day = parts[0].toInt()
        val milliseconds = parts.drop(3).firstNotNullOfOrNull { it.toLongOrNull() }?.times(1000)
        val version = parts.drop(3).firstOrNull { it.startsWith("v") }?.drop(1)
        when (parts[1]) {
            "read" -> record(course, Fact.Reading(parts[2], day, version, milliseconds ?: 0), day)
            "introduced" -> record(course, Fact.Introduction(parts[2], day, milliseconds = milliseconds ?: 0), day)
            "did" -> record(course, Fact.Activity(parts[2], day, milliseconds = milliseconds), day)
            "skipped" -> record(course, Fact.Activity(parts[2], day, parts.getOrNull(3), isSkipped = true), day)
            "aside" -> record(course, Fact.Exclusion(parts[2], true), day)
            "withdrew" -> record(course, Fact.Withdrawal(parts[2]), day)
            "studied" -> record(course, Fact.Setting.studied(parts[3].toBooleanStrictOrNull(), parts[2]), day)
            "reset" -> record(course, Fact.Reset(listOf(parts[2])), day)
            else -> {
                val exercise = parts[1]
                val item = exercise.substringBeforeLast('-')
                val result = AnswerResult.entries.first { it.written == parts[2] }
                val session = when {
                    "practice" in parts -> SessionKind.OPTIONAL_PRACTICE
                    "exam" in parts -> SessionKind.MOCK_EXAM
                    else -> SessionKind.DAILY
                }
                val time = if ("untimed" in parts) null else milliseconds ?: 0
                val answer = Fact.Answer(item, exercise, day, result, milliseconds = time, session = session)
                record(course, answer.copy(isRepeat = "repeat" in parts), day)
            }
        }
    }
}

/** A plan in few words: each thing with its part of the day, and what waits. */
internal fun describe(plan: DayPlan, withCourse: Boolean = false): List<String> = plan.entries.map { entry ->
    val part = entry.part.name.lowercase()
    val by = entry.activity?.let { " for $it" } ?: ""
    val of = if (withCourse) "${entry.course}: " else ""
    when (entry) {
        is PlannedReview -> "$part$by $of${entry.exercise}"
        is PlannedUnit -> {
            val shown = if (entry.isShown) "ask " else if (entry.reading == null) "show " else "read "
            "$part$by $of$shown${(listOfNotNull(entry.reading) + entry.items).joinToString(" ")}"
        }
        is PlannedActivity -> {
            "$part$by ${of}do ${entry.milliseconds / 60_000} min${entry.exercise?.let { " $it" } ?: ""}"
        }
    }
} + listOfNotNull(
    plan.waiting.whyReviews?.let { "${plan.waiting.reviews} wait: $it" }, plan.waiting.whyNew?.let { "new waits: $it" },
)
