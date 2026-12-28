/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/. */

// The types of the other modules are exported too, in the same library.
@file:Suppress("NON_EXPORTABLE_TYPE")
@file:JsExport

package retentiva.session

import retentiva.grading.AttemptOfAnApp
import retentiva.grading.CourseGrader
import retentiva.grading.PlainGrading
import retentiva.grading.givenAttempt
import retentiva.memory.StudyCalendar
import retentiva.plan.NumbersOfAnApp
import retentiva.plan.PlainPlan
import retentiva.plan.StudyPlanner
import retentiva.plan.TargetOffer
import retentiva.plan.activitiesOf
import retentiva.plan.numbersOf
import retentiva.progress.EventsToSave
import retentiva.progress.LinesToSave
import retentiva.progress.PlainHistoryChange
import retentiva.progress.readEvent
import retentiva.textmap.EngineInternal

/*
 * What a JavaScript program sees of a study and of its sessions. What the learner does gives a reply: the app saves its
 * lines, gives the reply to `take` and gets the session with what comes next.
 */

/** When and where something happens, with its study day. */
external interface MomentOfADay {
    /** What the clock says, as in `Date.now()`. */
    val time: Double

    /** The study day of that time. See `studyDay`. */
    val day: Int
    val device: String

    /** `phone` or `computer`. */
    val deviceType: String?
}

/** What an exercise shows, in the order in which it has to be shown. */
class PlainShown internal constructor(private val shown: Shown) {
    val options: Array<String> get() = shown.options.toTypedArray()
    val words: Array<String> get() = shown.words.toTypedArray()
    val gapOptions: Array<Array<String>> get() = shown.gapOptions.map { it.toTypedArray() }.toTypedArray()
    val rights: Array<String> get() = shown.rights.toTypedArray()
    val entries: Array<String> get() = shown.entries.toTypedArray()
    val steps: Array<String> get() = shown.steps.toTypedArray()

    /** What a question of a set shows. */
    fun question(id: String): PlainShown? = shown.questions[id]?.let(::PlainShown)
}

/** What is on the screen. What it has depends on its [kind]. */
class PlainStep internal constructor(private val step: Step) {
    /** `question`, `read`, `introduce`, `activity` or `compare`. */
    val kind: String
        get() = when (step) {
            is Step.Question -> "question"
            is Step.Read -> "read"
            is Step.Introduce -> "introduce"
            is Step.DoActivity -> "activity"
            is Step.Compare -> "compare"
        }
    val course: String get() = step.course
    val activity: String? get() = step.activity
    private val question get() = step as? Step.Question

    /** The item, as it is in the course. */
    val item: Any?
        get() = when (step) {
            is Step.Question -> plain(step.item)
            is Step.Introduce -> plain(step.item)
            is Step.Compare -> plain(step.item)
            else -> null
        }

    /** The one that is compared with it. */
    val other: Any? get() = (step as? Step.Compare)?.other?.let { plain(it) }

    /** The exercise, as it is in the course. */
    val exercise: Any? get() = (question?.exercise ?: (step as? Step.DoActivity)?.exercise)?.let { plain(it) }
    val shown: PlainShown? get() = question?.shown?.let(::PlainShown)
    val isRepeat: Boolean get() = question?.isRepeat ?: false
    val isLeftover: Boolean get() = question?.isLeftover ?: false
    val isTry: Boolean get() = question?.isTry ?: false

    /** For a generator, so that it makes the same question if the app is closed. */
    val seed: Int? get() = question?.seed
    val reading: Any? get() = (step as? Step.Read)?.reading?.let { plain(it) }

    /** The passages that are read now. */
    val passages: Array<Any> get() = (step as? Step.Read)?.passages.orEmpty().map { plain(it) }.toTypedArray()
    val isFirst: Boolean get() = (step as? Step.Read)?.isFirst ?: true
    val isLast: Boolean get() = (step as? Step.Read)?.isLast ?: true
    val canTryFirst: Boolean
        get() = (step as? Step.Read)?.canTryFirst ?: (step as? Step.Introduce)?.canTryFirst ?: false
    val minutes: Int? get() = (step as? Step.DoActivity)?.minutes
}

/** What comes of something that the learner has done. Nothing has changed until its lines are saved. */
class PlainReply internal constructor(@JsExport.Ignore internal val reply: Reply) {
    /** What has to be saved now, by course. */
    val events: Array<LinesToSave> get() = plain(reply.events)
    val grading: PlainGrading? get() = reply.grading?.let(::PlainGrading)

