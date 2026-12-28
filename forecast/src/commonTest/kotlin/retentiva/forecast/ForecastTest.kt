/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/. */

package retentiva.forecast

import retentiva.course.readCourse
import retentiva.memory.Fsrs6
import retentiva.memory.ReviewCalendar
import retentiva.memory.syllabus
import retentiva.plan.CourseToPlan
import retentiva.plan.PlannedReview
import retentiva.plan.PlannedUnit
import retentiva.plan.StudyPlanner
import retentiva.progress.AnswerResult
import retentiva.progress.Fact
import retentiva.progress.History
import kotlin.math.abs
import kotlin.math.exp
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

private const val QUICK = 6

/** Somebody who studies a course of items that are alike, as an app would record it. */
private class Learner(items: Int, minutes: List<Int> = List(7) { 10 }, plan: String = "{}") {
    private val text = (0 until items).joinToString(",") { """{"id":"i$it","introduction":{"text":"What it is."}}""" }
    private val exercises = (0 until 2 * items).joinToString(",") { n ->
        """{"id":"i${n / 2}-${n % 2 + 1}","item":"i${n / 2}","type":"true-false","level":"recall",""" +
            """"prompt":"?","statement":"$n","isTrue":true}"""
    }
    private val course = readCourse(
        """{"format":1,"id":"c","name":"C","items":[$text],"exercises":[$exercises],"studyPlan":$plan}""",
    ).course!!
    val history = History("study")
    val calendar = ReviewCalendar(history, "c", course.syllabus())
    val planner = StudyPlanner(listOf(CourseToPlan(course, calendar)))
    private var time = 0L

    init {
        record(null, Fact.Setting.dailyMinutes(minutes), 0)
    }

    fun record(course: String?, fact: Fact, day: Int) {
        time = maxOf(time + 20_000, day * DAY + 9 * 3_600_000)
        val event = if (course == null) history.whole.eventFor(fact, time, "d")
            else calendar.eventFor(fact, time, "d")
        val change = history.add(course, listOf(event))
        calendar.update(change)
        planner.update(change)
    }

    /**
     * Does all of what the plan of a day has. Gives how many reviews that were due were done. For something that is
     * known, `recall` says how likely it is that it is recalled, from how long it lasts compared with the model: what
     * the engine believes of the learner has nothing to do with it.
     */
    fun study(day: Int, isRight: (item: String, recall: ((Double) -> Double)?) -> Boolean): Int {
        val plan = planner.plan(day)
        var reviews = 0
        for (entry in plan.entries) {
            val (items, exercise) = when (entry) {
                is PlannedReview -> listOf(entry.item) to entry.exercise
                is PlannedUnit -> entry.items to null
                else -> continue
            }
            for (item in items) {
                val state = calendar.state(item)
                if (state?.due?.let { it <= day } == true) reviews++
                if (exercise == null) record("c", Fact.Introduction(item, day, milliseconds = 6_000), day)
                val memory = state?.takeIf { it.isAnswered }?.memory
                val recall = memory?.let { known ->
                    { times: Double -> Fsrs6().recall(known.stability * times, day - state.lastDay) }
                }
                val isRecalled = isRight(item, recall)
                val result = if (isRecalled) AnswerResult.CORRECT else AnswerResult.INCORRECT
                record("c", Fact.Answer(item, exercise ?: "$item-1", day, result, milliseconds = 8_000), day)
            }
        }
        return reviews
    }

    fun planned(day: Int) = planner.plan(day).entries.map { entry ->
        when (entry) {
            is PlannedReview -> entry.exercise
            is PlannedUnit -> entry.items.joinToString()
            else -> error("There are no activities")
        } + " ${entry.part} ${entry.milliseconds}"
    }

    fun forecast(day: Int, whatIf: WhatIf = WhatIf(), rehearsals: Int = QUICK, days: Int = 400) =
        ForecastRehearsal(planner, day, whatIf, ForecastNumbers(rehearsals, days))
}

/** Without decimals, that are not written alike on every platform. */
private fun Forecast.text(): String =
    "$day ${shareOfDays?.let { (it * 1000).toInt() }} $finished $caughtUp $reviews $until " +
    courses.joinToString { "${it.course} ${it.finished} ${it.exam} ${it.recalled} ${it.seen} ${it.items}" }

class ForecastTest {
    /** Twenty days of somebody who recalls what the model expects. */
    private fun started(items: Int = 200, seed: Int = 1, days: Int = 20): Learner {
        val random = Random(seed)
        return Learner(items).also { learner ->
            for (day in 1..days) learner.study(day) { _, recall -> random.nextDouble() < (recall?.invoke(1.0) ?: 0.75) }
        }
    }

