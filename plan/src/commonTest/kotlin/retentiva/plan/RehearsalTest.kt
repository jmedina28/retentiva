/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/. */

package retentiva.plan

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import retentiva.memory.KnownItem
import retentiva.progress.AnswerResult
import retentiva.progress.Fact
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals

/** With the same answers, the days that are rehearsed are the ones that come out when they are recorded for real. */
class RehearsalTest {
    private fun courseOf(random: Random, id: String): JsonObject {
        val items = (0 until random.nextInt(5, 80)).joinToString(",") { n ->
            val place = if (random.nextInt(3) == 0) ""","reading":"r${random.nextInt(4)}""""
                else if (random.nextBoolean()) ""","introduction":{"text":"x"}""" else ""
            // They take different times, so it matters which one is asked.
            val exercises = listOf("recall" to 20, "recall" to 35, "complete" to 50).take(random.nextInt(1, 4))
                .joinToString(",") { (level, seconds) -> """{"level":"$level","context":"$seconds"}""" }
            """{"id":"$id$n","priority":${random.nextInt(1, 4)},"section":"s${random.nextInt(2)}"$place,
            "exercises":[$exercises]}"""
        }
        // The personal factor stays as it was in a rehearsal, and it would change.
        val rules = listOf("", """"schedule":[1,3,9],""", """"balanceWorkload":false,""", "").random(random)
        val activities = listOf(
            "", """{"id":"new","action":"learn","count":3,"perWeek":4}""",
            """{"id":"drill","action":"practice","count":4,"perWeek":3,"fixed":true},
            {"id":"talk","action":"external","minutes":2,"perWeek":2}""",
        ).random(random)
        // Some are only read, when nearly everything else has been learned.
        val alone = (0..3).joinToString(",") { """{"id":"alone$it","section":"s1","priority":1}""" }
        return Json.parseToJsonElement(
            """{"id":"$id","sections":["s0","s1"],"readings":["r0","r1","r2","r3",$alone],"items":[$items],
            "rules":{$rules"personalize":false},
            "studyPlan":{"activities":[$activities]}}""",
        ) as JsonObject
    }

    /** Always the same for the same question. */
    private fun resultOf(course: String, item: String, day: Int): AnswerResult =
        when ("$course $item $day".hash() % 10) {
            0, 1 -> AnswerResult.INCORRECT
            2 -> AnswerResult.PARTIAL
            else -> AnswerResult.CORRECT
        }

    private fun String.hash(): Int = (fold(7) { sum, one -> sum * 31 + one.code } ushr 8) and 0xFFFF

    private fun SmallStudy.studyFor(day: Int): RehearsedDay {
        val plan = planner.plan(day)
        var reviews = 0
        val activities = LinkedHashSet<Pair<String, String>>()
        fun answer(course: String, item: String, exercise: String) =
            record(course, Fact.Answer(item, exercise, day, resultOf(course, item, day), milliseconds = 1), day)
        for (entry in plan.entries) {
            val course = entry.course
            when (entry) {
                is PlannedReview -> {
                    if (entry.part != PlanPart.LEFTOVER) reviews++
                    answer(course, entry.item, entry.exercise)
                }
                is PlannedUnit -> {
                    entry.reading?.let { record(course, Fact.Reading(it, day, milliseconds = 1), day) }
                    for (item in entry.items) {
                        val isIntroduced = entry.reading == null && !entry.isShown
                        if (isIntroduced) record(course, Fact.Introduction(item, day, milliseconds = 1), day)
                        answer(course, item, planner.viewOf(course).choose(item)!!.id)
                    }
                }
                is PlannedActivity -> record(course, Fact.Activity(entry.activity!!, day, entry.exercise, 1), day)
            }
            if (entry !is PlannedActivity) entry.activity?.let { activities += course to it }
        }
        for ((course, activity) in activities) record(course, Fact.Activity(activity, day), day)
        return RehearsedDay(reviews, plan.waiting.reviews, plan.milliseconds)
    }

    private fun RehearsedDay.text() = "$reviews reviews, $waiting wait, $milliseconds ms"

    @Test
    fun theDaysAreTheSameOnesThatWouldBeRecorded() {
        for (seed in 1..60) {
            val random = Random(seed)
            val courses = List(random.nextInt(1, 3)) { smallCourse(courseOf(random, "c$it")) }
            val study = SmallStudy(courses, isBalanced = true)
            val minutes = List(7) { if (random.nextInt(6) == 0) 0 else random.nextInt(4, 25) }
            study.record(null, Fact.Setting.dailyMinutes(minutes), 1)
            for (day in 10..24) if (random.nextInt(4) > 0) study.studyFor(day)
            // Somebody who left right after reading, and has reviews to do before what is new.
            for (course in courses) for (reading in listOf("r0", "r1")) if (random.nextBoolean()) {
                study.record(course.id, Fact.Reading(reading, 24, milliseconds = 1), 24)
            }
            val rehearsed = study.planner.rehearsal(25)
            val learner = object : RehearsedLearner {
                override fun answer(course: Int, item: Int, known: KnownItem?, day: Int): AnswerResult {
                    val name = rehearsed.names[course]
                    return resultOf(name, study.courses.first { it.id == name }.items[item].id, day)
                }
            }
            for (day in 25..70) if (random.nextInt(4) > 0) {
                val expected = rehearsed.study(day, learner, isToday = day == 25).text()
                assertEquals(expected, study.studyFor(day).text(), "Seed $seed, day $day")
            }
        }
    }
}
