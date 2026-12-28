/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/. */

package retentiva.plan

import retentiva.course.Action
import retentiva.course.Activity
import retentiva.course.ActivityOverride
import retentiva.course.Course
import retentiva.course.Phase
import retentiva.course.activitiesOf

/** The day 0 is the first of January of 1970, a Thursday, and weeks start on Monday. */
private const val THURSDAY = 3
internal const val DAYS_OF_A_WEEK = 7

/** From 0, for Monday, to 6. */
internal fun dayOfWeek(day: Int): Int = (day + THURSDAY).mod(DAYS_OF_A_WEEK)

/** Which activities of a course there are on a day, and which it is the turn of. */
internal class Activities(
    private val state: CourseState,
    private val choices: CourseChoices,
    private val study: StudyChoices,
    private val ofTheApp: ActivitiesOfTheApp?,
) {
    private val plan = state.material.course.studyPlan

    /** The activities of a day, whether or not it is their turn. */
    fun on(day: Int): List<Activity> = on(day, phaseOn(day.toLong()))

    /** The same, today, in this phase and in those to come: what stops in one of them can go on in another. */
    fun everOn(day: Int): List<List<Activity>> {
        val exam = choices.examDate ?: return listOf(on(day, null))
        val starts = plan?.phases.orEmpty().map { startOf(it, exam) }.filter { it > day }
        // After the exam there is none.
        return ((starts + day.toLong()).map(::phaseOn) + null).distinct().map { on(day, it) }
    }

    private fun phaseOn(day: Long): Phase? = choices.examDate?.takeIf { day <= it }?.let { exam ->
        // Of two that start on the same day, the last one.
        plan?.phases.orEmpty().filter { day >= startOf(it, exam) }.asReversed().minByOrNull { it.weeksBefore }
    }

    private fun startOf(phase: Phase, exam: Int): Long = exam - DAYS_OF_A_WEEK.toLong() * phase.weeksBefore

    private fun on(day: Int, phase: Phase?): List<Activity> {
        val all = activitiesOf(state.material.course).map { activity ->
            val before = activity.with(phase?.overrides?.get(activity.id))
            val after = before.with(choices.planChanges[activity.id])
            // The learner cannot leave the reviews out like this: what is due would be lost.
            if (after.action == Action.REVIEW && after.perWeek == 0) after.copy(perWeek = before.perWeek) else after
        }
        return ofTheApp?.on(state.material.course, day, all) ?: all
    }

    private fun Activity.with(change: ActivityOverride?): Activity = if (change == null) this else copy(
        action = change.action ?: action,
        from = change.from ?: from,
        count = change.count ?: count,
        minutes = change.minutes ?: minutes,
        perWeek = change.perWeek ?: perWeek,
        fixed = change.fixed ?: fixed,
    )

    private fun doneThisWeek(name: String, day: Int): List<ActivityDone> =
        state.activities.filter { it.name == name && it.day in day - dayOfWeek(day)..day }

    /** How many times something has yet to be done this week. Something of every day, one: that of today. */
    fun missingThisWeek(activity: Activity, day: Int): Int =
        activity.perWeek?.let { it - doneThisWeek(activity.id, day).size } ?: 1

    /** Those that are to be done on a day, and have not been done or skipped yet. */
    fun dueOn(day: Int): List<Activity> =
        turnsOn(day).filterNot { activity -> state.activities.any { it.name == activity.id && it.day == day } }

    /** Those whose turn is on a day, although they have already been done. */
    fun turnsOn(day: Int): List<Activity> {
        val studyDays = (0 until DAYS_OF_A_WEEK).filter { study.minutes[it] > 0 || it == dayOfWeek(day) }
        val turn = studyDays.indexOf(dayOfWeek(day)) + 1
        return on(day).filter { activity ->
            val done = doneThisWeek(activity.id, day)
            val times = activity.perWeek
            if (activity.id to day in state.skipped) false
            else times == null || done.any { it.day == day } || done.size < timesUntil(turn, times, studyDays.size)
        }
    }
}

/** How many times something has to have been done on some of the study days of the week, rounded up. */
private fun timesUntil(turn: Int, times: Int, days: Int): Long = (turn.toLong() * times + days - 1) / days

/** An activity that was done. */
internal class ActivityDone(val name: String, val exercise: Int, val day: Int, val place: Double)

/**
 * Activities that depend on how the learner is doing, or on anything else that a course cannot describe. It receives
 * those that the course has for a day, with the changes of the phase and of the learner, and gives those that are used.
 * It has to give the same on every device.
 */
fun interface ActivitiesOfTheApp {
    fun on(course: Course, day: Int, activities: List<Activity>): List<Activity>
}