    @Test
    fun itIsTheSameInPieces() {
        val learner = started()
        val whole = learner.forecast(21).finish().text()
        val rehearsal = learner.forecast(21)
        var before = 0.0
        while (!rehearsal.advance(7)) {
            assertTrue(rehearsal.progress in before..1.0)
            before = rehearsal.progress
        }
        assertEquals(whole, rehearsal.forecast().text())
        assertEquals(1.0, rehearsal.progress)
        assertTrue(rehearsal.advance(1), "There is nothing left")
        assertFailsWith<IllegalStateException> { learner.forecast(21).forecast() }
    }

    @Test
    fun nothingIsRecorded() {
        val learner = started()
        val events = learner.history.log("c").events.size
        val states = learner.calendar.states().toString()
        val plan = learner.planned(21)
        learner.forecast(21, WhatIf(minutes = List(7) { 60 }, target = 0.95)).finish()
        assertEquals(events, learner.history.log("c").events.size)
        assertEquals(states, learner.calendar.states().toString())
        assertEquals(plan, learner.planned(21))
    }

    @Test
    fun withoutMinutesItIsNeverReached() {
        val learner = started()
        val forecast = learner.forecast(40, WhatIf(minutes = List(7) { 0 })).finish()
        assertNull(forecast.finished)
        assertNull(forecast.caughtUp)
        assertEquals(Range(0, 0, 0), forecast.reviews)
        assertEquals(439, forecast.until)
    }

    @Test
    fun whatIsTriedChangesWhatIsExpected() {
        val learner = started()
        fun finished(whatIf: WhatIf) = assertNotNull(learner.forecast(21, whatIf).finish().finished).middle
        val usual = finished(WhatIf())
        assertTrue(finished(WhatIf(minutes = List(7) { 30 })) < usual)
        assertTrue(finished(WhatIf(shareOfDays = 0.5)) > usual + (usual - 21) / 2)
        fun reviews(target: Double) = learner.forecast(21, WhatIf(target = target)).finish().reviews.middle
        assertTrue(reviews(0.95) > reviews(0.7), "A higher target asks for more reviews")
        assertFailsWith<IllegalArgumentException> { WhatIf(minutes = listOf(1, 2)) }
        assertFailsWith<IllegalArgumentException> { WhatIf(target = 1.0) }
        assertFailsWith<IllegalArgumentException> { WhatIf(shareOfDays = 0.0) }
    }

    @Test
    fun theDayOfTheExamIsLookedAt() {
        val learner = started()
        assertNull(learner.forecast(21).finish().courses.single().recalled)
        learner.record("c", Fact.Setting.examDate(41), 20)
        val course = learner.forecast(21).finish().courses.single()
        assertEquals(41, course.exam)
        val recalled = assertNotNull(course.recalled)
        val seen = assertNotNull(course.seen)
        val now = learner.calendar.states().size
        assertTrue(recalled.middle < seen.middle && seen.middle in now + 1..course.items, "$recalled of $seen")
        // On the day itself, before studying.
        val today = learner.forecast(41).finish().courses.single()
        assertEquals(Range(now, now, now), today.seen)
        // Once it is past, there is nothing to say.
        assertNull(learner.forecast(42).finish().courses.single().exam)
    }

    @Test
    fun aRangeLeavesOutTheFirstAndTheLast() {
        assertEquals(Range(2, 11, 19), rangeOf((1..20).toList()))
        // One that does not get there is the last one. With two, nobody can say when.
        assertEquals(Range(2, 11, 19), rangeOf((1..19).toList() + null))
        assertNull(rangeOf((1..18).toList() + null + null))
        assertEquals(Range(7, 7, 7), rangeOf(listOf(7)))
    }

    @Test
    fun theReviewsAreThoseOfThirtyDays() {
        val learner = started(items = 400)
        val month = learner.forecast(21, days = 30).finish()
        val year = learner.forecast(21, days = 400).finish()
        assertTrue(year.until > month.until, "It ends before")
        assertEquals(month.reviews, year.reviews)
    }

    @Test
    fun todayIsCountedAlthoughNoOtherDayIs() {
        val learner = started()
        val due = learner.planned(21).count { " REVIEWS " in it }
        assertTrue(due > 0)
        assertEquals(Range(due, due, due), learner.forecast(21, WhatIf(shareOfDays = 1e-9)).finish().reviews)
    }

    /** On a day off nobody catches up, although nothing waits. */
    @Test
    fun aDayOffIsNotStudied() {
        val thursday = Learner(5, minutes = List(7) { if (it == 3) 0 else 10 })
        assertEquals(Range(22, 22, 22), thursday.forecast(21).finish().caughtUp)
    }

    @Test
    fun theExamIsBeforeTheStudyOfItsDayAndCanBeAfterEverythingElse() {
        val new = Learner(40).also { it.record("c", Fact.Setting.examDate(10), 1) }
        assertEquals(Range(0, 0, 0), new.forecast(10).finish().courses.single().seen)
        val few = started(items = 5).also { it.record("c", Fact.Setting.examDate(100), 20) }
        val forecast = few.forecast(21).finish()
        assertEquals(Range(5, 5, 5), forecast.courses.single().seen)
        assertEquals(100, forecast.until)
    }

