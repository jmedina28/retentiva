/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/. */

package retentiva.plan

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import retentiva.course.Action
import retentiva.course.Activity
import retentiva.progress.ActivityChange
import retentiva.progress.AnswerResult
import retentiva.progress.Fact
import retentiva.progress.VoidTarget
import retentiva.progress.reference
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** What takes many items or many answers, or is not in the history. */
class PlannerTest {
    private val answered = List(12) { "k$it" }

    private fun course(items: List<String>) = smallCourse(
        Json.parseToJsonElement(items.joinToString(",", """{"items":[""", "]}") { "\"$it\"" }) as JsonObject,
    )

    /** Twelve items, and twenty more that are new. */
    private fun study() = SmallStudy(listOf(course(answered + List(20) { "n$it" }))).also {
        it.record(null, Fact.Setting.dailyMinutes(List(7) { 60 }), 1)
    }

    private fun SmallStudy.all(day: Int, result: String) = answered.forEach { record("$day $it-1 $result") }

    /** How many new items go in, with time for all of them. */
    private fun SmallStudy.newOn(day: Int) =
        planner.plan(day).of(PlanPart.NEW).sumOf { (it as PlannedUnit).items.size }

    /** Somebody who learned twelve items and then reviewed them well. */
    private fun doingWell() = study().apply {
        all(1, "incorrect")
        all(2, "correct")
        assertEquals(20, newOn(3))
    }

    @Test
    fun onlyTheReviewsSayHowTheLearnerIsDoing() {
        // Failing half of them leaves the first unit, and nothing else.
        assertEquals(1, doingWell().apply { all(10, "incorrect") }.newOn(11))
        assertEquals(20, doingWell().apply { all(10, "incorrect practice") }.newOn(11), "Practice is not a sample")
        val repeated = doingWell().apply { all(10, "correct") }
        assertEquals(20, repeated.apply { all(40, "incorrect repeat") }.newOn(41), "Nor is what is repeated")
    }

    /** An answer that does not say when the item comes back, as some that are imported, moves nothing. */
    @Test
    fun onlyTheFirstAnswerOfADayIsAReview() {
        val study = doingWell()
        val log = study.history.log("course")
        for (item in answered) for (n in 0..3) {
            val result = if (n == 0) AnswerResult.CORRECT else AnswerResult.INCORRECT
            val fact = Fact.Answer(item, "$item-1", 10, result)
            val change = study.history.add("course", listOf(log.eventFor(fact, 10 * DAY + 80_000_000 + n, "other")))
            study.calendars.single().update(change)
            study.planner.update(change)
        }
        assertEquals(20, study.newOn(11))
    }

    /** What the learner sets aside no longer holds back what is new. */
    @Test
    fun onlyWhatIsStudiedSaysHowTheLearnerIsDoing() {
        val study = study().apply { all(1, "incorrect") }
        val (right, wrong) = answered.chunked(6)
        for (item in right) study.record("2 $item-1 correct")
        for (day in 2..6) for (item in wrong) study.record("$day $item-1 incorrect")
        assertEquals(1, study.newOn(7))
        for (item in wrong) study.record("7 aside $item")
        assertEquals(20, study.newOn(7))
    }

