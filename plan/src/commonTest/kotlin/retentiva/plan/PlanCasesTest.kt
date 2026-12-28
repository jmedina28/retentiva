/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/. */

package retentiva.plan

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import retentiva.progress.Fact
import kotlin.test.Test
import kotlin.test.assertEquals

/** Whole days, written as data: what the course has, what was done before and what the plan gives. */
class PlanCasesTest {
    @Test
    fun eachDayHasThePlanOfTheDocument() = runCases("plans.json") { case ->
        val own = case["course"]
        val courses = if (own is JsonArray) own.map { smallCourse(it as JsonObject) }
            else listOf(smallCourse(own.asObject))
        val correction = case["correction"]?.asInt?.toDouble() ?: 0.0
        val notGraded = case["notGraded"].asList.map { it.asText!! }
        val study = SmallStudy(courses, correction = correction, notGraded = notGraded)
        // From now on, it only takes in what changes.
        study.planner.plan(1)
        for ((name, value) in case["settings"].asObject) {
            val course = if (name in listOf("dailyMinutes", "limitNewMaterial")) null else courses.first().id
            val (setting, section) = name.split(' ').let { it[0] to it.getOrNull(1) }
            study.record(course, Fact.Setting(setting, value, section), 1)
        }
        for (one in case["done"].asList) {
            val text = one.asText!!
            // With several courses, each line says of which one it is.
            if (courses.size == 1) study.record(text)
            else study.record(text.substringAfter(": "), text.substringBefore(": "))
        }
        val plan = study.planner.plan(case.getValue("day").asInt, case["minutes"]?.asInt)
        val expected = case["plan"].asList.map { it.asText }
        assertEquals(expected.joinToString("\n"), describe(plan, courses.size > 1).joinToString("\n"))
        // The same plan comes out of the saved history, whatever the order in which it is read.
        val again = SmallStudy(courses, correction = correction, notGraded = notGraded)
        for (log in listOf(null) + courses.map { it.id }) {
            val change = again.history.add(log, study.history.log(log).events.reversed())
            for (calendar in again.calendars) calendar.update(change)
            again.planner.update(change)
        }
        val second = again.planner.plan(case.getValue("day").asInt, case["minutes"]?.asInt)
        assertEquals(describe(plan), describe(second), "From the saved history")
    }
}