    /** Whether it is worth writing the answer again from memory, with the solution hidden. */
    val isToBeWrittenAgain: Boolean get() = reply.isToBeWrittenAgain

    /** Whether the reading or the introduction of the item can be offered. */
    val canReadAgain: Boolean get() = reply.canReadAgain
}

/** How a session is going. */
class PlainSummary internal constructor(private val summary: SessionSummary) {
    val asked: Int get() = summary.asked
    val right: Int get() = summary.right

    /** Those that were failed the first time: the name of the course and that of the item. */
    val failed: Array<Array<String>>
        get() = summary.failed.map { (course, item) -> arrayOf(course, item) }.toTypedArray()
    val milliseconds: Double get() = summary.milliseconds.toDouble()
    val reviewsLeft: Int get() = summary.reviewsLeft
    val newLeft: Int get() = summary.newLeft
}

/** A session at one of its steps. It never changes: each thing gives a reply, and `take` gives the next one. */
class PlainSession internal constructor(private val session: StudySession) {
    /** `null` if it is over. */
    val step: PlainStep? = session.step?.let(::PlainStep)
    val isTimeOver: Boolean get() = session.isTimeOver
    val summary: PlainSummary get() = PlainSummary(session.summary)
    val start: Double get() = session.start.toDouble()

    /** The text with which it goes on after closing the app. */
    fun write(): String = session.write()

    /** [inputs] is what a `generated` question was made from. */
    fun answer(attempt: AttemptOfAnApp, milliseconds: Double, moment: MomentOfADay, inputs: Any? = null): PlainReply =
        PlainReply(session.answer(givenAttempt(attempt), wholeOf(milliseconds), momentOf(moment), jsonOf(inputs)))

    /** It was read, compared or done. */
    fun shown(milliseconds: Double, moment: MomentOfADay): PlainReply =
        PlainReply(session.shown(wholeOf(milliseconds), momentOf(moment)))

    /** The learner does not want to do the activity on the screen, or to compare. */
    fun skip(moment: MomentOfADay): PlainReply = PlainReply(session.skip(momentOf(moment)))

    /** The learner wants to be asked before reading what is on the screen. */
    fun tryFirst(): PlainReply = PlainReply(session.tryFirst())

    /** The learner goes on after the time is over. */
    fun goOn(): PlainReply = PlainReply(session.goOn())
}

class PlainMark internal constructor(
    val marks: Double,
    val most: Double,
    val passMark: Double?,
    val isPassed: Boolean?,
    val right: Int,
    val wrong: Int,
    val blank: Int,
)

/** What comes of an answer in an exam, or of finishing it. */
class PlainExamReply internal constructor(private val reply: ExamReply) {
    /** What has to be saved now, and then given to `add` of the desk. */
    val events: Array<LinesToSave> get() = plain(reply.events)
    val gradings: Array<PlainGrading?> get() = reply.gradings.map { it?.let(::PlainGrading) }.toTypedArray()
    val session: PlainExam get() = PlainExam(reply.session)
}

/** A mock exam. It never changes: each thing that the learner does gives another one. */
class PlainExam internal constructor(private val exam: ExamSession) {
    val questions: Array<PlainStep> get() = exam.questions.map(::PlainStep).toTypedArray()
    val isAnswered: Array<Boolean> get() = exam.isAnswered.toTypedArray()
    val millisecondsLeft: Double? get() = exam.millisecondsLeft?.toDouble()
    val isOver: Boolean get() = exam.isOver
    fun responseTo(place: Int): Any? = exam.responseTo(place)?.let { JSON.parse<Any?>(it.toString()) }
    fun write(): String = exam.write()
    fun answer(
        place: Int, attempt: AttemptOfAnApp, milliseconds: Double, moment: MomentOfADay, inputs: Any? = null,
    ): PlainExamReply = PlainExamReply(
        exam.answer(place, givenAttempt(attempt), wholeOf(milliseconds), momentOf(moment), jsonOf(inputs)),
    )

    fun spend(place: Int, milliseconds: Double): PlainExam = PlainExam(exam.spend(place, wholeOf(milliseconds)))
    fun finish(moment: MomentOfADay): PlainExamReply = PlainExamReply(exam.finish(momentOf(moment)))

    /** `null` until it is over. */
    val mark: PlainMark?
        get() = exam.mark?.run { PlainMark(marks, most, passMark, isPassed, right, wrong, blank) }
}

/** A setting to record in the log of a course: its fact goes to `eventFor` of the calendar of that course. */
class PlainSettingOf internal constructor(val course: String, val fact: Any)