    /** With several courses and long readings, each one gets on, however few days there are. */
    @Test
    fun noCourseIsLeftWithoutStarting() {
        fun unitsOf(count: Int, days: (Int) -> Boolean): List<Int> {
            val courses = List(count) { n ->
                val readings = List(40) { "\"r$it\"" }
                val items = List(40) { "{\"id\":\"i$it\",\"reading\":\"r$it\"}" }
                val own = "\"readings\":[${readings.joinToString()}],\"items\":[${items.joinToString()}]"
                smallCourse(Json.parseToJsonElement("{\"id\":\"c$n\",$own}") as JsonObject)
            }
            val study = SmallStudy(courses)
            study.record(null, Fact.Setting.dailyMinutes(List(7) { if (days(it)) 3 else 0 }), 1)
            val units = IntArray(count)
            for (day in 4 until 60) if (days(dayOfWeek(day))) for (entry in study.planner.plan(day).entries) {
                val n = entry.course.drop(1).toInt()
                val (item, exercise) = when (entry) {
                    is PlannedReview -> entry.item to entry.exercise
                    is PlannedUnit -> entry.items.single() to "${entry.items.single()}-1"
                    else -> error("There are no activities")
                }
                if (entry is PlannedUnit) {
                    units[n]++
                    study.record("$day read ${entry.reading}", "c$n")
                }
                val answer = Fact.Answer(item, exercise, day, AnswerResult.CORRECT, milliseconds = 1)
                study.record("c$n", answer, day)
            }
            return units.toList()
        }
        for (count in 2..4) for (days in listOf<(Int) -> Boolean>({ true }, { it in listOf(0, 2, 4) }, { it == 5 })) {
            val units = unitsOf(count, days)
            assertTrue(units.min() > 0 && units.max() - units.min() <= 1 + units.max() / 4, "$units")
        }
    }

    /** Reading a novel belongs to no course, and is recorded in the log of the whole study. */
    @Test
    fun whatBelongsToNoCourseTakesItsTimeToo() {
        val study = SmallStudy(listOf(course(listOf("a"))))
        study.record(null, Fact.Setting.dailyMinutes(List(7) { 20 }), 1)
        study.record(null, Fact.Activity("novel", 9, milliseconds = 1_200_000), 9)
        study.record(null, Fact.Activity("novel", 10, milliseconds = 900_000), 10)
        val plan = study.planner.plan(10)
        assertEquals(900_000L to 300_000L, plan.millisecondsStudied to plan.millisecondsLeft)
    }

    /** On which days there was study, among those of the last four weeks or of the four before leaving it. */
    @Test
    fun theHabitIsThatOfTheLastWeeksWithStudy() {
        fun habitOn(today: Int, days: List<Int>, skipped: IntRange = IntRange.EMPTY): Pair<Int, Int>? {
            val study = SmallStudy(listOf(course(listOf("a"))))
            study.record(null, Fact.Setting.dailyMinutes(List(7) { 20 }), 1)
            for (day in days) study.record(null, Fact.Activity("novel", day, milliseconds = 1), day)
            for (day in skipped) study.record(null, Fact.Activity("novel", day, isSkipped = true), day)
            return study.planner.habitOn(today)?.let { it.studied to it.days }
        }
        assertEquals(20 to 20, habitOn(21, (1..20).toList()))
        assertEquals(20 to 26, habitOn(27, (1..20).toList()), "A few days are days without study")
        assertEquals(20 to 26, habitOn(27, (1..20).toList(), skipped = 21..26), "Nor is skipping something study")
        assertEquals(20 to 20, habitOn(28, (1..20).toList()))
        assertEquals(20 to 20, habitOn(29, (1..20).toList()))
        assertEquals(20 to 20, habitOn(500, (1..20).toList()))
        assertEquals(28 to 28, habitOn(100, (1..60).toList()))
        assertEquals(null, habitOn(500, (1..13).toList()), "Two weeks had not gone by")
        // Three days a week, three weeks without any, and then again: nobody forgets what was known.
        val before = (1..60).filter { it % 7 in 1..3 }
        val after = (82..120).filter { it % 7 in 1..3 }
        for (today in 61..120) {
            val habit = habitOn(today, before + after.filter { it < today })!!
            assertTrue(habit.second == 28 || today < 68, "$today: $habit")
            assertTrue(habit.first in 9..15, "$today: $habit")
        }
        // The break before that one counts.
        assertEquals(20 to 28, habitOn(61, (1..20) + (30..40) + (52..60)))
    }

