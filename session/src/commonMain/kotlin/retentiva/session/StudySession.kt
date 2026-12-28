/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/. */

package retentiva.session

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import retentiva.course.Exercise
import retentiva.course.Item
import retentiva.course.Passage
import retentiva.course.Reading
import retentiva.course.Task
import retentiva.course.associateByText
import retentiva.grading.Attempt
import retentiva.grading.Grading
import retentiva.grading.SelfAssessment
import retentiva.grading.Supplied
import retentiva.progress.AnswerResult
import retentiva.progress.EventsToSave
import retentiva.progress.Fact
import retentiva.progress.SessionKind

/** When and where something happens. The app looks at its clock, and the engine never does. */
data class Moment(
    /** What the clock says, in milliseconds since 1970. */
    val time: Long,
    /** The study day of that time. See `studyDay`. */
    val day: Int,
    val device: String,
    /** `phone` or `computer`. */
    val deviceType: String? = null,
)

/** What is on the screen now. */
sealed interface Step {
    val course: String

    /** The activity of the study plan that asks for it, if any does. */
    val activity: String?

    /** A question, to be answered with [StudySession.answer]. */
    class Question internal constructor(
        override val course: String,
        override val activity: String?,
        val item: Item,
        val exercise: Exercise,
        /** The options and whatever else has to be shown, in the order in which it is shown. */
        val shown: Shown,
        /** It was failed in this session, and it is asked again. */
        val isRepeat: Boolean,
        /** It is not in the plan of what is due or new: it fills the minutes that are left. */
        val isLeftover: Boolean,
        /** The learner tries before reading. A failure does not count. */
        val isTry: Boolean,
        /** For a generator, so that it makes the same question if the app is closed. */
        val seed: Int,
        /** In an exam, its place from 0. In any other session, `null`. */
        val place: Int? = null,
    ) : Step

    /** A reading, or a part of it, to be read. Then, [StudySession.shown]. */
    class Read internal constructor(
        override val course: String,
        override val activity: String?,
        val reading: Reading,
        /** Those that are read now. A question can come in the middle of a reading. */
        val passages: List<Passage>,
        val isFirst: Boolean,
        val isLast: Boolean,
        /** Whether the learner can ask to try first, with [StudySession.tryFirst]. */
        val canTryFirst: Boolean,
    ) : Step

    /** The introduction of an item. Then, [StudySession.shown]. */
    class Introduce internal constructor(
        override val course: String,
        override val activity: String?,
        val item: Item,
        val canTryFirst: Boolean,
    ) : Step

    /** Something that the engine does not grade. Then, [StudySession.shown], or [StudySession.skip]. */
    class DoActivity internal constructor(
        override val course: String,
        override val activity: String,
        /** What the plan proposes, if the course has something for it. */
        val exercise: Exercise?,
        val minutes: Int,
    ) : Step

    /** Two items that the learner has given one for the other. Then, [StudySession.shown]. */
    class Compare internal constructor(override val course: String, val item: Item, val other: Item) : Step {
        override val activity: String? get() = null
    }
}

/** What comes of something that the learner has done. Nothing has changed until the app saves it. */
class Reply internal constructor(
    /** What has to be saved now, and then given to [Study.take]. */
    val events: List<EventsToSave>,
    /** How the answer was graded, or `null` if it was not an answer or if the corrections come at the end. */
    val grading: Grading?,
    /** Whether it is worth writing the answer again from memory, with the solution hidden. It is not recorded. */
    val isToBeWrittenAgain: Boolean,
    /** Whether the reading or the introduction of the item can be offered, because it was failed. */
    val canReadAgain: Boolean,
    internal val state: SessionState,
)

/**
 * A session, at one of its steps. It never changes. Each thing that the learner does gives a [Reply]: the app saves its
 * events, gives it to [Study.take], which returns the session as it is then, and saves the text of [write].
 *
 *     val reply = session.answer(attempt, milliseconds, moment)
 *     save(reply.events)
 *     session = study.take(reply)
 *     saveApart(session.write())
 */
