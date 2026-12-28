/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/. */

package retentiva.session

import retentiva.course.Course
import retentiva.plan.DayPlan
import retentiva.plan.PlanPart
import retentiva.plan.PlannedActivity
import retentiva.plan.PlannedReview
import retentiva.plan.PlannedUnit
import retentiva.plan.ReviewsWait
import retentiva.progress.Checksum
import retentiva.progress.Fact
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** How many random studies are tried. In JavaScript they take several times longer. */
internal expect val STUDIES: Int

/** Tries every one, several at the same time if the platform can. */
internal expect fun <T> tryAll(numbers: IntRange, test: (Int) -> T): List<T>

/** A course with a bit of everything. */
internal fun randomCourse(random: Random, id: String): Course {
    val readings = List(random.nextInt(4)) { "r$it" }
    val sections = List(random.nextInt(4)) { "s$it" }
    fun chance(share: Double) = random.nextDouble() < share
    fun text(value: String) = "\"$value\""
    val items = List(random.nextInt(1, 26)) { "$id$it" }
    val written = items.joinToString(",") { item ->
        buildString {
            append("""{"id":"$item"""")
            if (sections.isNotEmpty() && chance(0.8)) append(""","section":"${sections.random(random)}"""")
            if (readings.isNotEmpty() && chance(0.4)) append(""","reading":"${readings.random(random)}"""")
            else if (chance(0.5)) append(""","introduction":{"text":"$item"}""")
            if (chance(0.2)) append(""","group":"g${random.nextInt(3)}"""")
            if (chance(0.4)) append(""","priority":${random.nextInt(1, 4)}""")
            if (chance(0.05)) append(""","retired":true""")
            append('}')
        }
    }
    val levels = listOf("recognize", "complete", "recall", "apply")
    val exercises = items.flatMap { item ->
        List(random.nextInt(1, 4)) { n ->
            val more = buildString {
                if (chance(0.1)) append(""","afterPassage":"${random.nextInt(1, 4)}"""")
                if (n > 0 && chance(0.1)) append(""","availableFrom":"mastered"""")
                if (n > 0 && chance(0.05)) append(""","retired":true""")
            }
            val type = when (random.nextInt(4)) {
                0 -> """"type":"true-false","statement":"x","isTrue":true"""
                1 -> """"type":"choice","options":["$item","b","c","d"],"correct":0"""
                2 -> """"type":"self-assessed","answer":"x""""
                else -> """"type":"short-answer","answers":["$item"]"""
            }
            """{"id":"$item-$n","item":"$item","level":"${levels.random(random)}","prompt":"?",$type$more}"""
        }
    }
    val activities = buildList {
        fun often(most: Int) = """"perWeek":${random.nextInt(1, most)},"fixed":${chance(0.5)}"""
        if (chance(0.3)) {
            add("""{"id":"drill","action":"practice","count":${random.nextInt(1, 6)},${often(5)}}""")
        }
        if (chance(0.3)) {
            add("""{"id":"letter","action":"external","minutes":${random.nextInt(1, 30)},${often(4)}}""")
        }
        if (chance(0.2)) add("""{"id":"new","action":"learn","count":${random.nextInt(1, 5)}}""")
    }
    val rules = listOf(
        "{}", """{"schedule":[1,3,9]}""", """{"introduceFirst":false}""", """{"retryPartialNextDay":true}""",
    ).random(random)
    val parents = sections.indices.map { n ->
        if (n > 0 && chance(0.4)) ""","parent":"s${random.nextInt(n)}"""" else ""
    }
    val passages = """[{"id":"1","text":"One."},{"id":"2","text":"Two."},{"id":"3","text":"x"}]"""
    return courseOf(
        """{"format":1,"id":"$id","name":"C","rules":$rules,"sections":[""" +
            sections.withIndex().joinToString(",") { (n, one) -> """{"id":"$one","name":"S"${parents[n]}}""" } +
            """],"readings":[""" + readings.joinToString(",") { one ->
                val priority = if (chance(0.3)) ""","priority":${random.nextInt(4)}""" else ""
                """{"id":${text(one)},"title":"T","passages":$passages$priority}"""
            } + """],"items":[$written],"exercises":[${exercises.joinToString(",")}],""" +
            """"studyPlan":{"activities":[${activities.joinToString(",")}]}}""",
    )
}

/** Somebody who studies on some days, and sometimes the app closes. */
internal class RandomLearner(private val seed: Int, private val cuts: Boolean) {
    private val random = Random(seed)
    private val luckOfTheCuts = Random(seed + 1)
    private val courses = List(random.nextInt(1, 4)) { randomCourse(random, "c$it") }
    val app = App(courses)
    val steps = mutableListOf<String>()
    val plans = mutableListOf<DayPlan>()

    /** What was asked before showing it, although the learner did not want to try and it was not being read. */
    val askedTooSoon = mutableListOf<String>()
    private val failing = random.nextDouble() * 0.5
    private val slowness = 0.3 + random.nextDouble() * 2
    var cutTimes = 0
        private set

    fun study(days: Int): RandomLearner {
        app.setMinutes(random.nextInt(1, 40))
        if (random.nextInt(4) == 0) app.record(null, Fact.Setting.limitNewMaterial(false), 1)
        var day = 10
        repeat(days) {
            day += if (random.nextInt(8) == 0) random.nextInt(2, 40) else 1
            change(day)
            repeat(if (random.nextInt(5) == 0) 2 else 1) { oneSession(day) }
        }
        return this
    }

    private fun change(day: Int) {
        val course = courses.random(random)
        when (random.nextInt(25)) {
            0 -> app.setMinutes(random.nextInt(0, 60))
            1 -> app.record(course.id, Fact.Setting.leastPriority(random.nextInt(1, 4)), day)
            2 -> app.record(course.id, Fact.Exclusion(course.items.random(random).id, random.nextBoolean()), day)
            3 -> app.record(course.id, Fact.Withdrawal(course.exercises.random(random).id), day)
            4 -> app.record(course.id, Fact.Reset(listOf(course.items.random(random).id)), day)
            5 -> course.sections.orEmpty().randomOrNull(random)?.let {
                app.record(course.id, Fact.Setting.studied(random.nextBoolean(), it.id), day)
            }
        }
    }

    private fun oneSession(day: Int) {
        val plan = app.study.plan(day)
        plans += plan
        var session = app.keep(app.study.start(plan, app.now(day)))
        var count = 0
        var hasGoneOn = false
        while (true) {
            check(count++ < 3000) { "With seed $seed, the session of the day $day never ends" }
            session = closed(session)
            val step = session.step
            steps += describe(step)
            if (step is Step.Question && !step.isTry && !session.state.current!!.isNow) {
                val isUnseen = app.study.viewOf(step.course).hasToBeShown(step.item.id, day)
                // An activity can ask about a reading that was read long ago.
                val isPlanned = plan.entries.any { it is PlannedUnit && it.isShown && step.item.id in it.items }
                if (isUnseen && !isPlanned) askedTooSoon += "day $day, ${describe(step)}"
            }
            if (step == null) {
                if (!session.isTimeOver || hasGoneOn || random.nextInt(3) > 0) return
                hasGoneOn = true
                session = app.take(session.goOn())
                continue
            }
            val milliseconds = (30_000 * slowness * random.nextDouble() * 2).toLong()
            val canTry = step is Step.Introduce && step.canTryFirst || step is Step.Read && step.canTryFirst
            val reply = when {
                canTry && random.nextInt(6) == 0 -> session.tryFirst()
                step is Step.Question ->
                    session.answer(attemptAt(step.exercise, random.nextDouble() >= failing), milliseconds, app.now(day))
                step is Step.DoActivity && random.nextInt(4) == 0 -> session.skip(app.now(day))
                else -> session.shown(milliseconds, app.now(day))
            }
            session = cut(reply) ?: app.take(reply)
            // The learner leaves it.
            if (random.nextInt(60) == 0) return
        }
    }

    /** Closes the app, sometimes, and goes on from what it had saved. */
    private fun closed(session: StudySession): StudySession {
        if (!cuts || luckOfTheCuts.nextInt(3) > 0) return session
        cutTimes++
        return reopened(session)
    }

    /** The power goes between saving the answer and saving the session. */
    private fun cut(reply: Reply): StudySession? {
        if (!cuts || reply.events.isEmpty() || luckOfTheCuts.nextInt(3) > 0) return null
        cutTimes++
        app.save(reply.events)
        return reopened(app.study.take(reply))
    }

    /** [whole] is the session that there would be if the app had not closed. */
    private fun reopened(whole: StudySession): StudySession {
        app.open()
        // The plan makes the time estimates known.
        val reply = app.study.open(app.text!!, Moment(app.time, whole.day, app.device))
        check((reply == null) == (whole.step == null && !whole.isTimeOver)) { "With seed $seed, day ${whole.day}" }
        return reply?.let(app::take) ?: whole
    }

    fun digest(): String = Checksum().apply {
        for (step in steps) addLine(step)
        for ((log, line) in app.saved) addLine("$log $line")
        for (plan in plans) for (entry in plan.entries) addLine(entry.toString())
    }.toString()
}

class RandomSessionsTest {
    /** The app closes after any step, or between its two writes, and everything goes on as if it had not. */
    @Test
    fun closingTheAppAnywhereChangesNothing() {
        val cuts = tryAll(1..STUDIES) { seed ->
            val whole = RandomLearner(seed, cuts = false).study(12)
            val cut = RandomLearner(seed, cuts = true).study(12)
            val place = whole.steps.indices.firstOrNull { whole.steps[it] != cut.steps.getOrNull(it) }
            if (place != null) assertEquals(
                whole.steps.subList(maxOf(0, place - 8), minOf(whole.steps.size, place + 3)),
                cut.steps.subList(maxOf(0, place - 8), minOf(cut.steps.size, place + 3)), "Seed $seed, step $place",
            )
            assertEquals(whole.app.saved.size, cut.app.saved.size, "Seed $seed")
            for (n in whole.app.saved.indices) {
                assertEquals(whole.app.saved[n], cut.app.saved[n], "Seed $seed, event $n")
            }
            cut.cutTimes
        }
        assertTrue(cuts.sum() > STUDIES * 10, "Only ${cuts.sum()} cuts")
    }

    @Test
    fun nothingIsAskedBeforeShowingIt() {
        tryAll(1..STUDIES) { seed ->
            val learner = RandomLearner(seed + 200_000, cuts = false).study(12)
            assertEquals(emptyList(), learner.askedTooSoon, "Seed $seed")
        }
    }

    /** What the plan of any day has to fulfil. */
    @Test
    fun everyPlanKeepsItsPromises() {
        tryAll(1..STUDIES) { seed ->
            for (plan in RandomLearner(seed + 100_000, cuts = false).study(25).plans) {
                val where = "Seed $seed, day ${plan.day}"
                val names = plan.entries.filterIsInstance<PlannedReview>().map { it.course to it.item }
                assertEquals(names.size, names.toSet().size, "$where: an item is twice")
                if (plan.millisecondsLeft == 0L) assertTrue(plan.isEmpty, "$where: there is no time")
                val isLonger = plan.milliseconds > plan.millisecondsLeft + plan.millisecondsOfTheDay / 20
                val quarter = plan.millisecondsOfTheDay / 4
                val canBe = plan.entries.any {
                    // Something that is not graded can leave less for reviews than one of them takes.
                    it.part == PlanPart.ROOM || it.part == PlanPart.FIXED ||
                        it.milliseconds > minOf(quarter, plan.millisecondsLeft)
                }
                val times = "it takes ${plan.milliseconds} and there are ${plan.millisecondsLeft}"
                assertTrue(!isLonger || canBe, "$where: $times")
                if (plan.waiting.whyReviews == ReviewsWait.DO_NOT_FIT) {
                    val fixed = plan.of(PlanPart.FIXED).filterIsInstance<PlannedActivity>().sumOf { it.milliseconds }
                    val isSomethingLong = plan.waiting.milliseconds > minOf(quarter, plan.millisecondsLeft - fixed)
                    assertTrue(plan.of(PlanPart.NEW).isEmpty() || isSomethingLong, "$where: new with reviews waiting")
                }
            }
        }
    }

    /** The same steps, the same events and the same plans on every platform. The number is that of the JVM. */
    @Test
    fun everyPlatformGivesTheSame() {
        val digest = Checksum()
        for (seed in 1..60) digest.addLine(RandomLearner(seed, cuts = false).study(15).digest())
        assertEquals("a995a78f", digest.toString())
    }
}
