/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/. */

package retentiva.session

import retentiva.course.Course
import retentiva.course.Item
import retentiva.plan.DayPlan
import retentiva.plan.PlanPart
import retentiva.plan.PlannedReview
import retentiva.progress.Checksum
import retentiva.progress.EventsToSave
import retentiva.progress.Fact
import retentiva.progress.readEvent
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** The course after some time: something is retired, something is new and something is in another place. */
internal fun revisedCourse(random: Random, course: Course): Course {
    fun chance(share: Double) = random.nextDouble() < share
    val more = randomCourse(random, "${course.id}n")
    val sections = course.sections.orEmpty().map { it.id }
    val items = course.items.map { item ->
        item.copy(
            retired = item.retired == true || chance(0.1),
            section = if (sections.isNotEmpty() && chance(0.1)) sections.random(random) else item.section,
            priority = if (chance(0.1)) random.nextInt(1, 4) else item.priority,
        )
    }
    return course.copy(
        items = items + more.items.map { it.copy(section = null, reading = null) },
        exercises = course.exercises.map { it.copy(retired = it.retired == true || chance(0.1)) } + more.exercises,
    )
}

/** Somebody who studies on two devices that nearly always know the same. The clock of one of them can be wrong. */
private class TwoDevices(private val seed: Int) {
    private val random = Random(seed)
    private var courses = List(random.nextInt(1, 4)) { randomCourse(random, "c$it") }

    /** How many days each clock is ahead, or behind. */
    private val clocks = listOf(0, if (random.nextInt(3) == 0) random.nextInt(-5, 6) else 0)
    private var apps = listOf(App(courses, "one"), App(courses, "two"))
    private val failing = random.nextDouble() * 0.5
    var sessions = 0
        private set
    var arrivals = 0
        private set
    val digest = Checksum()

    init {
        apps[0].setMinutes(random.nextInt(1, 40))
    }

    /** What one of them has saved and the other one lacks. */
    private fun lacking(app: App, other: App): List<EventsToSave> {
        val known = app.saved.toHashSet()
        val lines = other.saved.filter { it !in known }
        app.saved += lines
        return lines.groupBy({ it.first }, { it.second }).map { (log, own) ->
            EventsToSave(log, own.map { readEvent(it).event!! })
        }
    }

    private fun meet() {
        val (one, two) = apps
        val toOne = lacking(one, two)
        val toTwo = lacking(two, one)
        one.study.add(toOne)
        two.study.add(toTwo)
    }

    fun study(days: Int): TwoDevices {
        meet()
        var day = 20
        repeat(days) { n ->
            day += if (random.nextInt(8) == 0) random.nextInt(2, 40) else 1
            if (n == days / 2) {
                courses = courses.map { revisedCourse(random, it) }
                apps = apps.map { old -> App(courses, old.device).also { it.saved += old.saved; it.open() } }
            }
            val turns = if (random.nextInt(3) == 0) listOf(0, 1) else listOf(random.nextInt(2))
            for (which in turns) {
                change(which, day + clocks[which])
                session(which, day)
            }
            if (random.nextInt(4) > 0) {
                meet()
                checkSamePlans(day)
            }
        }
        return this
    }

