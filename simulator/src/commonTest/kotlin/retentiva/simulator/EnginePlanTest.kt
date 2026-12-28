/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/. */

package retentiva.simulator

import retentiva.course.Course
import retentiva.memory.ReviewCalendar
import retentiva.memory.syllabus
import retentiva.plan.CourseToPlan
import retentiva.plan.PlannedReview
import retentiva.plan.PlannedUnit
import retentiva.plan.StudyPlanner
import retentiva.progress.Fact
import retentiva.progress.History
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Invented learners who do what the engine plans for them. */
class EnginePlanTest {
    private val person = Person(3, TrueMemory.AS_THE_MODEL, Habits(minutes = 15.0))

    /** What was done on a day is what the planner says with what was known before that day. */
    @Test
    fun eachDayIsTheOneOfThePlanner() {
        var course: Course? = null
        val way = THE_ENGINE.copy(plan = { own -> EnginePlan(own).also { course = own } })
        val events = study(person, way, 40, 500).history.log(COURSE).events
        fun dayOf(fact: Fact) = when (fact) {
            is Fact.Answer -> fact.day
            is Fact.Reading -> fact.day
            else -> error("Nobody records this")
        }
        for (day in listOf(0, 1, 5, 20, 39).map { it + FIRST_DAY }) {
            val history = History("s")
            history.add(COURSE, events.filter { dayOf(it.fact) < day })
            val calendar = ReviewCalendar(history, COURSE, course!!.syllabus())
            val planned = StudyPlanner(listOf(CourseToPlan(course!!, calendar))).plan(day, 15).entries.flatMap {
                when (it) {
                    is PlannedReview -> listOf(it.item)
                    is PlannedUnit -> it.items
                    else -> error("There are no activities")
                }
            }
            val done = events.map { it.fact }.filterIsInstance<Fact.Answer>().filter { it.day == day }.map { it.item }
            // The time is over a little before or after what was expected.
            assertEquals(planned.take(done.size), done)
            assertTrue(done.isEmpty() || done.size > planned.size / 2, "${done.size} of ${planned.size}")
        }
    }

    /** The engine starts from having seen what is introduced without recalling it, so it comes back sooner. */
    @Test
    fun whatIsIntroducedComesBackSooner() {
        fun factsOf(areIntroduced: Boolean): List<Fact> {
            val way = THE_ENGINE.copy(areIntroduced = areIntroduced)
            return study(person, way, 1, 500).history.log(COURSE).events.map { it.fact }
        }
        val (read, introduced) = listOf(false, true).map(::factsOf)
        assertTrue(read.any { it is Fact.Reading } && read.none { it is Fact.Introduction })
        assertTrue(introduced.any { it is Fact.Introduction } && introduced.none { it is Fact.Reading })
        // It is the same text, and takes the same.
        assertEquals(listOf(20_000L), introduced.mapNotNull { (it as? Fact.Introduction)?.milliseconds }.distinct())
        fun latest(facts: List<Fact>) = facts.mapNotNull { (it as? Fact.Answer)?.due }.max()
        assertTrue(latest(introduced) < latest(read), "${latest(introduced)} and ${latest(read)}")
    }
}
