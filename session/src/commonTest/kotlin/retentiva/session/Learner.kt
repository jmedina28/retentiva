/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/. */

package retentiva.session

import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import retentiva.course.Course
import retentiva.course.Exercise
import retentiva.course.Item
import retentiva.course.Reading
import retentiva.course.Task
import retentiva.course.readCourse
import retentiva.grading.Attempt
import retentiva.grading.SelfAssessment
import retentiva.memory.ReviewCalendar
import retentiva.plan.PlanNumbers
import retentiva.plan.TimeEstimates
import retentiva.progress.EventsToSave
import retentiva.progress.Fact
import retentiva.progress.History
import retentiva.progress.readEvent
import retentiva.progress.writeEvent

/** A file of the project, with its path from the root. */
internal expect fun readProjectFile(path: String): String

internal const val DAY = 86_400_000L

internal fun names(vararg names: String) = names.toList()

/** Half a minute for anything, and nothing for the corrections, so that they are easy to add up. */
internal object RoundTimes : TimeEstimates {
    override val moreTimesAfterFailure: Double get() = 0.0
    override fun toCorrect(isRecalled: Boolean) = 0.0
    override fun toAsk(exercise: Exercise, isRecalled: Boolean): Double = 30.0
    override fun toRead(reading: Reading): Double = 30.0
    override fun toIntroduce(item: Item): Double = 30.0
}

internal fun courseOf(text: String): Course {
    val result = readCourse(text)
    return checkNotNull(result.course) { "The course cannot be read: ${result.problems.map { it.message }}" }
}

/**
 * A course in few words. Each item is a text with its name and, if it has them, what is not usual: `a reading=r
 * group=g intro`. It has two exercises that ask to write its name, unless `one` says that it has only one.
 */
internal fun courseOf(
    items: List<String>, readings: List<String> = emptyList(), id: String = "course", more: String = "",
): Course {
    fun text(value: String) = JsonPrimitive(value).toString()
    val fields = items.map { it.split(' ') }
    fun ofItem(own: List<String>): String = buildString {
        append("""{"id":${text(own[0])}""")
        for (one in own.drop(1)) when {
            '=' in one -> append(""","${one.substringBefore('=')}":${text(one.substringAfter('='))}""")
            one == "intro" -> append(""","introduction":{"text":${text(own[0])}}""")
        }
        append('}')
    }
    val exercises = fields.flatMap { own ->
        (1..if ("one" in own) 1 else 2).map { n ->
            val after = own.firstOrNull { it.startsWith("after:") }?.substringAfter(':')?.takeIf { n == 1 }
            """{"id":${text("${own[0]}-$n")},"item":${text(own[0])},"type":"short-answer","level":"recall",""" +
                """"prompt":"?",""" +
                (after?.let { """"afterPassage":"$it",""" } ?: "") + """"answers":[${text(own[0])}]}"""
        }
    }
    val passages = """[{"id":"1","text":"One."},{"id":"2","text":"Two."},{"id":"3","text":"Three."}]"""
    return courseOf(
        """{"format":1,"id":${text(id)},"name":"Course","sections":[{"id":"s","name":"S"}],""" +
            readings.joinToString(",", "\"readings\":[", "],") {
                """{"id":${text(it)},"title":"T","passages":$passages}"""
            } +
            fields.joinToString(",", "\"items\":[", "],") { ofItem(it.filter { one -> !one.startsWith("after:") }) } +
            exercises.joinToString(",", "\"exercises\":[", "]") + more + "}",
    )
}

/** A device with an app that studies: what it has saved, and nothing else once it is closed. */
internal class App(
    val courses: List<Course>, val device: String = "d", private val numbers: PlanNumbers = PlanNumbers(),
) {
    /** The lines of each log, and the text of the session. */
    val saved = mutableListOf<Pair<String?, String>>()
    var text: String? = null
    var time = 0L
    lateinit var study: Study
        private set
    lateinit var calendars: Map<String, ReviewCalendar>
        private set

    init {
        open()
    }

    /** Opens everything from what is saved, as when the app starts. */
    fun open() {
        val history = History("study")
        for ((log, lines) in saved.groupBy({ it.first }, { it.second })) {
            history.add(log, lines.map { readEvent(it).event!! })
        }
        val own = courses.map { CourseToStudy(it, history) }
        calendars = own.associateBy({ it.course.id }) { it.calendar }
        study = Study(own, numbers, estimate = { RoundTimes })
    }

    fun save(events: List<EventsToSave>) {
        for ((log, own) in events) for (event in own) saved += log to writeEvent(event)
    }

    fun now(day: Int): Moment {
        time = maxOf(time + 1000, day * DAY + 9 * 3_600_000)
        return Moment(time, day, device)
    }

    fun record(course: String?, fact: Fact, day: Int) {
        val moment = now(day)
        val events = if (course == null) {
            listOf(EventsToSave(null, listOf(study.history.whole.eventFor(fact, moment.time, device))))
        } else listOf(study.eventFor(course, fact, moment))
        save(events)
        study.add(events)
    }

    fun setMinutes(minutes: Int) = record(null, Fact.Setting.dailyMinutes(List(7) { minutes }), 1)

    fun start(day: Int, minutes: Int? = null): StudySession = keep(study.start(study.plan(day, minutes), now(day)))

    /** What an app does with each reply. */
    fun take(reply: Reply): StudySession {
        save(reply.events)
        return keep(study.take(reply))
    }

    fun keep(session: StudySession): StudySession = session.also { text = it.write() }
}

/** The right response to an exercise, or a wrong one. */
internal fun attemptAt(exercise: Exercise, isRight: Boolean): Attempt = when (val task = exercise.task) {
    is Task.ShortAnswer -> Attempt(JsonPrimitive(if (isRight) task.answers.first() else "something else"))
    is Task.TrueFalse -> Attempt(JsonPrimitive(task.isTrue == isRight))
    is Task.Choice -> {
        val option = task.options.withIndex().first { (it.index == task.correct) == isRight }
        Attempt(JsonPrimitive(option.value.text))
    }
    is Task.SelfAssessed -> Attempt(assessment = SelfAssessment(isRight))
    is Task.QuestionSet -> Attempt(
        JsonObject(
            task.questions.associate {
                it.id to (JsonPrimitive((it.task as Task.TrueFalse).isTrue == isRight) as JsonElement)
            },
        ),
    )
    else -> error("Not among the exercises of the tests")
}

/** What is on the screen, in few words. */
internal fun describe(step: Step?): String = when (step) {
    null -> "end"
    is Step.Question -> step.exercise.id + (if (step.isRepeat) " again" else "") + (if (step.isTry) " try" else "") +
        if (step.isLeftover) " left" else ""
    is Step.Read -> "read ${step.reading.id}" +
        if (step.isFirst && step.isLast) "" else step.passages.joinToString("", " ") { it.id }
    is Step.Introduce -> "show ${step.item.id}"
    is Step.DoActivity -> "do ${step.activity}"
    is Step.Compare -> "compare ${step.item.id} ${step.other.id}"
}
