/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/. */

package retentiva.session

import retentiva.course.Course
import retentiva.grading.Attempt
import retentiva.grading.Grader
import retentiva.grading.Language
import retentiva.memory.Fsrs6
import retentiva.memory.MemoryModel
import retentiva.memory.ReviewCalendar
import retentiva.memory.Workload
import retentiva.memory.syllabus
import retentiva.plan.ActivitiesOfTheApp
import retentiva.plan.CourseToPlan
import retentiva.plan.CourseView
import retentiva.plan.DayPlan
import retentiva.plan.PlanNumbers
import retentiva.plan.PlanPart
import retentiva.plan.PlannedActivity
import retentiva.plan.PlannedReview
import retentiva.plan.PlannedUnit
import retentiva.plan.StudiedCourse
import retentiva.plan.StudyPlanner
import retentiva.plan.TimeEstimates
import retentiva.plan.paceOf
import retentiva.progress.AnswerResult
import retentiva.progress.Event
import retentiva.progress.EventsToSave
import retentiva.progress.Fact
import retentiva.progress.History
import retentiva.progress.HistoryChange
import retentiva.progress.SessionKind
import retentiva.textmap.textMap
import kotlin.math.max

/** A course with what is known of it and with what grades it. All of them have to be made from the same version. */
class CourseToStudy(val course: Course, val calendar: ReviewCalendar, val grader: Grader) {
    /** From a history, with the language plug-ins that the course asks for. */
    constructor(
        course: Course,
        history: History,
        languages: Map<String, Language> = emptyMap(),
        model: MemoryModel = Fsrs6(),
    ) : this(course, ReviewCalendar(history, course.id, course.syllabus(), model), Grader(course, languages))
}

/**
 * Everything that a learner studies: what to do on each day and the sessions in which it is done. The app gives it the
 * history and the courses, and saves what it gets from here before giving it back with [take].
 */