    /** What was shown the day before that one is still shown lately. */
    @Test
    fun aDayOnWhichSomethingOfNoCourseWasSkippedIsNotOfStudy() {
        val text = """{"items":[{"id":"a","introduction":{"text":"a"}}]}"""
        for (isSkipped in listOf(true, false)) {
            val study = SmallStudy(listOf(smallCourse(Json.parseToJsonElement(text) as JsonObject)))
            study.record("12 introduced a")
            study.record(null, Fact.Activity("novel", 13, isSkipped = isSkipped), 13)
            assertEquals(listOf(if (isSkipped) "new ask a" else "new show a"), describe(study.planner.plan(14)))
        }
    }

    /** What a phase stops goes on after it, and what the learner stops does not. */
    @Test
    fun whatStopsInAPhaseIsStillLeft() {
        val phase = """{"name":"p","weeksBefore":2,"overrides":{"learn":{"perWeek":0}}}"""
        val text = """{"items":["a"],"studyPlan":{"activities":[],"phases":[$phase]}}"""
        val course = smallCourse(Json.parseToJsonElement(text) as JsonObject)
        val study = SmallStudy(listOf(course))
        study.record("course", Fact.Setting.examDate(20), 1)
        assertEquals(NewWaits.NOT_ITS_TURN, study.planner.plan(10).waiting.whyNew)
        assertTrue(study.planner.rehearsal(10).isAnyNew(0, 10))
        val none = mapOf("learn" to ActivityChange(perWeek = 0))
        study.record("course", Fact.Setting.planChanges(none), 1)
        assertEquals(false, study.planner.rehearsal(10).isAnyNew(0, 10))
    }

    /** On day 10, with the exam on day 24, unless it says otherwise. */
    @Test
    fun onlyThePhasesThatWillHoldLeaveSomething() {
        fun isAnyNew(vararg phases: Pair<Int, String>, exam: Int = 24, own: String = "s"): Boolean {
            val written = phases.joinToString(",") { (weeks, from) ->
                """{"name":"p","weeksBefore":$weeks,"overrides":{"l":{"from":["$from"]}}}"""
            }
            val learn = """{"id":"l","action":"learn","from":["$own"]}"""
            val items = """"sections":["s","t"],"items":[{"id":"a","section":"t"}]"""
            val text = """{$items,"studyPlan":{"activities":[$learn],"phases":[$written]}}"""
            val study = SmallStudy(listOf(smallCourse(Json.parseToJsonElement(text) as JsonObject)))
            study.record("course", Fact.Setting.examDate(exam), 1)
            return study.planner.rehearsal(10).isAnyNew(0, 10)
        }
        assertEquals(false, isAnyNew())
        assertTrue(isAnyNew(2 to "t"), "It starts today")
        assertTrue(isAnyNew(1 to "t"), "It has yet to start")
        assertTrue(isAnyNew(0 to "t"), "It is only on the day of the exam")
        assertTrue(isAnyNew(3 to "t", 1 to "s"), "It holds for a week")
        assertTrue(isAnyNew(1 to "s", own = "t"), "And after the exam, what there was")
        assertEquals(false, isAnyNew(1 to "t", 1 to "s"), "Of two on the same day, the last one")
        assertEquals(false, isAnyNew(3 to "t", 2 to "s"), "Another one took its place")
        assertEquals(false, isAnyNew(1 to "t", exam = 9), "The exam was yesterday")
        assertTrue(isAnyNew(0 to "t", exam = 10), "It is today")
    }

    /** What only comes in through a practice is also left, if the practice can ask it. */
    @Test
    fun whatOnlyAPracticeAsksIsLeftToo() {
        fun isAnyNew(practice: String, learn: String = "", read: Boolean = false): Boolean {
            val all = """{"id":"l","action":"learn","from":["s"]$learn},{"id":"p","action":"practice"$practice}"""
            val items = """"readings":["r"],"items":[{"id":"a","section":"s"},{"id":"b","section":"t","reading":"r"}]"""
            val text = """{"sections":["s","t"],$items,"studyPlan":{"activities":[$all]}}"""
            val study = SmallStudy(listOf(smallCourse(Json.parseToJsonElement(text) as JsonObject)))
            study.record("9 a-1 correct")
            if (read) study.record("9 read r")
            return study.planner.rehearsal(10).isAnyNew(0, 10)
        }
        assertEquals(false, isAnyNew(""), "Nobody has read it")
        assertTrue(isAnyNew("", read = true))
        assertEquals(false, isAnyNew(""","from":["s"]""", read = true))
        assertEquals(false, isAnyNew(""","perWeek":0""", read = true))
        assertEquals(false, isAnyNew("", ""","perWeek":0""", read = true), "Nothing new is wanted")
    }

