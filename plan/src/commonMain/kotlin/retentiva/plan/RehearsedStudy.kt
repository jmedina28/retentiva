/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/. */

package retentiva.plan

import retentiva.memory.KnownItem
import retentiva.memory.MemoryModel
import retentiva.memory.Rehearsal
import retentiva.progress.AnswerResult
import retentiva.textmap.EngineInternal
import kotlin.math.max

/** What a learner knows in a rehearsal. It starts from what is recorded, and changes nothing of it. */
internal class RehearsedState(from: RecordedState, val rehearsal: Rehearsal, numbers: PlanNumbers) :
    CourseState(from.material, from.model, from.times, numbers) {
    private val fixed = BooleanArray(material.items.size) { from.isInFixedSchedule(it) }

    /** After everything that was recorded, in the order in which it is rehearsed. */
    private var place = 0.0

    init {
        from.lastAsked.copyInto(lastAsked)
        from.dayAsked.copyInto(dayAsked)
        from.lastExercise.copyInto(lastExercise)
        from.dayShown.copyInto(dayShown)
        from.dayRead.copyInto(dayRead)
        from.dayLearned.copyInto(dayLearned)
        from.isLearnedHere.copyInto(isLearnedHere)
        from.wasEverRead.copyInto(wasEverRead)
        from.isWithdrawn.copyInto(isWithdrawn)
        activities += from.activities
        skipped += from.skipped
        reviews += from.reviews.takeLast(MOST_REVIEWS)
        place = max(0.0, lastAsked.maxOrNull() ?: 0.0)
    }

    override fun known(item: Int): KnownItem? = rehearsal.known(item)
    override fun isInFixedSchedule(item: Int): Boolean = fixed[item]
    fun reviewsOn(day: Int): Int = rehearsal.reviewsOn(day)

    fun answer(item: Int, exercise: Int, day: Int, result: AnswerResult, target: Double, busy: (Int, Int) -> Double) {
        val known = known(item)
        val isReview = known != null && known.isAnswered && known.due <= day && known.lastDay != day
        if (isReview && !fixed[item]) {
            reviews += ReviewDone(item, result != AnswerResult.INCORRECT, target)
            // Only the last ones are looked at.
            if (reviews.size > 2 * MOST_REVIEWS) reviews.subList(0, MOST_REVIEWS).clear()
        }
        rehearsal.answer(item, day, result, busy)
        learn(item, day, isHere = true)
        lastExercise[item] = exercise
        lastAsked[exercise] = ++place
        dayAsked[exercise] = day
    }

    fun did(activity: String, exercise: Int, day: Int) {
        activities += ActivityDone(activity, exercise, day, ++place)
    }

    private companion object {
        const val MOST_REVIEWS = 200
    }
}

/** Who studies in a rehearsal. */
@EngineInternal
fun interface RehearsedLearner {
    /** What comes of a question about an item, of which this is known. It is `null` if it is new. */
    fun answer(course: Int, item: Int, known: KnownItem?, day: Int): AnswerResult
}

/** How a day of a rehearsal went. */
@EngineInternal
class RehearsedDay internal constructor(
    /** How many reviews that were due were done, and how many wait. */
    val reviews: Int,
    val waiting: Int,
    val milliseconds: Long,
)

/** The days to come, one after another, with the same planner and the same dates as every day. */
@EngineInternal
class RehearsedStudy internal constructor(
    private val courses: List<PlannedCourse>,
    private val study: StudyChoices,
    private val numbers: PlanNumbers,
    private val targets: List<DoubleArray>,
    /** Those on which there was study, and then those that are rehearsed. */
    private val studyDays: MutableSet<Int>,
) {
    private val planner = DayPlanner(courses, study, numbers)
    private val states = courses.map { it.state as RehearsedState }
    private val average = study.minutes.average()

    init {
        for (state in states) state.isStudyDay = studyDays::contains
    }

    /** The names of the courses, by the number that they have here. */
    val names: List<String> = courses.map { it.id }

    fun minutesOn(day: Int): Int = study.minutesOn(day)
    fun model(course: Int): MemoryModel = states[course].model
    fun itemCount(course: Int): Int = states[course].material.items.size
    fun known(course: Int, item: Int): KnownItem? = states[course].known(item)

    /** What is known of the memory of the learner in a course, which can change while it is rehearsed. */
    fun memoryOf(course: Int): Rehearsal = states[course].rehearsal

    /** Whether an item is studied: it is in use, and the learner has not left it out. */
    fun isStudied(course: Int, item: Int): Boolean = planner.isStudied(course, item)

    /** Whether there is something of a course that is new and could be learned some day. */
    fun isAnyNew(course: Int, day: Int): Boolean = planner.isAnyNew(course, day)

    /** Does all of what the plan of a day has. On the first one, [done] is what was already done. */
    fun study(day: Int, learner: RehearsedLearner, isToday: Boolean = false): RehearsedDay {
        val done = if (isToday) today!! else nothing
        val plan = planner.plan(day, done, isRehearsal = true)
        var count = 0
        // The session gives one event for each activity, however many questions it has.
        val activities = LinkedHashSet<Pair<Int, String>>()
        if (plan.entries.isNotEmpty()) studyDays += day
        for (entry in plan.entries) {
            val n = names.indexOf(entry.course)
            val state = states[n]
            when (entry) {
                is PlannedReview -> {
                    if (entry.part != PlanPart.LEFTOVER) count++
                    val item = state.material.item(entry.item)
                    ask(n, item, state.material.exercise(entry.exercise), day, learner)
                }
                is PlannedUnit -> {
                    val isRead = entry.reading != null && !entry.isShown
                    if (isRead) state.dayRead[state.material.reading(entry.reading!!)] = day
                    for (one in entry.items) {
                        val item = state.material.item(one)
                        if (entry.reading == null && !entry.isShown) state.dayShown[item] = day
                        ask(n, item, state.chooseFirst(item, isRead, numbers.earlyApply), day, learner)
                    }
                }
                is PlannedActivity ->
                    state.did(entry.activity, entry.exercise?.let(state.material::exercise) ?: NONE, day)
            }
            if (entry !is PlannedActivity) entry.activity?.let { activities += n to it }
        }
        for ((n, activity) in activities) states[n].did(activity, NONE, day)
        return RehearsedDay(count, plan.waiting.reviews, plan.milliseconds)
    }

    private fun ask(n: Int, item: Int, exercise: Int, day: Int, learner: RehearsedLearner) {
        val state = states[n]
        val known = state.known(item)?.takeIf { it.isAnswered }
        val result = learner.answer(n, item, known, day)
        state.answer(item, exercise, day, result, targets[n][item]) { on, own ->
            // Those of every course count.
            var reviews = own
            for (one in states) if (one !== state) reviews += one.reviewsOn(on)
            busy(on, reviews)
        }
    }

    /** How busy a day is for the minutes that it has. A day with half of them counts double. */
    private fun busy(day: Int, reviews: Int): Double {
        val own = study.minutesOn(day)
        return if (average == 0.0) reviews.toDouble()
            else if (own == 0) Double.POSITIVE_INFINITY
            else reviews * average / own
    }

    /** What was already done on the first day. */
    internal var today: DoneToday? = null
    private val nothing = DoneToday(
        0, LongArray(courses.size), 0, false, states.map { LongArray(it.material.items.size) },
        states.map { LongArray(it.material.readings.size) }, isNothing = true,
    )
}