    @Test
    fun daysAreMissedAsUntilNow() {
        fun shareOf(days: List<Int>, today: Int): Double? {
            val learner = Learner(40)
            for (day in days) learner.record("c", Fact.Answer("i$day", "i$day-1", day, AnswerResult.CORRECT), day)
            return learner.forecast(today, rehearsals = 1, days = 30).finish().shareOfDays
        }
        assertNull(shareOf(listOf(1, 2, 3), 14), "Two weeks have not gone by")
        assertEquals(0.5, shareOf((1..19 step 2).toList(), 21))
        assertEquals(1.0, shareOf((1..20).toList(), 21))
        // The latest week without studying does not count, and the ones before it do.
        assertEquals(1.0, shareOf((1..5).toList() + (13..20), 21))
        assertEquals(12.0 / 19, shareOf((1..4).toList() + (12..15) + (23..26), 27))
        // After leaving it for a month, they are the weeks before.
        assertEquals(1.0, shareOf((1..20).toList(), 50))
        assertEquals(10.0 / 19, shareOf((1..19 step 2).toList(), 60))
    }

    /** A phase in which nothing new comes in does not finish anything: after the exam there will be more. */
    @Test
    fun aPhaseWithoutAnythingNewDoesNotFinishTheCourse() {
        fun finished(plan: String): Range? {
            val learner = Learner(60, plan = plan)
            learner.record("c", Fact.Setting.examDate(40), 9)
            return learner.forecast(10).finish().finished
        }
        fun phase(weeks: Int, times: Int) =
            """{"name":"p$times","weeksBefore":$weeks,"overrides":{"learn":{"perWeek":$times}}}"""
        val usual = assertNotNull(finished("{}"))
        assertTrue(usual.high < 40, "$usual")
        assertTrue(assertNotNull(finished("""{"phases":[${phase(4, 0)}]}""")).low > 40)
        // It starts with a phase.
        val activities = """"activities":[{"id":"learn","action":"learn","perWeek":0}]"""
        assertTrue(assertNotNull(finished("""{$activities,"phases":[${phase(3, 7)}]}""")).low >= 19)
        assertEquals(Range(10, 10, 10), finished("{$activities}"), "Nothing new ever comes in")
    }

    /** What a practice asks for the first time is new material too. */
    @Test
    fun theCourseIsNotFinishedWhileAPracticeAsksSomethingNew() {
        fun finished(practice: String): Range {
            val learn = """{"id":"l","action":"learn","from":["none"]}"""
            val learner = Learner(20, plan = """{"activities":[$learn,{"id":"p","action":"practice"$practice}]}""")
            return assertNotNull(learner.forecast(10, days = 200).finish().finished)
        }
        assertEquals(Range(10, 10, 10), finished(""","perWeek":0"""))
        assertTrue(finished(""","count":2""").low > 15, "${finished(""","count":2""")}")
    }

    @Test
    fun withNothingLeftItIsFinishedToday() {
        val learner = started(items = 5)
        val forecast = learner.forecast(21).finish()
        assertEquals(Range(21, 21, 21), forecast.finished)
        assertEquals(5, forecast.courses.single().items)
    }

    /**
     * Learners whose items last more or less than what the model believes, as nobody knows. What the forecast says of
     * the reviews of thirty days is near what they do, and nearly always its range has it.
     */
    @Test
    fun whatIsExpectedIsWhatHappens() {
        val learners = 16
        var error = 0.0
        var inside = 0
        val all = mutableListOf<String>()
        for (seed in 1..learners) {
            val random = Random(seed)
            // Many small lucks together: one of each three is over 1.6 or under 0.6.
            val lasts = List(200) { exp(0.5 * (List(12) { random.nextDouble() }.sum() - 6)) }
            val isRight = { item: String, recall: ((Double) -> Double)? ->
                random.nextDouble() < (recall?.invoke(lasts[item.drop(1).toInt()]) ?: 0.75)
            }
            val learner = Learner(200)
            for (day in 1..20) learner.study(day, isRight)
            val expected = learner.forecast(21, rehearsals = 20, days = 30).finish().reviews
            val done = (21..50).sumOf { learner.study(it, isRight) }
            error += abs(expected.middle - done).toDouble() / done
            if (done in expected.low..expected.high) inside++
            all += "$done of $expected"
        }
        // After three weeks nobody could say it much better: two of these learners who are alike do as much apart.
        assertTrue(error / learners < 0.3, "It is wrong by ${error / learners}: $all")
        assertTrue(inside >= learners * 2 / 3, "Only $inside of $learners are in the range: $all")
    }

    @Test
    fun everyPlatformGivesTheSame() {
        val texts = (1..4).joinToString("\n") { started(60, it, 15).forecast(16).finish().text() }
        var hash = 0
        for (one in texts) hash = hash * 31 + one.code
        assertEquals("f0b24aa8", hash.toUInt().toString(16))
    }
}