    @Test
    fun whatWasSkippedIsKnownUntilThatIsUndone() {
        val letter = """{"id":"letter","action":"external","minutes":1,"fixed":true}"""
        val text = """{"items":["a"],"studyPlan":{"activities":[$letter]}}"""
        val study = SmallStudy(listOf(smallCourse(Json.parseToJsonElement(text) as JsonObject)))
        fun isThere() = study.planner.plan(10).entries.any { it.activity == "letter" }
        // The question takes less than the letter.
        fun isRehearsed() = study.planner.rehearsal(10)
            .study(10, { _, _, _, _ -> AnswerResult.CORRECT }, isToday = true).milliseconds >= 60_000
        assertEquals(listOf(true, true), listOf(isThere(), isRehearsed()))
        val event = study.record("course", Fact.Activity("letter", 10, isSkipped = true), 10)
        assertEquals(listOf(false, false), listOf(isThere(), isRehearsed()))
        study.record("course", Fact.Void(VoidTarget.OneEvent(event.reference)), 10)
        assertEquals(listOf(true, true), listOf(isThere(), isRehearsed()))
    }

    @Test
    fun onlyTheLastFiftyReviewsCount() {
        val study = study()
        study.all(1, "incorrect")
        for (day in 2..5) study.all(day, "incorrect")
        assertEquals(1, study.newOn(6))
        // Sixty that are right, and there is nothing left to see of those that were not.
        var day = 6
        repeat(5) {
            study.all(day, "correct")
            day = study.calendars.single().states().maxOf { it.due }
        }
        assertEquals(20, study.newOn(day))
    }

    @Test
    fun theAppCanChangeTheActivities() {
        val changed = mutableListOf<String>()
        val study = SmallStudy(listOf(course(listOf("a"))), activities = { course, day, activities ->
            changed += "${course.id} $day ${activities.map { it.id }}"
            activities + Activity("talk", Action.EXTERNAL, minutes = 3)
        })
        assertEquals(listOf("activities for talk do 3 min", "new ask a"), describe(study.planner.plan(10)))
        assertEquals("course 10 [review, learn]", changed.first())
    }

    @Test
    fun whatHasComeOutInTheSessionIsLeftOut() {
        val study = SmallStudy(listOf(course(listOf("a"))))
        val view = study.planner.viewOf("course")
        assertEquals("a-1", view.choose("a")?.id)
        assertEquals("a-2", view.choose("a", listOf("a-1"))?.id)
        assertEquals("a-1", view.choose("a", listOf("a-1", "a-2", "a-3"))?.id, "There is no other")
    }

    /** There are many that are remembered alike, and the last ones in the course are the worst remembered. */
    @Test
    fun theWorstRememberedAreFoundAmongMany() {
        val names = List(400) { "i${999 - it}" }
        val study = SmallStudy(listOf(course(names)))
        for ((n, name) in names.withIndex()) if (n >= 396) study.record("5 $name-1 correct")
        for ((n, name) in names.withIndex()) if (n < 396) study.record("6 $name-1 correct")
        val plan = study.planner.plan(7)
        val last = names.drop(396).sorted()
        val others = names.take(396).sorted()
        val expected = (last + others).take(plan.entries.size)
        assertEquals(expected, plan.entries.map { (it as PlannedReview).item })
        assertEquals(true, plan.entries.size in 30..200)
    }
}