class StudySession internal constructor(private val study: Study, internal val state: SessionState) {
    val type: SessionType get() = state.type
    val start: Long get() = state.start
    val day: Int get() = state.day

    /** What is on the screen, or `null` if the session is over. */
    val step: Step? = if (state.type == SessionType.EXAM) null else state.current?.let(::stepOf)

    /** Whether there is nothing on the screen because the time is over. See [goOn]. */
    val isTimeOver: Boolean get() = step == null && state.isTimeOver && !state.isEnded && state.pending.isNotEmpty()

    /** The text with which it goes on after closing the app. See [Study.open]. */
    fun write(): String = state.write()

    val summary: SessionSummary
        get() = SessionSummary(
            state.asked.size,
            state.asked.count { it.first != null && it.first != AnswerResult.INCORRECT.written },
            state.asked.filter { it.first == AnswerResult.INCORRECT.written }.map { it.course to it.item },
            state.used,
            state.pending.count { it is Pending.Ask && it.isReview && !it.isRepeat && !it.isLeftover },
            // What is tried before reading, or asked in the middle of it, is there twice.
            state.pending.filterIsInstance<Pending.Ask>().filter { !it.isReview && !it.isRepeat }
                .distinctBy { it.course to it.item }.size,
        )

    private fun stepOf(now: Pending): Step {
        val view = study.viewOf(now.course)
        return when (now) {
            is Pending.Ask -> {
                val exercise = view.exercise(now.exercise!!)!!
                val times = state.askedOf(now.course, now.item)?.exercises.orEmpty().count { it == exercise.id }
                Step.Question(
                    now.course, now.activity, view.item(now.item)!!, exercise, shownOf(exercise, state.start, times),
                    now.isRepeat, now.isLeftover, now.isTry, seedOf(exercise, times),
                )
            }
            is Pending.Show -> if (now.reading == null) {
                Step.Introduce(now.course, now.activity, view.item(now.items.first())!!, canTry(now))
            } else {
                val reading = view.reading(now.reading)!!
                // Another version of the course can have fewer passages than when it was cut.
                val size = reading.passages.size
                val from = maxOf(0, minOf(now.from, size - 1))
                val passages = reading.passages.subList(from, minOf(now.to ?: size, size))
                Step.Read(
                    now.course, now.activity, reading, passages, now.from == 0, now.isLast,
                    now.from == 0 && canTry(now),
                )
            }
            is Pending.Do -> Step.DoActivity(
                now.course, now.activity, now.exercise?.let(view::exercise),
                (now.milliseconds / MILLISECONDS_OF_A_MINUTE).toInt(),
            )
            is Pending.Compare -> Step.Compare(now.course, view.item(now.item)!!, view.item(now.other)!!)
        }
    }

    private fun seedOf(exercise: Exercise, times: Int): Int = drawn("${state.start}\n${exercise.id}\n$times").toInt()

    /** Only what has not been tried yet. */
    private fun canTry(show: Pending.Show): Boolean {
        val view = study.viewOf(show.course)
        return show.items.any {
            !view.isAnswered(it) && state.askedOf(show.course, it) == null && view.choose(it) != null
        }
    }

    private inline fun <reified T : Pending> now(what: String): T {
        return requireNotNull(state.current as? T) { "There is no $what on the screen now" }
    }

