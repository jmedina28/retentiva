/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/. */

package retentiva.simulator

import retentiva.course.Course
import retentiva.course.Rules
import retentiva.plan.CourseToPlan
import retentiva.plan.PlanNumbers
import retentiva.plan.PlannedActivity
import retentiva.plan.PlannedReview
import retentiva.plan.PlannedUnit
import retentiva.plan.StudyPlanner
import kotlin.math.ceil

/** What the engine does if a course says nothing else. */
val THE_ENGINE: Way = Way("the engine", Rules(), plan = ::EnginePlan)

/**
 * The plan that the engine makes for each day, once, from what the learner has done until then. It measures how long
 * things take, and does not know what they really cost.
 *
 * What is failed is not asked again on the same day: every way of studying does it, and here it would only take time.
 */
class EnginePlan(private val course: Course, private val numbers: PlanNumbers = PlanNumbers()) : DailyPlan {
    constructor(course: Course) : this(course, PlanNumbers())

    private var day: Int? = null
    private val left = ArrayDeque<Choice>()

    override fun next(today: Today): Choice? {
        if (day != today.day) {
            day = today.day
            left.clear()
            val planner = StudyPlanner(listOf(CourseToPlan(course, today.calendar)), numbers)
            for (entry in planner.plan(today.day, ceil(today.secondsLeft / 60).toInt()).entries) when (entry) {
                is PlannedReview -> left += Choice.Review(entry.item)
                is PlannedUnit -> left += entry.items.map(Choice::New)
                is PlannedActivity -> error("The invented course has no activities")
            }
        }
        return left.removeFirstOrNull()
    }
}
