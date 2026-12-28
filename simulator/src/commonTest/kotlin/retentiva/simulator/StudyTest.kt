/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/. */

package retentiva.simulator

import retentiva.course.Course
import retentiva.course.Rules
import retentiva.memory.ItemState
import retentiva.memory.ReviewCalendar
import retentiva.memory.ScheduleRules
import retentiva.memory.Syllabus
import retentiva.memory.SyllabusItem
import retentiva.progress.AnswerResult
import retentiva.progress.Checksum
import retentiva.progress.Event
import retentiva.progress.Fact
import retentiva.progress.writeEvent
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class StudyTest {
    private val tireless = Habits(minutes = 1440.0, missedDays = 0.0)
    private val rules = ONLY_THE_MODEL.rules

    private fun someone(habits: Habits, memory: TrueMemory = TrueMemory.AS_THE_MODEL, number: Int = 0) =
        Person(number, memory, habits)

    /** What is done on each day, counted from 0, whatever the answers are. */
    private fun fixedPlan(isMistaken: Boolean = false, choices: (Int) -> List<Choice>) =
        Way("a list", rules, isMistaken) {
            var day = 0
            var left = ArrayDeque<Choice>()
            DailyPlan { today ->
                if (today.day != day) left = ArrayDeque(choices(today.day - FIRST_DAY))
                day = today.day
                left.removeFirstOrNull()
            }
        }

    private fun new(vararg items: Int) = items.map { Choice.New("item-$it") }
    private fun review(vararg items: Int) = items.map { Choice.Review("item-$it") }

    private val Study.events get() = history.log(COURSE).events
    private val Study.answers get() = events.mapNotNull { it.fact as? Fact.Answer }
    private val Study.daysStudied get() = answers.map { it.day - FIRST_DAY }.distinct()
    private val Study.lines get() = events.map(::writeEvent)

    /** Such as `d1 95000: item-2 incorrect 20000 repeat`: the day, when it ended, what it was and how long it took. */
    private val Event.inShort: String
        get() {
            val (day, what) = when (val fact = fact) {
                is Fact.Reading -> fact.day to "${fact.reading} ${fact.milliseconds}"
                is Fact.Answer -> fact.day to "${fact.item} ${fact.result.written} ${fact.milliseconds}" +
                    (if (fact.isRepeat) " repeat" else "")
                else -> error("Nobody records a ${fact::class.simpleName}")
            }
            return "d${day - FIRST_DAY} ${time - startOf(day)}: $what"
        }

    private fun startOf(day: Int) = day * 86_400_000L

    /** Whole studies from beginning to end, with a break and with fewer minutes after it. */
    @Test
    fun wholeStudies() = runCases("people.json") { case ->
        val habits = Habits(minutes = 12.0, breakDays = 14, minutesKept = 0.5)
        val person = Person(case.getValue("person").asInt, TrueMemory.valueOf(case["memory"].asText!!), habits)
        val way = ONLY_THE_MODEL.copy(isMistaken = case.getValue("isMistaken").asBoolean)
        val outcome = study(person, way, days = 120, items = 200).outcome
        fun check(name: String, actual: Double) = assertEquals(case.getValue(name).asNumber, actual, 1e-9, name)
        check("remembered", outcome.remembered)
        check("afterAMonth", outcome.afterAMonth)
        check("shaky", outcome.shaky)
        check("recalled", outcome.recalled!!)
        check("daysThatDidNotFit", outcome.daysThatDidNotFit)
        check("busiestDay", outcome.busiestDay)
        check("seen", outcome.seen)
    }

    @Test
    fun whoNeverMissesStudiesEveryDay() {
        val way = Way("one a day", rules) { DailyPlan(::nextNew) }
        assertEquals((0 until 30).toList(), study(someone(tireless), way, 30, 10_000).daysStudied)
    }

    private fun nextNew(today: Today): Choice? =
        today.unseen.firstOrNull()?.takeIf { today.calendar.states().none { it.firstSeen == today.day } }
            ?.let(Choice::New)

    @Test
    fun whoAlwaysMissesOnlyStartsTheCourse() {
        val outcome = study(someone(Habits(missedDays = 1.0)), ONLY_THE_MODEL, 30, 10_000)
        assertEquals(listOf(0), outcome.daysStudied)
        assertEquals(0.0, outcome.outcome.busiestDay)
        assertNull(outcome.outcome.recalled)
    }

    @Test
    fun whatIsAssumedIfNothingIsSaid() {
        assertEquals(Habits(30.0, 1.0 / 7, 0, 1.0, Costs(20.0, 35.0, 20.0), 1.0), Habits())
        assertEquals(6_667L, milliseconds(20.0 / 3))
    }

    @Test
    fun aBreakStartsInTheMiddle() {
        fun daysOff(days: Int, breakDays: Int): List<Int> {
            val person = someone(Habits(missedDays = 0.0, breakDays = breakDays))
            return (0 until days).filter { !person.studiesOn(it, days) }
        }
        assertEquals(listOf(10, 11, 12, 13, 14), daysOff(20, 5))
        assertEquals(listOf(3, 4), daysOff(5, 2))
        assertEquals(listOf(5, 6, 7, 8, 9), daysOff(10, 100))
        assertEquals(emptyList(), daysOff(20, 0))
        assertEquals(emptyList(), daysOff(1, 5))
    }

    @Test
    fun fewerMinutesAreLeftFromTheMiddleOn() {
        val person = someone(Habits(minutes = 10.0, minutesKept = 0.25))
        assertEquals(listOf(600.0, 600.0, 150.0, 150.0), (0 until 4).map { person.secondsOn(it, 4) })
        assertEquals(listOf(600.0, 600.0, 150.0), (0 until 3).map { person.secondsOn(it, 3) })
    }

    /** Nobody has forgotten anything on the first day, so nothing tells one memory from another. */
    @Test
    fun theEngineOnlyKnowsTheAnswers() {
        val firstDays = TrueMemory.entries.map { study(someone(Habits(), it), ONLY_THE_MODEL, 1, 10_000).lines }
        assertEquals(1, firstDays.distinct().size)
        val study = study(someone(Habits(), TrueMemory.WEAKER), Way("as usual", Rules()), 40, 10_000)
        for (event in study.events) {
            assertNull(event.extra)
            (event.fact as? Fact.Reading)?.let {
                assertEquals(Fact.Reading(it.reading, it.day, milliseconds = it.milliseconds), it)
                continue
            }
            val answer = event.fact as Fact.Answer
            val known = Fact.Answer(
                answer.item, answer.exercise, answer.day, answer.result, milliseconds = answer.milliseconds,
                sessionStart = answer.sessionStart, isRepeat = answer.isRepeat,
                // What the engine itself decided.
                due = answer.due, unbalancedDue = answer.unbalancedDue, engine = answer.engine, model = answer.model,
                targetRetention = answer.targetRetention, personalFactor = answer.personalFactor,
                fingerprint = answer.fingerprint, knownTargetChange = answer.knownTargetChange,
                knownReset = answer.knownReset,
            )
            assertEquals(known, answer)
        }
    }

    /** The calendar that a plan sees is the one that comes out of the events. */
    @Test
    fun theHistoryIsEnoughToGoOn() {
        var last: ReviewCalendar? = null
        val way = Way("as usual", Rules()) { course ->
            val plan = DueAndFits(course)
            DailyPlan { today -> last = today.calendar; plan.next(today) }
        }
        val study = study(someone(Habits()), way, 40, 10_000)
        val anyItem = object : Syllabus {
            override fun find(item: String) = SyllabusItem()
            override fun parentOf(section: String): String? = null
            override fun rulesOf(section: String?) = ScheduleRules()
        }
        val rebuilt = ReviewCalendar(study.history, COURSE, anyItem)
        assertEquals(last!!.states().associateBy { it.item }, rebuilt.states().associateBy { it.item })
    }

    @Test
    fun twoPlansThatDoTheSameGiveTheSame() {
        // It looks at everything again each time, and the other one keeps its list.
        val again = ONLY_THE_MODEL.copy {
            DailyPlan { today ->
                val due = today.calendar.dueOn(today.day)
                    .minWithOrNull(compareBy({ it.due }, { it.item.substringAfter('-').toInt() }))
                when {
                    due != null -> Choice.Review(due.item)
                    today.secondsLeft >= 40 && today.unseen.isNotEmpty() -> Choice.New(today.unseen[0])
                    else -> null
                }
            }
        }
        for (memory in TrueMemory.entries) {
            val one = study(someone(Habits(), memory, 4), ONLY_THE_MODEL, 50, 400)
            val other = study(someone(Habits(), memory, 4), again, 50, 400)
            assertEquals(one.lines, other.lines)
            assertEquals(one.outcome, other.outcome)
        }
    }

    @Test
    fun theLuckOfAnItemDoesNotDependOnTheOthers() {
        for (memory in TrueMemory.entries) for (number in 0 until 10) {
            val alone = fixedPlan { day -> if (day == 0) new(5) else if (day % 4 == 0) review(5) else emptyList() }
            val last = fixedPlan { day ->
                if (day == 0) new(9, 2, 7, 5) else if (day % 4 == 0) review(2, 5, 9) else review(7, 2)
            }
            val results = listOf(alone, last).map { way ->
                study(someone(tireless, memory, number), way, 60, 10).answers.filter { it.item == "item-5" }
                    .map { it.day to it.result }
            }
            assertEquals(results[0], results[1], "$memory")
        }
    }

    /** Nothing starts without the 20 seconds that asking takes, and what has started is finished. */
    @Test
    fun theTimeIsExceededByOneThingAtMost() {
        val greedy = Way("always new", rules) { DailyPlan { today -> today.unseen.firstOrNull()?.let(Choice::New) } }
        for (way in listOf(greedy, ONLY_THE_MODEL, FIXED_STEPS)) for (number in 0 until 5) {
            val habits = Habits(minutes = 7.0, missedDays = 0.0)
            val byDay = study(someone(habits, number = number), way, 60, 10_000).events
                .groupBy { (it.fact as? Fact.Answer)?.day ?: (it.fact as Fact.Reading).day }
            assertEquals(60, byDay.size)
            for ((day, events) in byDay) {
                val isNew = events[events.size - 2].fact is Fact.Reading
                val answered = events.last().time - startOf(day)
                val began = answered - (if (isNew) 40_000 else 20_000)
                assertTrue(began <= 400_000, "Something started after $began ms")
                // The greedy one only stops when nothing else can start.
                val isWrong = (events.last().fact as Fact.Answer).result == AnswerResult.INCORRECT
                if (way === greedy) assertTrue(answered + (if (isWrong) 35_000 else 0) > 400_000)
            }
        }
        // The first two are right: 40 seconds, and then exactly the 20 that asking takes.
        val minute = study(someone(Habits(minutes = 1.0), number = 3), greedy, 1, 10)
        assertEquals(listOf(20_000L, 40_000L, 60_000L, 80_000L), minute.events.map { it.time - startOf(FIRST_DAY) })
    }

    /**
     * For person 0, item 2 is wrong the first time and the others are right. In that memory, half of what is right is
     * forgotten after 7 days.
     */
    @Test
    fun theEventsOfSomeDaysByHand() {
        val way = fixedPlan { day ->
            when (day) {
                0 -> new(0, 2) + review(2, 0) + new(8, 9, 10)
                7 -> review(9, 10, 8, 8, 8) + new(4)
                8 -> review(8, 2)
                else -> emptyList()
            }
        }
        val study = study(someone(tireless, TrueMemory.ANOTHER_SHAPE), way, 9, 11)
        val expected = listOf(
            "d0 20000: reading-0 20000",
            "d0 40000: item-0 correct 20000",
            "d0 60000: reading-2 20000",
            "d0 80000: item-2 incorrect 20000",
            // After the 35 seconds of the correction.
            "d0 135000: item-2 correct 20000 repeat",
            // It had been right, so this is one more answer. Its number is 0.018, so it is hard.
            "d0 155000: item-0 partial 20000",
            "d0 175000: reading-8 20000",
            "d0 195000: item-8 correct 20000",
            "d0 215000: reading-9 20000",
            "d0 235000: item-9 correct 20000",
            "d0 255000: reading-10 20000",
            "d0 275000: item-10 correct 20000",
            // Their numbers are 0.136, 0.219 and 0.984, and what is under 0.5 is recalled. The second one is hard.
            "d7 20000: item-9 correct 20000",
            "d7 40000: item-10 partial 20000",
            "d7 60000: item-8 incorrect 20000",
            "d7 115000: item-8 correct 20000 repeat",
            // It was right a moment ago, but had been failed on this day.
            "d7 135000: item-8 correct 20000 repeat",
            "d7 155000: reading-4 20000",
            "d7 175000: item-4 correct 20000",
            // Nothing is a repetition on the next day. The numbers are 0.78 of 0.82, and hard, and 0.13 of 0.02.
            "d8 20000: item-8 partial 20000",
            "d8 40000: item-2 incorrect 20000",
        )
        assertEquals(expected.joinToString("\n"), study.events.joinToString("\n") { it.inShort })
        for (answer in study.answers) assertEquals(startOf(answer.day), answer.sessionStart)
        // The last failure is corrected too, although nothing comes after it.
        assertEquals((275 + 175 + 40 + 35) / 60.0 / 9, study.outcome.minutes, 1e-12)
    }

    /** A pace of a third takes 6,666.67 ms to read and as many to ask, which are 13,333.33 together. */
    @Test
    fun eachThingTakesItsTime() {
        val way = fixedPlan { new(0, 1, 2, 3) }
        fun events(pace: Double) = study(someone(tireless.copy(pace = pace)), way, 1, 4).events.map { it.inShort }
        val slow = listOf(
            "d0 30000: reading-0 30000", "d0 60000: item-0 correct 30000",
            "d0 90000: reading-1 30000", "d0 120000: item-1 partial 30000",
            "d0 150000: reading-2 30000", "d0 180000: item-2 incorrect 30000",
            "d0 262500: reading-3 30000", "d0 292500: item-3 correct 30000",
        )
        assertEquals(slow, events(1.5))
        val quick = listOf(
            "d0 6667: reading-0 6667", "d0 13333: item-0 correct 6666",
            "d0 20000: reading-1 6667", "d0 26666: item-1 partial 6666",
        )
        assertEquals(quick, events(1.0 / 3).take(4))
    }

    @Test
    fun whatIsNotReadIsNotRecorded() {
        val habits = tireless.copy(costs = Costs(reading = 0.0))
        val study = study(someone(habits), fixedPlan { new(0, 2, 3) }, 1, 4)
        val expected = listOf(
            "d0 20000: item-0 correct 20000", "d0 40000: item-2 incorrect 20000", "d0 95000: item-3 correct 20000",
        )
        assertEquals(expected, study.events.map { it.inShort })
    }

    /** The app does not know what the wrong rule hides, so it does not take it as a failure. */
    @Test
    fun onlyWhatWasRecordedAsIncorrectOnThatDayIsRepeated() {
        val all = IntArray(60) { it }
        for (memory in TrueMemory.entries) {
            val way = fixedPlan(isMistaken = true) { day ->
                if (day % 9 != 0) emptyList() else (if (day == 0) new(*all) else review(*all)) + review(*all)
            }
            val answers = study(someone(tireless, memory), way, 46, 60).answers
            for (own in answers.groupBy { it.item to it.day }.values) {
                val (first, second) = own
                assertEquals(listOf(false, first.result == AnswerResult.INCORRECT), own.map { it.isRepeat })
                assertTrue(second.result != AnswerResult.INCORRECT, "No time has gone by, so it is recalled")
            }
            assertTrue(answers.count { it.isRepeat } > 5, "$memory")
        }
    }

    /** It says nothing about how much was remembered, so for the calendar it is as if it had not been asked again. */
    @Test
    fun whatWasFailedCanBeAskedUntilItIsRight() {
        for (memory in TrueMemory.entries) {
            var repeated = 0
            val way = ONLY_THE_MODEL.copy { course ->
                val plan = DueAndFits(course)
                var item: String? = null
                var before: ItemState? = null
                DailyPlan { today ->
                    val last = item?.let { today.calendar.historyOf(it).last().event.fact as Fact.Answer }
                    if (last != null && last.day == today.day) {
                        val state = today.calendar.state(last.item)!!
                        if (last.isRepeat) assertEquals(before, state) else before = state
                        val isWrong = last.result == AnswerResult.INCORRECT
                        if (isWrong || last.isRepeat) {
                            assertEquals(today.day + 1 to true, state.due to state.isFailing)
                            assertTrue(today.calendar.dueOn(today.day).none { it.item == last.item })
                        }
                        if (isWrong || last.isRepeat && last.result != AnswerResult.CORRECT) {
                            repeated++
                            return@DailyPlan Choice.Review(last.item)
                        }
                    }
                    plan.next(today).also { next ->
                        item = when (next) {
                            is Choice.Review -> next.item
                            is Choice.New -> next.item
                            null -> null
                        }
                    }
                }
            }
            val answers = study(someone(tireless, memory), way, 40, 300).answers
            assertEquals(answers.count { it.isRepeat }, repeated)
            assertTrue(answers.any { it.isRepeat && it.result == AnswerResult.PARTIAL }, "Some are asked twice more")
            val failed = answers.filter { it.isRepeat }.groupBy { it.item to it.day }
            assertTrue(failed.size > 20, "$memory")
            for (own in failed.values) assertEquals(AnswerResult.CORRECT, own.last().result)
        }
    }

    /** What a plan can know of a course: each item has a text of its own to read. */
    @Test
    fun eachItemComesFromItsReading() {
        var given: Course? = null
        study(someone(tireless), Way("none", rules) { course -> given = course; DailyPlan { null } }, 1, 3)
        val course = given!!
        assertEquals(listOf("reading-0", "reading-1", "reading-2"), course.items.map { it.reading })
        assertEquals(course.items.map { it.reading }, course.readings!!.map { it.id })
        for (reading in course.readings!!) assertEquals(60, reading.passages.single().text.split(' ').size)
    }

    @Test
    fun aPlanKnowsWhatThingsCostAndWhatIsLeft() {
        val left = mutableListOf<Double>()
        val costs = mutableSetOf<Costs>()
        val way = Way("two", rules) {
            DailyPlan { today ->
                left += today.secondsLeft
                costs += today.costs
                if (left.size < 3) Choice.New(today.unseen.first()) else null
            }
        }
        study(someone(Habits(minutes = 5.0, pace = 0.5)), way, 1, 5)
        assertEquals(listOf(300.0, 280.0, 260.0), left)
        assertEquals(setOf(Costs(10.0, 17.5, 10.0)), costs)
    }

    /** One of each four things that were forgotten is recorded as `partial`. The person learns and spends the same. */
    @Test
    fun theWrongRuleOnlyChangesWhatIsRecorded() {
        val all = IntArray(200) { it }
        fun studied(isMistaken: Boolean) = study(
            someone(tireless, TrueMemory.ANOTHER_SHAPE),
            fixedPlan(isMistaken) { day ->
                if (day == 0) new(*all) else if (day % 15 == 0) review(*all) else emptyList()
            },
            days = 91, items = 200,
        )
        val right = studied(false)
        val wrong = studied(true)
        assertEquals(right.answers.size, wrong.answers.size)
        val pairs = right.answers.zip(wrong.answers)
        for ((one, other) in pairs) {
            assertEquals(one.item to one.milliseconds, other.item to other.milliseconds)
            assertTrue(!one.isRepeat && !other.isRepeat)
            if (one.result == other.result) continue
            assertEquals(AnswerResult.INCORRECT to AnswerResult.PARTIAL, one.result to other.result)
        }
        assertEquals(right.events.map { it.time }, wrong.events.map { it.time })
        val firstOnes = pairs.take(200)
        assertTrue(firstOnes.any { it.first.result == AnswerResult.INCORRECT })
        assertTrue(firstOnes.all { it.first.result == it.second.result }, "Nothing is forgotten the first time")
        val forgotten = pairs.drop(200).filter { it.first.result == AnswerResult.INCORRECT }
        val changed = forgotten.count { it.second.result == AnswerResult.PARTIAL } * 100.0 / forgotten.size
        assertTrue(forgotten.size > 500 && changed in 21.0..29.0, "$changed% of ${forgotten.size}")
        assertEquals(right.outcome.remembered, wrong.outcome.remembered)
        assertEquals(right.outcome.minutes, wrong.outcome.minutes)
    }

    /** For person 0 the first item is right, so it takes 7 days to forget half of it. */
    @Test
    fun theOutcomeByHand() {
        fun after(days: Int): Outcome = study(
            someone(Habits(missedDays = 0.0), TrueMemory.ANOTHER_SHAPE),
            fixedPlan { day -> if (day == 0) new(0) else emptyList() }, days, items = 1,
        ).outcome
        val one = after(1)
        assertEquals(0.9057236642639067, one.remembered, 1e-12)
        assertEquals(0.04643732153552963, one.afterAMonth, 1e-12)
        assertEquals(0.9057236642639067 / (40.0 / 60), one.perMinute, 1e-12)
        assertEquals(40.0 / 60, one.minutes, 1e-12)
        assertEquals(1.0, one.seen)
        assertNull(one.recalled)
        // 0.74 after three days, and 0.67 after four.
        assertEquals(listOf(0.0, 100.0), listOf(after(3).shaky, after(4).shaky))
        // It is due from the second day on, and nobody reviews it.
        val four = after(4)
        assertEquals(listOf(50.0, 1.0, 10.0 / 60), listOf(four.daysThatDidNotFit, four.busiestDay, four.minutes))
    }

    /** What is reviewed before its day says nothing about whether the calendar is right. */
    @Test
    fun onlyWhatWasDueCountsAsRecalled() {
        fun recalled(vararg reviewed: Int) = study(
            someone(tireless, TrueMemory.STRONGER),
            fixedPlan { day -> if (day == 0) new(0) else if (day in reviewed) review(0) else emptyList() },
            days = 5, items = 1,
        ).outcome.recalled
        assertNull(recalled(1))
        assertEquals(100.0, recalled(2))
    }

    @Test
    fun theSmallestStudies() {
        val nothing = Outcome(0.0, 0.0, 0.0, 0.0, null, 0.0, 0.0, 0.0, 0.0)
        for (way in listOf(ONLY_THE_MODEL, FIXED_STEPS)) {
            assertEquals(nothing, study(someone(Habits(minutes = 0.0)), way, 20, 100).outcome)
            assertEquals(nothing, study(someone(Habits()), way, 20, 0).outcome)
            assertEquals(1.0, study(someone(Habits()), way, 20, 1).outcome.seen)
            val day = study(someone(Habits()), way, 1, 10_000)
            assertEquals(listOf(0), day.daysStudied)
            assertEquals(day.answers.size.toDouble(), day.outcome.seen)
        }
    }

    @Test
    fun whatCannotBeIsRefused() {
        fun refuses(what: () -> Unit) = assertFailsWith<IllegalArgumentException> { what() }
        refuses { study(someone(tireless), fixedPlan { review(0) }, 1, 1) }
        refuses { study(someone(tireless), fixedPlan { new(0, 0) }, 1, 1) }
        refuses { study(someone(tireless), fixedPlan { new(1) }, 1, 1) }
        refuses { study(someone(tireless), ONLY_THE_MODEL, 0, 1) }
        refuses { study(someone(tireless), ONLY_THE_MODEL, 1, -1) }
        refuses { Costs(asking = 0.0) }
        refuses { Costs(failing = -1.0) }
        refuses { Costs(reading = -1.0) }
        refuses { Habits(minutes = -1.0) }
        refuses { Habits(minutes = 1441.0) }
        refuses { Habits(missedDays = 1.1) }
        refuses { Habits(minutesKept = -0.1) }
        refuses { Habits(breakDays = -1) }
        refuses { Habits(pace = 0.0) }
    }

    /** The same on every platform, to the last digit. The numbers are the ones that the JVM gave. */
    @Test
    fun everyPlatformGivesTheSame() {
        val ways = listOf(Way("as usual", Rules()), Way("as usual, but wrong", Rules(), isMistaken = true), FIXED_STEPS)
        val digests = TrueMemory.entries.map { memory ->
            val checksum = Checksum()
            for ((n, way) in ways.withIndex()) {
                val study = study(Person(n, memory, Habits(minutes = 15.0, breakDays = 7)), way, 90, 300)
                study.lines.forEach(checksum::addLine)
                with(study.outcome) {
                    listOf(
                        remembered, afterAMonth, perMinute, shaky, recalled!!, daysThatDidNotFit, busiestDay, seen,
                        minutes,
                    )
                }.forEach { checksum.addLine(it.toRawBits().toString(16)) }
            }
            checksum.toString()
        }
        assertEquals("c9628737 80d4f095 ef58cb6a 53b8ef91 41e64475", digests.joinToString(" "))
    }

    @Test
    fun eachPersonHasTheirOwnLuck() {
        val some = (0 until 3).map { study(someone(Habits(), number = it), ONLY_THE_MODEL, 20, 100).lines }
        assertEquals(3, some.distinct().size)
        assertNotEquals(luck(1, 2, 3), luck(2, 1, 3))
    }
}