class PlainTargetOffer internal constructor(private val offer: TargetOffer) {
    val target: Double get() = offer.target

    /** How many reviews are due now, and how many would be with that target. */
    val reviewsNow: Int get() = offer.reviewsNow
    val reviewsThen: Int get() = offer.reviewsThen
    val changes: Array<PlainSettingOf> get() = offer.changes.map(::plain).toTypedArray()
}

/** A course with what is known of it and with what grades it, all of the same version. */
external interface DeskCourse {
    val calendar: StudyCalendar
    val grader: CourseGrader
}

external interface DeskOptions {
    /** The numbers of the planner that change. */
    val numbers: NumbersOfAnApp?

    /**
     * Changes the activities of a course on a day: it receives its name, the day and the activities, and gives those
     * that are used.
     */
    val activities: ((course: String, day: Int, activities: Array<Any>) -> Array<Any>)?
}

/**
 * Everything that a learner studies: what to do on each day and the sessions in which it is done.
 *
 *     let session = desk.start(desk.plan(today), moment);
 *     const reply = session.answer({ response: 'le pain' }, 4200, moment);
 *     for (const { course, lines } of reply.events) await save(course, lines);
 *     session = desk.take(reply);
 */
class StudyDesk private constructor(private val study: Study) {
    /** For the forecast, which rehearses with it. */
    @JsExport.Ignore
    @EngineInternal
    val planner: StudyPlanner get() = study.planner

    /** What to do on a study day. [minutes] are those that there are from now on, if not what is left of the day. */
    fun plan(day: Int, minutes: Int? = null): PlainPlan = PlainPlan(study.plan(day, minutes.orNull()))
    fun start(plan: PlainPlan, moment: MomentOfADay): PlainSession =
        PlainSession(study.start(plan.plan, momentOf(moment)))

    /** With [counts] as `false`, the answers do not change what is known. */
    fun practice(
        course: String, items: Array<String>, count: Int, moment: MomentOfADay, counts: Boolean = true,
    ): PlainSession =
        PlainSession(study.practice(course, items.toList(), count, momentOf(moment), counts))

    /** The items of a section, of those inside it and those that also appear there. With `null`, all of them. */
    fun itemsWithin(course: String, section: String?): Array<String> =
        study.itemsWithin(course, section.orNull()).toTypedArray()

    fun exam(course: String, exam: String, moment: MomentOfADay): PlainExam =
        PlainExam(study.exam(course, exam, momentOf(moment)))

    /**
     * Goes on with a session that was left. `null` if its text cannot be used or there is nothing left to do or to
     * save: make then another plan.
     */
    fun open(text: String, moment: MomentOfADay): PlainReply? = study.open(text, momentOf(moment))?.let(::PlainReply)
    fun openExam(text: String): PlainExam? = study.openExam(text)?.let(::PlainExam)

    /**
     * A lower target until the learner catches up, if too much is overdue, or `null`. If the learner accepts, record
     * its changes one by one, in their order, each one in the log of its course.
     */
    fun offerToLower(day: Int): PlainTargetOffer? = study.planner.offerToLower(day)?.let(::PlainTargetOffer)

    /** What has to be recorded to go back to the targets of before, or nothing. */
    fun offerToRestore(day: Int): Array<PlainSettingOf> = study.planner.offerToRestore(day).map(::plain).toTypedArray()

    /** Takes in a reply whose lines have been saved, and gives the session with what comes next. */
    fun take(reply: PlainReply): PlainSession = PlainSession(study.take(reply.reply))

    /** Takes in what the app has saved on its own, in the log of a course or, with `null`, in that of the study. */
    fun add(course: String?, lines: Array<String>) {
        val events = lines.mapIndexed { n, line ->
            requireNotNull(readEvent(line).event) { "Line ${n + 1} is not an event" }
        }
        study.add(listOf(EventsToSave(course.orNull(), events)))
    }

    /** The same, if the app has already added it to the history. The calendars are told here. */
    fun update(change: PlainHistoryChange) = study.take(change.change)

    companion object {
        /** All the courses have to be of the same history. */
        @JsStatic
        fun of(courses: Array<DeskCourse>, options: DeskOptions? = null): StudyDesk {
            val own = courses.map { CourseToStudy(it.grader.knownCourse, it.calendar.calendar, it.grader.knownGrader) }
            return StudyDesk(Study(own, numbersOf(options?.numbers), activitiesOf(options?.activities)))
        }
    }
}
