/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/. */

package retentiva.session

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import retentiva.course.Feedback
import retentiva.course.MockExam
import retentiva.course.Task
import retentiva.course.WrittenText
import retentiva.grading.Attempt
import retentiva.grading.Grading
import retentiva.progress.AnswerResult
import retentiva.progress.EventsToSave
import retentiva.progress.Fact
import retentiva.progress.SessionKind
import retentiva.progress.WholeHistoryNeededException
import retentiva.progress.readEvent
import retentiva.progress.writeEvent
import kotlin.math.floor

/**
 * A mock exam. If its corrections come at the end, the learner can go from one question to another and change what was
 * answered, and nothing is recorded until [finish]. It never changes: each thing that the learner does gives another
 * one, or a [Reply] if there is something to save.
 */
class ExamSession internal constructor(
    private val study: Study,
    internal val state: SessionState,
    /** The exam, as it is in the course. */
    val exam: MockExam,
    val course: String,
) {
    private val isImmediate = exam.feedback == Feedback.IMMEDIATE

    /** The questions, in order. They can be fewer than those that the exam asks for, if the course has no more. */
    val questions: List<Step.Question>
        get() {
            val view = study.viewOf(course)
            return state.exams.mapIndexed { n, one ->
                val exercise = view.exercise(one.exercise)!!
                val times = state.exams.take(n).count { it.exercise == one.exercise }
                Step.Question(
                    course, null, view.item(one.item)!!, exercise, shownOf(exercise, state.start, times),
                    isRepeat = false, isLeftover = false, isTry = false,
                    drawn("${state.start}\n${exercise.id}\n$times").toInt(), n,
                )
            }
        }

    /** Whether each question has been answered. */
    val isAnswered: List<Boolean> get() = state.exams.map { it.isAnswered }

    /** What the learner has answered to a question so far, with the shape that the history has. */
    fun responseTo(place: Int): JsonElement? = state.exams[place].response

    /** The milliseconds that are left, or `null` if there is no limit. With 0, the exam has to be finished. */
    val millisecondsLeft: Long? get() = state.limit?.let { maxOf(0, it - state.used) }

    /** Whether everything has been graded. */
    val isOver: Boolean get() = state.isEnded

    /** The text with which it goes on after closing the app. See [Study.openExam]. */
    fun write(): String = state.write()

    /**
     * Keeps the answer to a question, or changes it. If the corrections come at the end, nothing is graded yet, and
     * the events of the reply are none. [milliseconds] is what it has taken this time.
     */
    fun answer(
        place: Int, attempt: Attempt, milliseconds: Long, moment: Moment, inputs: JsonElement? = null
    ): ExamReply {
        requireOpen()
        requireRightTime(milliseconds)
        val before = questionAt(place)
        require(before.result == null) { "This question has already been corrected" }
        // What does not fit the exercise is known now, and not at the end.
        val grading = study.graderOf(course).grade(before.exercise, attempt)
        val now = before.longer(milliseconds).copy(
            response = attempt.response,
            inputs = inputs,
            hints = attempt.hints,
            isDoubtful = attempt.isDoubtful,
            lookedAtText = attempt.lookedAtText,
            generated = attempt.generated?.written(),
            generatedOfQuestions = attempt.questions
                .mapNotNull { (id, own) -> own.generated?.let { id to it.written() } }
                .toMap(),
            assessment = attempt.assessment?.kept(),
            assessmentOfQuestions = attempt.questions
                .mapNotNull { (id, own) -> own.assessment?.let { id to it.kept() } }
                .toMap(),
            isAnswered = !attempt.isBlank,
            isBlank = isImmediate && grading.answerOn(moment.day).isBlank,
            hadToBeShown = study.viewOf(course).hasToBeShown(before.item, moment.day),
            result = if (isImmediate) grading.result.written else null,
            parts = if (isImmediate) partsOf(grading) else emptyMap(),
            event = null,
        )
        if (isImmediate) {
            return ExamReply(listOf(eventOf(now, grading, moment)), listOf(grading), with(place, now, milliseconds))
        }
        // It may be finished days later, and what is known then is not what was known when it was answered.
        val event = if (now.isAnswered) writeEvent(eventOf(now, grading, moment).events.single()) else null
        return ExamReply(emptyList(), emptyList(), with(place, now.copy(event = event), milliseconds))
    }

    /**
     * The time spent looking at a question without answering it. It is added to that of its answer, unless this has
     * already been recorded.
     */
    fun spend(place: Int, milliseconds: Long): ExamSession {
        requireRightTime(milliseconds)
        val before = questionAt(place)
        return with(place, before.longer(milliseconds), milliseconds)
    }

    /**
     * Ends the exam. Each answer is recorded with the day and the time at which it was given for the last time, and
     * what was not answered, as blank, with those of [moment].
     *
     * From a snapshot, it throws [WholeHistoryNeededException] if something else was recorded meanwhile about an item
     * that was answered here. Nothing is lost: the exam is opened again with the whole history, and finished.
     */
    fun finish(moment: Moment): ExamReply {
        requireOpen()
        val grader = study.graderOf(course)
        val left = state.exams.filter { it.result == null }
        val gradings = left.map { if (isUnknown(it)) null else grader.grade(it.exercise, it.attempt()) }
        val events = left.indices.map { givenOf(left[it]) ?: eventOf(left[it], gradings[it], moment) }
        if (!study.accepts(events)) throw WholeHistoryNeededException()
        var n = 0
        val exams = state.exams.map {
            if (it.result != null) return@map it
            val isBlank = (events[n].events.single().fact as Fact.Answer).isBlank
            val grading = gradings[n++]
            val result = (grading?.result ?: AnswerResult.INCORRECT).written
            it.copy(isBlank = isBlank, result = result, parts = partsOf(grading))
        }
        return ExamReply(events, gradings, with(state.copy(exams = exams, isEnded = true)))
    }

    /** With the answers that a new version of the course grades in another way as if they had been given to it. */
    internal fun gradedAgain(): ExamSession {
        val exams = state.exams.map { one ->
            val event = one.event?.let { readEvent(it).event } ?: return@map one
            val before = event.fact as Fact.Answer
            val grading = study.graderOf(course).grade(one.exercise, one.attempt())
            val now = grading.answerOn(before.day)
            if (now.result == before.result && now.parts.orEmpty() == before.parts.orEmpty()) return@map one
            // From this snapshot it cannot be recorded, and with the whole history it is opened again.
            if (!study.accepts(listOf(EventsToSave(course, listOf(event))))) return@map one
            val fact = factOf(one, grading, before.day, one.hadToBeShown)
            one.copy(event = writeEvent(study.gradedAgain(course, event, fact)))
        }
        return with(state.copy(exams = exams))
    }

    private fun partsOf(grading: Grading?): Map<String, String> =
        grading?.verdict?.partResults.orEmpty().mapValues { it.value.written }

    private fun resultOf(written: String): AnswerResult = AnswerResult.entries.first { it.written == written }

    private fun requireOpen() = require(!state.isEnded) { "The exam is over" }
    private fun with(state: SessionState) = ExamSession(study, state, exam, course)

    private fun with(place: Int, question: ExamQuestion, milliseconds: Long): ExamSession {
        val exams = state.exams.toMutableList().also { it[place] = question }
        return with(state.copy(exams = exams, used = state.used + milliseconds))
    }

    private fun ExamQuestion.longer(more: Long) = copy(milliseconds = milliseconds + more)

    private fun questionAt(place: Int): ExamQuestion {
        require(place in state.exams.indices) { "The exam has no question $place" }
        return state.exams[place]
    }

    /** The event that was made when it was answered, with all the time that was spent on it. */
    private fun givenOf(one: ExamQuestion): EventsToSave? {
        val event = one.event?.let { readEvent(it).event } ?: return null
        val fact = (event.fact as Fact.Answer).copy(milliseconds = one.milliseconds)
        return EventsToSave(course, listOf(event.copy(fact = fact)))
    }

    /** The learner left it blank, and nobody has said what the generator made. */
    private fun isUnknown(one: ExamQuestion): Boolean {
        if (one.isAnswered || one.generated != null || one.generatedOfQuestions.isNotEmpty()) return false
        val task = study.viewOf(course).exercise(one.exercise)!!.task
        return task is Task.Generated || task is Task.QuestionSet && task.questions.any { it.task is Task.Generated }
    }

    private fun eventOf(one: ExamQuestion, grading: Grading?, moment: Moment): EventsToSave =
        study.eventFor(
            course, factOf(one, grading, moment.day, study.viewOf(course).hasToBeShown(one.item, moment.day)), moment,
        )

    private fun factOf(one: ExamQuestion, grading: Grading?, day: Int, hadToBeShown: Boolean): Fact.Answer {
        val answer = grading?.answerOn(day)
            ?: Fact.Answer(one.item, one.exercise, day, AnswerResult.INCORRECT, isBlank = true)
        return answer.copy(
            inputs = one.inputs,
            milliseconds = one.milliseconds,
            session = SessionKind.MOCK_EXAM,
            sessionStart = state.start,
            exam = exam.id,
            counts = answer.result != AnswerResult.INCORRECT || !hadToBeShown,
        )
    }

    /** The mark, or `null` if the exam is not over. */
    val mark: ExamMark?
        get() {
            if (!state.isEnded) return null
            val marks = exam.marks ?: USUAL_MARKS
            var sum = 0.0
            var most = 0.0
            val count = IntArray(3)
            fun add(result: AnswerResult, isBlank: Boolean, own: Double?) {
                val isRight = isRight(result)
                most += own ?: marks.correct
                sum += if (isBlank) marks.blank else if (isRight) own ?: marks.correct else marks.wrong
                count[if (isBlank) 2 else if (isRight) 0 else 1]++
            }
            val view = study.viewOf(course)
            for (one in state.exams) {
                // A text saved before does not say what the history does.
                val isBlank = !one.isAnswered || one.isBlank
                val set = view.exercise(one.exercise)?.task as? Task.QuestionSet
                if (set == null) {
                    add(resultOf(one.result!!), isBlank, null)
                    continue
                }
                val responses = one.response as? JsonObject
                for (question in set.questions) {
                    val result = one.parts[question.id]?.let(::resultOf) ?: AnswerResult.INCORRECT
                    // What the learner judges can be right without a response.
                    val isLeft = !isRight(result) && isNothingWritten(responses?.get(question.id))
                    add(result, isBlank || isLeft, question.marks)
                }
            }
            return ExamMark(rounded(sum), rounded(most), exam.passMark, count[0], count[1], count[2])
        }

    private companion object {
        const val MILLION = 1_000_000

        fun isRight(result: AnswerResult): Boolean =
            result != AnswerResult.INCORRECT && result != AnswerResult.NOT_ASKED

        /** As the grader takes it: no response, a text with nothing written in it, or a list with only such texts. */
        fun isNothingWritten(response: JsonElement?): Boolean =
            response == null || response is JsonNull ||
                response is JsonPrimitive && response.isString && WrittenText(response.content).isBlank ||
                response is JsonArray && response.all(::isNothingWritten)

        /** For a computer, three times 0.7 is 2.0999999999999996. */
        fun rounded(value: Double): Double = floor(value * MILLION + 0.5) / MILLION
    }
}

/** What comes of an answer in an exam, or of finishing it. */
class ExamReply internal constructor(
    /** What has to be saved now, and then given to [Study.add]. */
    val events: List<EventsToSave>,
    /** How each of those answers was graded, in their order. `null` if it was blank and nobody knows its question. */
    val gradings: List<Grading?>,
    /** The exam as it is then. */
    val session: ExamSession,
)