    /**
     * The learner has answered the question on the screen. [milliseconds] is how long it took, without the time with
     * the app closed. In a `generated` exercise, [inputs] is what the question was made from.
     */
    fun answer(attempt: Attempt, milliseconds: Long, moment: Moment, inputs: JsonElement? = null): Reply {
        val now = now<Pending.Ask>("question")
        requireRightTime(milliseconds)
        val view = study.viewOf(now.course)
        val grading = study.graderOf(now.course).grade(now.exercise!!, attempt)
        val isWrong = grading.result == AnswerResult.INCORRECT
        // In the middle of a reading, what it asks about has just been read.
        val isTooSoon = isWrong && (now.isTry || !now.isNow && view.hasToBeShown(now.item, moment.day))
        val fact = grading.answerOn(moment.day).copy(
            inputs = inputs,
            milliseconds = milliseconds,
            session = if (state.type == SessionType.PRACTICE) SessionKind.OPTIONAL_PRACTICE else SessionKind.DAILY,
            sessionStart = state.start,
            isRepeat = now.isRepeat,
            counts = state.counts && !isTooSoon,
        )
        // The answer goes first in the history too, before what it finishes.
        val answer = study.eventFor(now.course, fact, moment)
        val next = study.answered(state, now, answer.events.single(), moment.day)
        val (after, finished) = study.finished(next, moment)
        val events = listOf(answer) + finished
        val task = view.exercise(now.exercise)!!.task
        return Reply(
            events, grading, isWrong && grading.canBeWritten(task), isWrong && view.canBeReadAgain(now.item), after,
        )
    }

    /**
     * The learner has read what is on the screen, has compared it or has done the activity. [milliseconds] is how long
     * it took.
     */
    fun shown(milliseconds: Long, moment: Moment): Reply {
        requireRightTime(milliseconds)
        val now = now<Pending>("thing")
        require(now !is Pending.Ask) { "A question has to be answered" }
        return study.shown(state, now, milliseconds, moment)
    }

    /**
     * The learner does not want to do the activity on the screen, or to compare. The activity is recorded as skipped,
     * so it does not come back until another day. Of a comparison, nothing is recorded. On another day, the session
     * ends, as when something is answered or done.
     */
    fun skip(moment: Moment): Reply {
        val now = now<Pending>("activity")
        require(now is Pending.Do || now is Pending.Compare) { "Only an activity or a comparison can be skipped" }
        val fact = (now as? Pending.Do)?.let {
            Fact.Activity(it.activity, moment.day, it.exercise, isSkipped = true)
        }
        val events = listOfNotNull(fact?.let { study.eventFor(now.course, it, moment) })
        return Reply(events, null, false, false, state.copy(current = null, isEnded = moment.day != state.day))
    }

    /** The learner wants to be asked before reading what is on the screen. */
    fun tryFirst(): Reply {
        val now = now<Pending.Show>("reading or introduction")
        require(now.from == 0 && canTry(now)) { "There is nothing to try before reading this" }
        return Reply(emptyList(), null, false, false, study.trying(state, now))
    }

    /** The learner goes on after the time is over, until there is nothing left of the plan. */
    fun goOn(): Reply = Reply(emptyList(), null, false, false, state.copy(limit = null))
}

private const val MILLISECONDS_OF_A_MINUTE = 60_000L

internal fun requireRightTime(milliseconds: Long) = require(milliseconds >= 0) { "The time taken cannot be negative" }

/** Copying an answer teaches less than recalling it, and what was chosen cannot be written. */
private fun Grading.canBeWritten(task: Task): Boolean =
    task is Task.ShortAnswer || task is Task.GapFill && task.gapOptions == null && task.distractors == null

private fun retentiva.plan.CourseView.canBeReadAgain(item: String): Boolean =
    item(item).let { it?.introduction != null || it?.reading?.let(::reading) != null }

private val format = Json

internal fun Task.written(): JsonElement = format.encodeToJsonElement(Task.serializer(), this)
internal fun JsonElement.asTask(): Task = format.decodeFromJsonElement(Task.serializer(), this)

internal fun SelfAssessment.kept() = Assessed(knewIt, effort)
private fun Assessed.asSaid() = SelfAssessment(knewIt, effort)

internal fun ExamQuestion.attempt() = Attempt(
    response = response,
    isBlank = !isAnswered,
    hints = hints,
    isDoubtful = isDoubtful,
    lookedAtText = lookedAtText,
    assessment = assessment?.asSaid(),
    generated = generated?.asTask(),
    // A generated exercise can be a set, and then there is nothing generated of its questions.
    questions = (generatedOfQuestions.keys.toList() + assessmentOfQuestions.keys).associateByText({ it }) {
        Supplied(assessmentOfQuestions[it]?.asSaid(), generatedOfQuestions[it]?.asTask())
    },
)