    private fun change(which: Int, day: Int) {
        val app = apps[which]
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

    private fun session(which: Int, today: Int) {
        val app = apps[which]
        val day = today + clocks[which]
        val plan = app.study.plan(day)
        checkNothingIsLost(app, plan)
        for (entry in plan.entries) digest.addLine(entry.toString())
        var session = app.keep(app.study.start(plan, app.now(day)))
        sessions++
        // On the other one, something is answered in the meantime.
        val arrival = if (random.nextInt(4) == 0) random.nextInt(1, 8) else -1
        var answered = emptySet<Pair<String, String>>()
        var count = 0
        while (true) {
            check(count++ < 3000) { "With seed $seed, the session of the day $day never ends" }
            if (count == arrival) {
                val other = 1 - which
                // If its clock says another day, it is as if they were answered on that one.
                answered = answerOnIt(other, today + clocks[other]).takeIf { clocks[other] == clocks[which] }.orEmpty()
                meet()
                // A reset that the other one did not know of may cover what was answered there.
                answered = answered.filter { (course, item) ->
                    app.calendars.getValue(course).state(item)?.let { it.isAnswered && it.lastDay == day } == true
                }.toSet()
                val reply = app.study.open(app.text!!, app.now(day))
                arrivals++
                if (reply == null) {
                    // The other one has answered or read all that was left. A piece of a reading can still be here.
                    val left = app.study.take(Reply(emptyList(), null, false, false, session.state))
                    val isDone = left.step == null || left.step is Step.Read
                    assertTrue(isDone && !left.isTimeOver, "Seed $seed, day $day")
                    return
                }
                session = app.take(reply)
            }
            val step = session.step ?: return
            digest.addLine(describe(step))
            if (step is Step.Question && !step.isRepeat && count > arrival) {
                val place = step.course to step.exercise.item
                assertTrue(place !in answered, "Seed $seed, day $day: $place was already answered on the other one")
            }
            val milliseconds = random.nextLong(60_000)
            val reply = if (step is Step.Question) {
                session.answer(attemptAt(step.exercise, random.nextDouble() >= failing), milliseconds, app.now(day))
            } else session.shown(milliseconds, app.now(day))
            session = app.take(reply)
            if (random.nextInt(60) == 0) return
        }
    }

    /** The first questions of its own plan. Gives what was answered. */
    private fun answerOnIt(which: Int, day: Int): Set<Pair<String, String>> {
        val app = apps[which]
        var session = app.start(day)
        val answered = HashSet<Pair<String, String>>()
        repeat(random.nextInt(1, 6)) {
            val step = session.step ?: return answered
            if (step is Step.Question) answered += step.course to step.exercise.item
            session = app.take(
                if (step is Step.Question) session.answer(attemptAt(step.exercise, true), 1000, app.now(day))
                else session.shown(1000, app.now(day)),
            )
        }
        return answered
    }

    /** With the same events, both make the same plan, and so does one that has just been opened. */
    private fun checkSamePlans(day: Int) {
        val new = App(courses, "three").also { it.saved += apps[1].saved.shuffled(random); it.open() }
        val plans = (apps + new).map { app -> describe(app.study.plan(day)) }
        assertEquals(plans[0], plans[1], "Seed $seed, day $day: both devices")
        assertEquals(plans[0], plans[2], "Seed $seed, day $day: one that has just been opened")
    }

    private fun describe(plan: DayPlan): String =
        plan.entries.joinToString("\n") + "\n${plan.waiting} ${plan.millisecondsStudied} ${plan.others.size}"

    /** What is due and can be asked is in the plan or waits, and nothing else is. By the shortest rules. */
    private fun checkNothingIsLost(app: App, plan: DayPlan) {
        val due = courses.flatMap { course -> dueOf(app, course, plan.day).map { course.id to it } }.toSet()
        val asked = plan.entries.filterIsInstance<PlannedReview>().filter { it.part == PlanPart.REVIEWS }
            .map { it.course to it.item }
        val where = "Seed $seed, day ${plan.day}"
        assertTrue(due.containsAll(asked), "$where: ${asked - due} is not due")
        // A practice can also ask what is due.
        val practiced = plan.entries.filterIsInstance<PlannedReview>()
            .count { it.part == PlanPart.FIXED && it.course to it.item in due }
        assertEquals(due.size, asked.size + practiced + plan.waiting.reviews, where)
    }

    private fun dueOf(app: App, course: Course, day: Int): List<String> {
        val facts = app.study.history.log(course.id).valid.map { it.fact }
        val withdrawn = facts.filterIsInstance<Fact.Withdrawal>().map { it.exercise }.toSet()
        val settings = facts.filterIsInstance<Fact.Setting>()
        val least = settings.lastOrNull { it.name == Fact.Setting.LEAST_PRIORITY }?.leastPriority ?: 1
        val sections = course.sections.orEmpty().associateBy { it.id }
        fun isStudied(item: Item): Boolean {
            var section = item.section
            while (section != null) {
                settings.lastOrNull { it.name == Fact.Setting.STUDIED && it.section == section }?.studied
                    ?.let { return it }
                section = sections.getValue(section).parent
            }
            return true
        }
        val calendar = app.calendars.getValue(course.id)
        return course.items.filter { item ->
            val state = calendar.state(item.id)
            state != null && state.isAnswered && state.due <= day && !state.isExcluded && item.retired != true &&
                (item.priority ?: 2) >= least && isStudied(item) &&
                course.exercises.any {
                    it.item == item.id && it.retired != true && it.id !in withdrawn &&
                        (it.availableFrom == null || state.isMastered)
                }
        }.map { it.id }
    }
}

class RandomDevicesTest {
    @Test
    fun twoDevicesMakeTheSamePlans() {
        val arrivals = tryAll(1..STUDIES) { TwoDevices(it).study(14).arrivals }
        assertTrue(arrivals.sum() > STUDIES, "The other device is hardly ever used")
    }

    /** With some minutes every day, whoever does not fail ends up seeing everything. */
    @Test
    fun nobodyIsLeftWithoutNewMaterial() {
        tryAll(1..STUDIES / 10) { seed ->
            val random = Random(seed)
            val courses = List(random.nextInt(1, 4)) { randomCourse(random, "c$it") }
            val app = App(courses)
            app.setMinutes(random.nextInt(2, 20))
            val last = (10..400).firstOrNull { day ->
                var session = app.start(day)
                while (true) {
                    val step = session.step ?: break
                    session = app.take(
                        if (step is Step.Question) session.answer(attemptAt(step.exercise, true), 20_000, app.now(day))
                        else session.shown(20_000, app.now(day)),
                    )
                }
                val plan = app.study.plan(day + 1, minutes = 1000)
                plan.entries.none { it.part == PlanPart.NEW || it.part == PlanPart.ROOM } && plan.waiting.whyNew == null
            }
            assertTrue(last != null, "Seed $seed: there is always something that never comes")
        }
    }

    @Test
    fun everyPlatformGivesTheSame() {
        val digest = Checksum()
        for (seed in 1..60) digest.addLine(TwoDevices(seed).study(10).digest.toString())
        assertEquals("93d8fd01", digest.toString())
    }
}
