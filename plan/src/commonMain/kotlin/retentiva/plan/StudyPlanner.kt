/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/. */

package retentiva.plan

import retentiva.course.Course
import retentiva.course.OnTargetIncrease
import retentiva.memory.ReviewCalendar
import retentiva.progress.Fact
import retentiva.progress.HistoryChange
import retentiva.textmap.EngineInternal
import kotlin.math.max

/** A course that shares the minutes of the day. */
class CourseToPlan(
    val course: Course,
    val calendar: ReviewCalendar,
    /** Whether the engine can grade an exercise. It is `canGrade` of the grader. */
    val canGrade: (String) -> Boolean = { true },
)

/**
 * Says what to do on a day, from everything that the learner has done. `docs/plan-and-session.md` has every rule.
 *
 * It needs the whole history. Tell it with [update] of everything that is added, after the calendars: if not, it would
 * go on asking what was already answered.
 */
class StudyPlanner(
    courses: List<CourseToPlan>,
    private val numbers: PlanNumbers = PlanNumbers(),
    private val activities: ActivitiesOfTheApp? = null,
    /** How long things take. By default, it is measured in the history. */
    private val estimate: (List<StudiedCourse>) -> TimeEstimates = { paceOf(it) },
) {
    // The order in which the app gives them says nothing.
    private val courses = courses.sortedBy { it.course.id }
    private val materials = this.courses.map { Material(it.course, it.canGrade) }
    private val history = requireNotNull(courses.firstOrNull()) { "There are no courses to plan" }.calendar.history
    private var states: List<RecordedState>? = null

    /** Whether something has been recorded since the time estimates were computed. */
    private var isPaceOld = false

    init {
        require(courses.all { it.calendar.history === history }) { "The calendars are not of the same history" }
        for ((one, next) in this.courses.zipWithNext()) {
            require(one.course.id != next.course.id) { "The course \"${one.course.id}\" is twice" }
        }
        for (one in courses) require(one.course.version == one.calendar.version) {
            "The calendar of \"${one.course.id}\" is of another version of the course. Make both from the same one"
        }
    }

    /** Takes in what has changed in the history. */
    fun update(change: HistoryChange) {
        if (change.added == 0) return
        isPaceOld = true
        states?.forEachIndexed { n, state -> state.update(change.of(courses[n].calendar.course)) }
    }

    private fun statesNow(): List<RecordedState> {
        val known = states
        if (known != null && !isPaceOld) return known
        val estimates = estimate(courses.map { StudiedCourse(it.course, history.log(it.calendar.course)) })
        isPaceOld = false
        val times = courses.map { expectedTimes(estimates, it.course, numbers) }
        if (known != null) return known.onEachIndexed { n, state -> state.times = times[n] }
        return courses.indices.map { n ->
            RecordedState(courses[n].calendar, materials[n], times[n], numbers)
        }.also { all ->
            states = all
            for (state in all) state.isStudyDay = { day ->
                all.any { day in it.studyDays } || outside.any { it.day == day && !it.isSkipped }
            }
        }
    }

    /** What the session looks at in a course. The time estimates are those of the last plan. */
    @EngineInternal
    fun viewOf(course: String): CourseView {
        val n = courses.indexOfFirst { it.course.id == course }
        require(n >= 0) { "The course \"$course\" is not among those that are planned" }
        return CourseView((states ?: statesNow())[n].also { it.refresh() }, numbers)
    }

    /**
     * What to do on a study day. [minutes] are those that there are from now on, if they are not what is left of the
     * ones that the learner chose for that day: to study only ten more, for example.
     */
    fun plan(day: Int, minutes: Int? = null): DayPlan = plannerOf().plan(day, doneOn(day), minutesOf(minutes))

    private fun minutesOf(minutes: Int?): Int? {
        require(minutes == null || minutes in 0..MINUTES_OF_A_DAY) {
            "The minutes go from 0 to $MINUTES_OF_A_DAY, which are those of a day"
        }
        return minutes
    }

    private fun plannerOf(): DayPlanner {
        val states = statesNow()
        for (state in states) state.refresh()
        val study = studyChoices(history, numbers)
        val planned = states.indices.map { n ->
            val choices = courseChoices(history, courses[n].calendar.course)
            val order = LearningOrder(materials[n], choices)
            PlannedCourse(states[n], order, Activities(states[n], choices, study, activities))
        }
        return DayPlanner(planned, study, numbers)
    }

    /** The day of the exam of each course, if the learner has said it. */
    @EngineInternal
    fun examDates(): Map<String, Int?> =
        courses.associateBy({ it.course.id }) { courseChoices(history, it.calendar.course).examDate }

    /** How often the first question about something is right in each course, starting from what is usual. */
    @EngineInternal
    fun firstAnswers(): List<Double> = statesNow().map { state ->
        (state.firstRight + numbers.recallOfNew * ASSUMED_ANSWERS) / (state.firstAnswers + ASSUMED_ANSWERS)
    }

    /**
     * On how many of the days that have minutes there was study, in the last four weeks before [day]. `null` if nobody
     * knows: it takes two weeks since the first day of study.
     *
     * The latest break of a week or more is left out, as if it had not gone by, also if it goes on until today: it says
     * little about what comes next. The ones before it count.
     */
    @EngineInternal
    fun habitOn(day: Int): Habit? {
        val studied = HashSet(daysOutside())
        for (state in statesNow()) studied += state.studyDays
        val before = studied.filter { it < day }.sorted()
        if (before.isEmpty()) return null
        val pauses = (before + day).zipWithNext { left, back -> left + 1 until back }
        val pause = pauses.lastOrNull { it.count() >= DAYS_OF_A_WEEK } ?: IntRange.EMPTY
        val end = if (day - 1 in pause) pause.first else day
        if (end - before.first() < LEAST_DAYS_OF_HABIT) return null
        val study = studyChoices(history, numbers)
        val counted = (before.first() until day).filter { it !in pause }.takeLast(DAYS_OF_HABIT)
            .filter { study.minutesOn(it) > 0 }
        val count = counted.count { it in studied }
        if (counted.size < DAYS_OF_A_WEEK || count < 2) return null
        return Habit(count, counted.size)
    }

    /**
     * The days to come from [day] on, to try what would come of them. With [minutes], seven numbers from Monday to
     * Sunday, or with a [target], as if the learner chose them today.
     */
    @EngineInternal
    fun rehearsal(day: Int, minutes: List<Int>? = null, target: Double? = null): RehearsedStudy {
        val states = statesNow()
        for (state in states) state.refresh()
        val chosen = studyChoices(history, numbers)
        val study = if (minutes == null) chosen else StudyChoices(minutes, chosen.limitsNewMaterial)
        val targets = states.indices.map { n ->
            DoubleArray(materials[n].items.size) { item ->
                target ?: courses[n].calendar.targetRetentionOf(materials[n].items[item].section)
            }
        }
        val planned = states.indices.map { n ->
            val calendar = courses[n].calendar
            val memory = calendar.rehearsal(materials[n].items.map { it.id },
                target?.let { chosenTarget -> { chosenTarget } })
            val state = RehearsedState(states[n], memory, numbers)
            val choices = courseChoices(history, calendar.course)
            PlannedCourse(state, LearningOrder(materials[n], choices), Activities(state, choices, study, activities))
        }
        val studyDays = HashSet(daysOutside()).also { all -> for (state in states) all += state.studyDays }
        return RehearsedStudy(planned, study, numbers, targets, studyDays).also { it.today = doneOn(day) }
    }

    private fun doneOn(day: Int): DoneToday {
        val done = statesNow().map { it.doneOn(day, numbers) }
        val outside = outside.filter { it.day == day }.sumOf { it.milliseconds ?: 0 }
        return DoneToday(
            done.sumOf { it.milliseconds } + outside, LongArray(done.size) { done[it].onNew },
            done.sumOf { it.onActivities } + outside, done.any { it.isAnyReview },
            done.map { it.ofItems }, done.map { it.ofReadings },
        )
    }

    /** What was recorded in the log of the whole study: something that belongs to no course. */
    private val outside: List<Fact.Activity> get() = history.whole.valid.mapNotNull { it.fact as? Fact.Activity }
    private fun daysOutside(): Set<Int> = outside.filter { !it.isSkipped }.mapTo(HashSet()) { it.day }

    /**
     * A lower target until the learner catches up, if the reviews that wait on a day would take more than all its
     * minutes or, if it is a day off, those of the next one that has any. `null` if they would not, or if no section
     * asks for more than what is offered.
     */
    fun offerToLower(day: Int): TargetOffer? {
        val plan = plan(day)
        val study = studyChoices(history, numbers)
        val minutes = (day until day + DAYS_OF_A_WEEK).firstNotNullOfOrNull { study.minutesOn(it).takeIf { it > 0 } }
        if (minutes == null || plan.waiting.milliseconds <= minutes * MILLISECONDS_OF_A_MINUTE) return null
        val target = numbers.targetAfterBreak
        val changes = courses.indices.flatMap { n ->
            OwnTargets(courses[n].calendar, materials[n]).loweredTo(target).map { SettingOf(courses[n].course.id, it) }
        }
        if (changes.isEmpty()) return null
        val planner = plannerOf()
        val then = courses.indices.sumOf { n ->
            val calendar = courses[n].calendar
            val rehearsal = calendar.rehearsal(materials[n].items.map { it.id }) {
                minOf(calendar.targetRetentionOf(it), target)
            }
            planner.countDue(n, day, rehearsal::known)
        }
        return TargetOffer(target, courses.indices.sumOf { planner.countDue(it, day) }, then, changes)
    }

    /**
     * What has to be recorded to go back to the targets that there were before lowering them, one by one and in this
     * order. Nothing if no target was lowered to catch up, or if some review still waits. Nor where raising the target
     * brings the reviews forward, because all of them would be overdue again.
     */
    fun offerToRestore(day: Int): List<SettingOf> {
        val changes = courses.indices.filter { !isRescheduled(it) }.flatMap { n ->
            OwnTargets(courses[n].calendar, materials[n]).restored().map { SettingOf(courses[n].course.id, it) }
        }
        return if (changes.isEmpty() || plan(day).waiting.reviews > 0) emptyList() else changes
    }

    private fun isRescheduled(n: Int): Boolean {
        val sections = courses[n].course.sections.orEmpty().map { it.id } + null
        return sections.any { courses[n].calendar.rulesOf(it).onTargetIncrease == OnTargetIncrease.RESCHEDULE }
    }

    private companion object {
        /** How many answers say what is usual, before the learner's own. */
        const val ASSUMED_ANSWERS = 20
        const val DAYS_OF_HABIT = 28
        const val LEAST_DAYS_OF_HABIT = 14
    }
}

/** On how many days somebody has studied, out of those on which they could. */
@EngineInternal
class Habit internal constructor(val studied: Int, val days: Int) {
    val share: Double get() = studied.toDouble() / days
}