class Study(
    courses: List<CourseToStudy>,
    numbers: PlanNumbers = PlanNumbers(),
    activities: ActivitiesOfTheApp? = null,
    /** How long things take. By default, it is measured in the history. */
    estimate: (List<StudiedCourse>) -> TimeEstimates = { paceOf(it) },
) {
    private val courses = courses.sortedBy { it.course.id }
    /** What decides each day. It also offers to lower the target after a break, and to go back. */
    val planner: StudyPlanner = StudyPlanner(
        courses.map { CourseToPlan(it.course, it.calendar, it.grader::canGrade) }, numbers, activities, estimate,
    )
    val history: History = courses.first().calendar.history
    private val order = DailyOrder(::viewOf)
    private val confusions = this.courses.map { Confusions(it) }

    private fun of(course: String): CourseToStudy =
        requireNotNull(courses.firstOrNull { it.course.id == course }) { "The course \"$course\" is not being studied" }

    internal fun viewOf(course: String): CourseView = planner.viewOf(course)
    internal fun graderOf(course: String): Grader = of(course).grader

    /** What to do on a study day. [minutes] are those that there are from now on, if not what is left of the day. */
    fun plan(day: Int, minutes: Int? = null): DayPlan = planner.plan(day, minutes)

    /** Takes in what the app has saved, or what has arrived from another device. */
    fun add(events: List<EventsToSave>) {
        for ((course, own) in events) take(history.add(course, own))
    }

    /** The same, if the app has already added it to the history. The calendars are told here. */
    fun take(change: HistoryChange) {
        for (one in courses) one.calendar.update(change)
        planner.update(change)
    }

    /** Takes in what a session has given, once it is saved, and gives the session with what comes next. */
    fun take(reply: Reply): StudySession {
        add(reply.events)
        return StudySession(this, if (reply.state.type == SessionType.EXAM) reply.state else order.advance(reply.state))
    }

    // Starting

    /** The session of a day. */
    fun start(plan: DayPlan, moment: Moment): StudySession {
        require(plan.day == moment.day) { "The plan is of another day. Make it again" }
        val pending = plan.entries.flatMap { entry ->
            when (entry) {
                is PlannedReview -> listOf(
                    Pending.Ask(
                        entry.course, entry.item, entry.activity, isLeftover = entry.part == PlanPart.LEFTOVER,
                        milliseconds = entry.milliseconds,
                    ),
                )
                is PlannedUnit -> {
                    val asks = entry.items.map { Pending.Ask(entry.course, it, entry.activity, isReview = false) }
                    val show = Pending.Show(
                        entry.course, entry.activity, entry.reading, entry.items, milliseconds = entry.milliseconds,
                    )
                    if (entry.isShown) asks else listOf(show) + asks
                }
                is PlannedActivity ->
                    listOf(Pending.Do(entry.course, entry.activity, entry.exercise, entry.milliseconds))
            }
        }
        val open = plan.entries.filter { it !is PlannedActivity }
            .mapNotNull { entry -> entry.activity?.let { ActivityOf(entry.course, it) } }.distinct()
        val state = SessionState(
            SessionType.DAILY, moment.time, moment.day, moment.device, max(plan.millisecondsLeft, plan.milliseconds),
            pending = pending, open = open,
            others = plan.others.map {
                Pending.Ask(it.course, it.item, isLeftover = true, milliseconds = it.milliseconds)
            },
        )
        return StudySession(this, order.advance(state))
    }

    /**
     * Some questions about the items that the learner chooses. With [counts] as `false`, they do not change what is
     * known. It is chosen before starting.
     */
    fun practice(
        course: String, items: List<String>, count: Int, moment: Moment, counts: Boolean = true,
    ): StudySession {
        require(count >= 1) { "A practice has at least one question" }
        val pending = Drawing(course, viewOf(of(course).course.id), moment.time).practice(items.distinct(), count)
        val state = SessionState(
            SessionType.PRACTICE, moment.time, moment.day, moment.device, pending = pending, counts = counts,
        )
        return StudySession(this, order.advance(state))
    }

    /** The items of a section, those inside it and those that also appear there. With `null`, all of them. */
    fun itemsWithin(course: String, section: String?): List<String> =
        viewOf(course).itemsWithin(section?.let(::listOf))

    /** One of the mock exams of a course. */
    fun exam(course: String, exam: String, moment: Moment): ExamSession {
        val own = of(course).course.mockExams.orEmpty().firstOrNull { it.id == exam }
        requireNotNull(own) { "The course \"$course\" has no exam \"$exam\"" }
        val questions = Drawing(course, viewOf(course), moment.time).exam(own)
        val state = SessionState(
            SessionType.EXAM, moment.time, moment.day, moment.device,
            own.minutes?.let { it * MILLISECONDS_OF_A_MINUTE },
            exam = exam, exams = questions, asked = listOf(AskedItem(course, "")),
        )
        return ExamSession(this, state, own, course)
    }

    // Going on

    /**
     * Goes on with a session that was left, from the text that the app kept. It gives a reply, like anything else: what
     * it has to save is nearly always nothing. What was undone or corrected since the text was written is taken into
     * account. `null` if the text cannot be used, because it is damaged, because another version wrote it, because the
     * day has changed or because it is of an exam, and also if there is nothing left to do or to save. What stopped
     * because the time is over is not `null`: it can go on. With `null`, make another plan: no answer is lost.
     */
    fun open(text: String, moment: Moment): Reply? {
        val saved = readState(text) ?: return null
        val names = (saved.pending + saved.others + listOfNotNull(saved.current)).map { it.course }.distinct()
        if (names.any { name -> courses.none { it.course.id == name } }) return null
        if (saved.type == SessionType.EXAM || saved.type == SessionType.DAILY && saved.day != moment.day) return null
        val answers = answersOf(saved)
        // What the text lacks goes in first, so that it is corrected like the rest.
        val (state, events) = finished(withWhatWasCorrected(withWhatWasRecorded(saved, answers), answers), moment)
        val next = StudySession(this, order.advance(state))
        if (events.isEmpty() && next.step == null && !next.isTimeOver) return null
        return Reply(events, null, false, false, state)
    }

    /**
     * An exam that was left, with the answers that the history already has, which cannot be given again. `null` if the
     * text cannot be used, or if the exam was finished. If every question has its result and it was not finished, all
     * that is left is to finish it, which records nothing more and gives its mark.
     */
    fun openExam(text: String): ExamSession? {
        val saved = readState(text)?.takeIf { it.type == SessionType.EXAM } ?: return null
        val course = saved.asked.firstOrNull()?.course ?: return null
        val own = courses.firstOrNull { it.course.id == course } ?: return null
        val exam = own.course.mockExams.orEmpty().firstOrNull { it.id == saved.exam } ?: return null
        val view = viewOf(course)
        val known = withWhatWasAnswered(saved, course)
        // Those that a new version of the course does not have can no longer be asked.
        val left = known.exams.filter {
            view.exercise(it.exercise) != null && view.item(it.item) != null &&
                (it.result != null || own.grader.canGrade(it.exercise))
        }
        if (saved.isEnded || left.isEmpty()) return null
        val exams = left.map { if (it.result == null) fitting(own.grader, it) else it }
        return ExamSession(this, known.copy(exams = exams), exam, course).gradedAgain()
    }

    /** With the results of the answers of an exam that are in the history, also of those that were undone. */
    private fun withWhatWasAnswered(saved: SessionState, course: String): SessionState {
        val answers = history.log(course).allEntries.map { it.event }
            .filter { event ->
                val fact = event.fact
                fact is Fact.Answer && fact.sessionStart == saved.start && fact.exam == saved.exam &&
                    event.device == saved.device
            }
            .sortedWith(compareBy({ it.time }, { it.order }))
        val exams = saved.exams.toMutableList()
        var used = saved.used
        // The first answers of a question are those of which the text already has the result.
        val had = textMap<Int>()
        fun keyOf(item: String, exercise: String) = "${item.length} $item$exercise"
        for (one in exams) if (one.result != null) {
            val key = keyOf(one.item, one.exercise)
            had[key] = (had[key] ?: 0) + 1
        }
        for (event in answers) {
            val fact = event.fact as Fact.Answer
            val key = keyOf(fact.item, fact.exercise)
            val before = had[key] ?: 0
            if (before > 0) {
                had[key] = before - 1
                continue
            }
            val n = exams.indexOfFirst { it.result == null && it.item == fact.item && it.exercise == fact.exercise }
            if (n < 0) continue
            val first = exams[n]
            val milliseconds = fact.milliseconds ?: 0
            used += max(0, milliseconds - first.milliseconds)
            exams[n] = first.copy(
                response = fact.response,
                inputs = fact.inputs,
                hints = fact.hints,
                isDoubtful = fact.isDoubtful,
                lookedAtText = fact.lookedAtText,
                milliseconds = milliseconds,
                // An empty response is recorded as blank, but it was given.
                isAnswered = !fact.isBlank || fact.response != null,
                isBlank = (event.fact as Fact.Answer).isBlank,
                result = fact.result.written,
                parts = fact.parts.orEmpty().mapValues { it.value.written },
            )
        }
        return saved.copy(exams = exams, used = used)
    }

    /** As not answered, if what was answered no longer fits the exercise. Its time stays. */
    private fun fitting(grader: Grader, one: ExamQuestion): ExamQuestion {
        if (one.response == null && one.generated == null && one.generatedOfQuestions.isEmpty()) return one
        return try {
            grader.grade(one.exercise, one.attempt())
            one
        } catch (_: IllegalArgumentException) {
            ExamQuestion(one.course, one.item, one.exercise, milliseconds = one.milliseconds)
        }
    }

    /** The answers that this device has recorded in a session and that count, in their order. */
    private fun answersOf(saved: SessionState): List<Pair<String, Event>> = courses.flatMap { one ->
        history.log(one.course.id).validEntries.map { it.event }
            .filter { event ->
                val fact = event.fact
                fact is Fact.Answer && fact.sessionStart == saved.start && event.device == saved.device
            }
            .map { one.course.id to it }
    }.sortedWith(compareBy({ it.second.time }, { it.second.order }))

    /** Without what has been undone since the text was written, and with the results as they have been corrected. */
    private fun withWhatWasCorrected(saved: SessionState, answers: List<Pair<String, Event>>): SessionState {
        val changes = mutableListOf<Pair<AskedItem, AskedItem>>()
        for (one in courses) {
            val asked = saved.asked.filter { it.course == one.course.id }
            if (asked.isEmpty()) continue
            val log = history.log(one.course.id)
            val recorded = textMap<AnswerResult>()
            for ((course, event) in answers) {
                val fact = event.fact as Fact.Answer
                if (course == one.course.id) recorded["${event.time} ${event.order} ${fact.item}"] = fact.result
            }
            val amended = textMap<AnswerResult>()
            for (entry in log.validEntries) {
                val fact = entry.event.fact as? Fact.Amendment ?: continue
                val answer = fact.answer
                if (answer.device == saved.device) amended["${answer.time} ${answer.order}"] = fact.result
            }
            for (before in asked) {
                val given = before.given.mapNotNull { own ->
                    val answer = "${own.time} ${own.order}"
                    val original = recorded["$answer ${before.item}"]
                    // A snapshot does not have the earlier answers, so nobody knows whether they were undone.
                    if (original == null && log.isWhole) return@mapNotNull null
                    val result = amended[answer] ?: original
                    if (result == null) own else own.copy(result = result.written)
                }
                if (given != before.given) changes += before to before.copy(given = given)
            }
        }
        changes.sortBy { saved.asked.indexOf(it.first) }
        val (kept, undone) = changes.partition { (_, now) ->
            saved.type != SessionType.PRACTICE && now.given.any { it.settles }
        }
        // Each one that is undone goes before everything else, so the first that was asked is put there the last.
        return (kept + undone.asReversed()).fold(saved) { state, (before, now) -> order.corrected(state, before, now) }
    }

    /** With what the app saved just before it closed, and the text does not have yet. */
    private fun withWhatWasRecorded(saved: SessionState, answers: List<Pair<String, Event>>): SessionState {
        var state = saved
        for ((course, event) in answers) {
            val fact = event.fact as Fact.Answer
            if (state.askedOf(course, fact.item)?.given.orEmpty().any { it.isOf(event) }) continue
            val ask = askFor(state, course, fact)
            // In a practice, a question that is not coming is one that came back when its answer was undone.
            val isBack = state.type == SessionType.PRACTICE && ask != state.current && ask !in state.pending
            if (isBack) state = answeredAgain(state, course, fact.item, answers)
            state = answered(state.copy(pending = state.pending - ask), ask, event, fact.day)
        }
        val current = state.current
        if (current is Pending.Show && current.isLast && wasShown(current, state.day)) {
            val milliseconds = timeOfShowing(current, state)
            state = order.shown(state.copy(used = state.used + milliseconds), current)
        }
        if (current is Pending.Do && viewOf(current.course).wasDoneOn(current.activity, state.day)) {
            val done = factsOf(state, current.course).lastOrNull {
                it is Fact.Activity && it.activity == current.activity && !it.isSkipped
            } as Fact.Activity?
            val milliseconds = done?.milliseconds ?: 0
            state = state.copy(current = null, used = state.used + milliseconds, things = state.things + 1)
        }
        return state
    }

    /** Without one of the undone answers of an item, whose question has been answered again. */
    private fun answeredAgain(
        state: SessionState, course: String, item: String, answers: List<Pair<String, Event>>,
    ): SessionState {
        val asked = state.askedOf(course, item)
        if (asked == null || !history.log(course).isWhole) return state
        val undone = asked.given.firstOrNull { old ->
            old.isAsked && answers.none { (own, event) -> own == course && old.isOf(event) }
        } ?: return state
        return state.copy(asked = state.asked.map { if (it == asked) it.copy(given = it.given - undone) else it })
    }

    private fun askFor(state: SessionState, course: String, fact: Fact.Answer): Pending.Ask {
        val current = state.current as? Pending.Ask
        if (current != null && current.course == course && current.item == fact.item) return current
        val pending = state.pending.filterIsInstance<Pending.Ask>()
            .firstOrNull { it.course == course && it.item == fact.item && it.isRepeat == fact.isRepeat }
        return pending ?: Pending.Ask(course, fact.item, isTry = !fact.counts)
    }

    private fun wasShown(show: Pending.Show, day: Int): Boolean {
        val view = viewOf(show.course)
        return if (show.reading != null) view.wasReadOn(show.reading, day)
        else show.items.none { view.hasToBeShown(it, day) }
    }

    /** What this device has recorded in a course since a session began. */
    private fun factsOf(state: SessionState, course: String): List<Fact> = history.log(course).validEntries
        .map { it.event }.filter { it.device == state.device && it.time >= state.start }.map { it.fact }

    /** How long it took here. Nothing, if it was shown on another device. */
    private fun timeOfShowing(show: Pending.Show, state: SessionState): Long {
        val view = viewOf(show.course)
        val facts = factsOf(state, show.course)
        if (show.reading == null) {
            val own = facts.lastOrNull { it is Fact.Introduction && it.item in show.items } as Fact.Introduction?
            return own?.let { view.timeOfIntroduction(it.item, it.milliseconds) } ?: 0
        }
        val own = facts.lastOrNull { it is Fact.Reading && it.reading == show.reading } as Fact.Reading? ?: return 0
        // The event has all its pieces, and the ones before this one are already counted.
        return view.timeOfReading(show.reading, own.milliseconds?.let { max(0, it - state.readingBefore(show)) })
    }

    /** How long the earlier pieces took. What is left of another reading that was not finished is not counted. */
    private fun SessionState.readingBefore(show: Pending.Show): Long = if (show.from == 0) 0 else reading

    // What comes of each step

    /** The session after an answer, without what comes next. */
    internal fun answered(state: SessionState, ask: Pending.Ask, event: Event, day: Int): SessionState {
        val fact = event.fact as Fact.Answer
        val view = viewOf(ask.course)
        val isRight = fact.result != AnswerResult.INCORRECT
        val isAsked = fact.result != AnswerResult.NOT_ASKED
        val before = state.askedOf(ask.course, ask.item) ?: AskedItem(ask.course, ask.item, ask)
        // A right try counts, so if it is amended to wrong it is a failure like any other.
        val isTry = ask.isTry && !fact.counts
        val own = Given(fact.exercise, fact.result.written, event.time, event.order, fact.isRepeat, isTry)
        val asked = before.copy(given = before.given + own)
        val next = state.copy(
            asked = if (state.askedOf(ask.course, ask.item) == null) state.asked + asked
            else state.asked.map { if (it.course == ask.course && it.item == ask.item) asked else it },
            used = state.used + view.timeOfAnswer(fact.exercise, fact.milliseconds, isRight, hasCorrection = true),
        )
        // It is right, but something else was asked for. The same question stays on the screen.
        if (!isAsked) return next.copy(current = ask.copy(exercise = fact.exercise))
        if (state.type == SessionType.PRACTICE) {
            return next.copy(current = null, questions = next.questions + 1, last = ItemOf(ask.course, ask.item))
        }
        val after = order.answered(next, ask, isRight)
        if (isRight || day != state.day) return if (day != state.day) after.copy(isEnded = true) else after
        val place = courses.indexOfFirst { it.course.id == ask.course }
        val other = confusions[place].confusedWith(fact, day) ?: return after
        val pair = Pending.Compare(ask.course, ask.item, other)
        val isKnown = after.compared.any {
            it.course == pair.course &&
                (it.item == pair.item && it.other == other || it.item == other && it.other == pair.item)
        }
        if (isKnown) return after
        return after.copy(compared = after.compared + pair, pending = listOf(pair) + after.pending)
    }

    internal fun shown(state: SessionState, now: Pending, milliseconds: Long, moment: Moment): Reply {
        val view = viewOf(now.course)
        val rest = state.copy(isEnded = state.type == SessionType.DAILY && moment.day != state.day)
        val fact: Fact?
        val next: SessionState
        when (now) {
            is Pending.Show -> if (now.reading == null) {
                fact = Fact.Introduction(now.items.first(), moment.day, milliseconds = milliseconds)
                val time = view.timeOfIntroduction(now.items.first(), milliseconds)
                next = order.shown(rest.copy(used = rest.used + time), now)
            } else {
                val sum = rest.readingBefore(now) + milliseconds
                fact = if (now.isLast) Fact.Reading(now.reading, moment.day, milliseconds = sum) else null
                val counted = rest.copy(used = rest.used + view.timeOfReading(now.reading, milliseconds), reading = sum)
                next = order.shown(counted, now)
            }
            is Pending.Do -> {
                fact = Fact.Activity(now.activity, moment.day, now.exercise, milliseconds)
                next = rest.copy(current = null, used = rest.used + milliseconds, things = rest.things + 1)
            }
            is Pending.Compare -> {
                fact = null
                val time = minOf(milliseconds, MILLISECONDS_OF_A_MINUTE)
                next = rest.copy(current = null, used = rest.used + time, things = rest.things + 1)
            }
            is Pending.Ask -> error("A question has to be answered")
        }
        val event = fact?.let { eventFor(now.course, it, moment) }
        val (after, finished) = finished(next, moment)
        return Reply(listOfNotNull(event) + finished, null, false, false, after)
    }

    internal fun trying(state: SessionState, show: Pending.Show): SessionState = order.trying(state, show)

    /** The activities of which nothing is left, and the events that say so. */
    internal fun finished(state: SessionState, moment: Moment): Pair<SessionState, List<EventsToSave>> {
        if (state.open.isEmpty()) return state to emptyList()
        // Without what was answered elsewhere or set aside, which is not yet out of the session.
        val pending = order.left(state)
        val done = state.open.filter { one ->
            pending.none { it.course == one.course && it.activity == one.activity }
        }
        if (done.isEmpty()) return state to emptyList()
        val events = done.filter { !viewOf(it.course).wasDoneOn(it.activity, moment.day) }
            .map { eventFor(it.course, Fact.Activity(it.activity, moment.day), moment) }
        return state.copy(open = state.open - done.toSet()) to events
    }

    /** Whether the history can take these events. From a snapshot, only what goes after what is known. */
    internal fun accepts(events: List<EventsToSave>): Boolean = events.groupBy { it.course }
        .all { (course, own) -> history.log(course).accepts(own.flatMap { it.events }) }

    internal fun eventFor(course: String, fact: Fact, moment: Moment): EventsToSave {
        val workload = if (fact is Fact.Answer) workloadFor(course, fact.item) else null
        val event = of(course).calendar.eventFor(fact, moment.time, moment.device, moment.deviceType, workload)
        return EventsToSave(course, listOf(event))
    }

    /** The event of an answer that has yet to be recorded, with what it is worth now. */
    internal fun gradedAgain(course: String, event: Event, fact: Fact.Answer): Event =
        of(course).calendar.gradedAgain(event, fact, workloadFor(course, fact.item))

    /** That of all the courses, if there are several. */
    private fun workloadFor(course: String, item: String): Workload? {
        if (courses.size == 1) return null
        val own = of(course).calendar
        return own.workloadWith(courses.map { it.calendar }.filter { it !== own }, item)
    }

    private companion object {
        const val MILLISECONDS_OF_A_MINUTE = 60_000L
    }
}
