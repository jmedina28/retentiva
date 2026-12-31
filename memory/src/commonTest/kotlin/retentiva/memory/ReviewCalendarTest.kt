/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/. */

package retentiva.memory

import retentiva.course.AfterLastStep
import retentiva.course.Level
import retentiva.course.SameDayRepeat
import retentiva.course.Struggling
import retentiva.course.readCourse
import retentiva.progress.AnswerReference
import retentiva.progress.AnswerResult
import retentiva.progress.AnswerResult.CORRECT
import retentiva.progress.AnswerResult.EASY
import retentiva.progress.AnswerResult.INCORRECT
import retentiva.progress.AnswerResult.PARTIAL
import retentiva.progress.AnswerResult.NOT_ASKED
import retentiva.progress.Checksum
import retentiva.progress.Event
import retentiva.progress.Fact
import retentiva.progress.History
import retentiva.progress.NEVER
import retentiva.progress.SessionKind
import retentiva.progress.VoidTarget
import retentiva.progress.WholeHistoryNeededException
import retentiva.progress.readEvent
import retentiva.progress.reference
import retentiva.progress.writeEvent
import kotlin.math.abs
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds
import kotlin.time.measureTimedValue

class ReviewCalendarTest {
    private val today = 20_000

    private fun courseWith(
        rules: ScheduleRules = ScheduleRules(),
        items: Int = 40,
        place: SyllabusItem = SyllabusItem(),
    ) = SmallCourse(mapOf(null to rules), emptyMap(), (0 until items).associate { "p$it" to place })

    private fun answer(item: String, day: Int, result: AnswerResult = CORRECT) =
        Fact.Answer(item, "$item-1", day, result)

    /** Answers in one device, as an app does. */
    private class App(syllabus: Syllabus, val device: String = "a", model: MemoryModel = Fsrs6()) {
        val history = History("s")
        val calendar = ReviewCalendar(history, "c", syllabus, model)

        fun record(fact: Fact, time: Long, workload: Workload? = null): Event =
            calendar.eventFor(fact, time, device, workload = workload).also { take(listOf(it)) }

        fun take(events: List<Event>, course: String? = "c"): Int = calendar.update(history.add(course, events))
        fun due(item: String) = calendar.state(item)?.due
    }

    private fun App.answer(item: String, day: Int, result: AnswerResult = CORRECT, time: Long = 0) =
        record(this@ReviewCalendarTest.answer(item, day, result), day * DAY + time).fact as Fact.Answer

    private val exact = ScheduleRules(balanceWorkload = false, personalize = false)

    /** Everything that the engine decides goes with the answer, and it is what is known of the item afterwards. */
    @Test
    fun anAnswerSaysHowItsDateWasDecided() {
        val app = App(courseWith(exact.copy(targetRetention = 0.9)))
        val first = app.answer("p1", today)
        assertEquals(
            listOf(today + 2, null, ENGINE_VERSION, "fsrs-6", 0.9, 1.0, "00000000", 0L, null),
            first.run {
                listOf(
                    due, unbalancedDue, engine, model, targetRetention, personalFactor, fingerprint,
                    knownTargetChange, knownReset,
                )
            },
        )
        app.record(Fact.Setting.targetRetention(0.8), today * DAY + 5)
        app.record(Fact.Reset(listOf("p2")), today * DAY + 6)
        val second = app.answer("p1", today + 2)
        assertEquals(0.8 to today * DAY + 5, second.targetRetention to second.knownTargetChange)
        assertNull(second.knownReset)
        assertNotEquals("00000000", second.fingerprint)
        assertEquals(second.due, app.due("p1"))
        assertEquals(today * DAY + 6, app.answer("p2", today + 2).knownReset)
    }

    /** What the app may have copied from another answer is not taken as good. */
    @Test
    fun whatTheEngineDecidesCannotBeGiven() {
        val app = App(courseWith(exact))
        val copied = answer("p1", today).copy(
            due = 1, unbalancedDue = 2, engine = "x", model = "y", targetRetention = 0.5, personalFactor = 3.0,
            fingerprint = "ffffffff", knownTargetChange = 7, knownReset = 8,
        )
        val saved = app.record(copied, today * DAY).fact as Fact.Answer
        assertEquals(app.calendar.state("p1")!!.due, saved.due)
        assertEquals(listOf(null, "fsrs-6", 0.85, "00000000", 0L, null), saved.run {
            listOf(unbalancedDue, model, targetRetention, fingerprint, knownTargetChange, knownReset)
        })
    }

    /** What has yet to be recorded is as if it had been worth that when it was given, whatever came in between. */
    @Test
    fun whatIsGradedAgainIsDecidedInItsPlace() {
        for (seed in 1..400) {
            val random = Random(seed)
            fun result() = listOf(CORRECT, PARTIAL, INCORRECT, EASY).random(random)
            val app = App(courseWith(ScheduleRules(balanceWorkload = seed % 4 == 0)))
            var day = today
            var time = 0L
            fun pass(days: Int) {
                day += days
                time = maxOf(time + 1000, day * DAY)
            }
            fun something() {
                pass(random.nextInt(4))
                app.record(
                    when (random.nextInt(8)) {
                        0 -> Fact.Introduction("p0", day)
                        1 -> Fact.Setting.targetRetention(listOf(0.8, 0.85, 0.9).random(random))
                        else -> answer("p${random.nextInt(2)}", day, result())
                    },
                    time,
                )
            }
            repeat(random.nextInt(6)) { something() }
            pass(1)
            fun given(result: AnswerResult) = app.calendar.eventFor(answer("p0", day, result), time, "a")
            val event = given(result())
            val now = result()
            val expected = given(now)
            val fact = answer("p0", day, now)
            repeat(random.nextInt(6)) { something() }
            val again = app.calendar.gradedAgain(event, fact)
            // The day that is chosen depends on what else there is, and that is known now.
            fun plain(one: Event) = (one.fact as Fact.Answer)
                .let { it.copy(due = it.unbalancedDue ?: it.due, unbalancedDue = null) }
            assertEquals(plain(expected), plain(again), "$seed")
            assertEquals(event.time to event.order, again.time to again.order)
            assertEquals(again, readEvent(writeEvent(again)).event)
        }
    }

    @Test
    fun whatIsGradedAgainDoesNotKnowWhatWasStartedOverLater() {
        val app = App(courseWith(exact))
        app.answer("p1", today)
        val event = app.calendar.eventFor(answer("p1", today + 3, INCORRECT), (today + 3) * DAY, "a")
        app.record(Fact.Reset(listOf("p1")), (today + 4) * DAY)
        val again = app.calendar.gradedAgain(event, answer("p1", today + 3))
        assertNull((again.fact as Fact.Answer).knownReset)
        app.take(listOf(again))
        assertNull(app.calendar.state("p1"))
    }

    /** What did not count has nothing stored of how it would have been decided. */
    @Test
    fun whatStartsToCountIsDecidedInItsPlace() {
        for (before in listOf(null, 0.9)) {
            val app = App(courseWith(exact))
            if (before != null) app.record(Fact.Setting.targetRetention(before), (today - 1) * DAY)
            fun given(fact: Fact) = app.calendar.eventFor(fact, today * DAY, "a")
            val wrong = given(answer("p1", today, INCORRECT).copy(counts = false))
            val right = given(answer("p1", today))
            app.record(Fact.Setting.targetRetention(0.7), (today + 1) * DAY)
            app.answer("p1", today + 2, INCORRECT)
            assertEquals(right.fact, app.calendar.gradedAgain(wrong, answer("p1", today)).fact)
            // And the other way round, it says nothing of how it was decided.
            val notCounted = answer("p1", today, INCORRECT).copy(counts = false)
            assertEquals(wrong.fact, app.calendar.gradedAgain(right, notCounted).fact)
        }
    }

    /** It was asked with the text of before, so if that is revised, it no longer counts. */
    @Test
    fun whatIsGradedAgainSaysWithWhichVersionItWasAsked() {
        fun course(name: String, since: String? = null) = object : Syllabus by courseWith(
            exact, place = SyllabusItem(validSince = since),
        ) { override val version = name }
        val event = App(course("2026-01-01")).calendar.eventFor(answer("p1", today, INCORRECT), today * DAY, "a")
        for ((since, due) in listOf(null to today + 4, "2027-01-01" to null)) {
            val app = App(course("2027-01-01", since))
            val again = app.calendar.gradedAgain(event, answer("p1", today)).fact as Fact.Answer
            assertEquals("2026-01-01" to due, again.version to again.due)
        }
    }

    /** An amendment holds from the beginning, although it is made later. */
    @Test
    fun whatIsGradedAgainKnowsWhatWasAmended() {
        val app = App(courseWith(exact))
        val first = app.record(answer("p1", today, INCORRECT), today * DAY)
        val event = app.calendar.eventFor(answer("p1", today + 1, INCORRECT), (today + 1) * DAY, "a")
        val reference = AnswerReference(first.time, first.order, first.device)
        app.record(Fact.Amendment("p1", reference, CORRECT), (today + 2) * DAY)
        val again = app.calendar.gradedAgain(event, answer("p1", today + 1)).fact as Fact.Answer
        app.take(listOf(event.copy(fact = again)))
        assertEquals(again.due, app.due("p1"))
    }

    /** What does not decide any date does not say how it was decided. */
    @Test
    fun anAnswerThatDecidesNothingSaysNothing() {
        val app = App(courseWith(exact))
        app.answer("p1", today)
        fun decided(fact: Fact.Answer, time: Long) =
            (app.record(fact, today * DAY + time).fact as Fact.Answer).run { listOf(due, engine, fingerprint) }
        val nothing = listOf(null, null, null)
        assertEquals(nothing, decided(answer("p1", today + 1).copy(counts = false), 1))
        assertEquals(nothing, decided(answer("p1", today + 1).copy(isRepeat = true), 2))
        // It could be amended later, and then with what it was decided will be needed.
        assertEquals(listOf(null, ENGINE_VERSION), decided(answer("p1", today + 1, NOT_ASKED), 3).take(2))
        assertEquals(listOf(null, ENGINE_VERSION), decided(answer("p1", today), 4).take(2))
        assertFailsWith<IllegalArgumentException> { decided(answer("elsewhere", today), 5) }
        // A failure of the same day does bring it back sooner.
        assertEquals(today + 1, decided(answer("p1", today, INCORRECT), 6).first())
        assertNull(App(courseWith(exact.copy(steps = listOf(3)))).answer("p1", today).model)
    }

    /** Without it, what was answered would stop counting the first time that a text is revised. */
    @Test
    fun whatIsRecordedSaysTheVersionOfTheCourse() {
        val syllabus = object : Syllabus by courseWith(exact) { override val version = "2027-01-15" }
        val app = App(syllabus)
        fun versionOf(fact: Fact) = when (val saved = app.record(fact, today * DAY).fact) {
            is Fact.Answer -> saved.version
            is Fact.Introduction -> saved.version
            is Fact.Advance -> saved.version
            is Fact.Reading -> saved.version
            is Fact.Withdrawal -> saved.version
            else -> null
        }
        val all = listOf(
            answer("p1", today), Fact.Introduction("p2", today), Fact.Advance("p1", today), Fact.Reading("r", today),
            Fact.Withdrawal("p3-1"),
        )
        assertEquals(List(5) { "2027-01-15" }, all.map(::versionOf))
        assertEquals("2026", versionOf(answer("p1", today).copy(version = "2026")), "What the app says is kept")
        assertNull((App(courseWith(exact)).answer("p1", today)).version)
    }

    /** A program with older rules then knows that it has to leave it alone. */
    @Test
    fun aCorrectionSaysWithWhatItWasRecorded() {
        val dated = object : Syllabus by courseWith(exact) { override val version = "2027-01-15" }
        fun recorded(syllabus: Syllabus, version: String?): List<String?> {
            val app = App(syllabus)
            val answer = app.record(answer("p1", today, INCORRECT), today * DAY)
            val reference = AnswerReference(answer.time, answer.order, answer.device)
            // Whoever wrote it, and with whatever another one said.
            val given = Fact.Amendment("p1", reference, CORRECT, "teacher", version = version, engine = "99.0")
            val saved = app.record(given, today * DAY + 1).fact as Fact.Amendment
            return listOf(saved.version, saved.engine)
        }
        assertEquals(listOf<String?>("2027-01-15", ENGINE_VERSION), recorded(dated, null))
        assertEquals(listOf<String?>("2026", ENGINE_VERSION), recorded(dated, "2026"), "What the app says is kept")
        assertEquals(listOf(null, ENGINE_VERSION), recorded(courseWith(exact), null))
    }

    /** Of both answers only their day is known, so they are in the same place. A failure cannot count as a success. */
    @Test
    fun whatWasAmendedDoesNotPassToTheAnswerOfAnotherImport() {
        val app = App(courseWith(exact))
        val moment = (today - 5) * DAY + DAY / 2
        fun bring(import: String, milliseconds: Long, time: Long) {
            app.take(listOf(Event(time, Fact.Import(import, today), device = "a")), course = null)
            val fact = answer("p1", today - 5, INCORRECT).copy(milliseconds = milliseconds)
            app.take(listOf(Event(moment, fact, origin = listOf(import))))
        }
        fun counted() = app.calendar.state("p1")?.run { successes to failures }
        bring("x", 900, today * DAY)
        app.record(Fact.Amendment("p1", AnswerReference(moment), CORRECT, "learner"), today * DAY + 1)
        assertEquals(1 to 0, counted())
        app.take(listOf(app.history.undoImport("x", today * DAY + 2, "a")), course = null)
        assertNull(counted())
        bring("y", 400, today * DAY + 3)
        assertEquals(0 to 1, counted())
        // The same file again, and it is the one that the learner amended.
        app.take(listOf(app.history.undoImport("y", today * DAY + 4, "a")), course = null)
        bring("z", 900, today * DAY + 5)
        assertEquals(1 to 0, counted())
    }

    /** It would wait for ever, and the learner would believe that it was done. */
    @Test
    fun whatTheCourseDoesNotHaveIsRefused() {
        val app = App(courseWith(exact))
        fun why(fact: Fact) =
            assertFailsWith<IllegalArgumentException>("$fact") { app.record(fact, today * DAY) }.message
        val expected = "This course has no item \"p1-1\". Is it of another course, or the identifier of an exercise?"
        for (fact in listOf(
            answer("p1-1", today), answer("p1-1", today).copy(counts = false), Fact.Introduction("p1-1", today),
            Fact.Exclusion("p1-1", true), Fact.Advance("p1-1", today), Fact.Reset(listOf("p1", "p1-1")),
        )) assertEquals(expected, why(fact))
        assertEquals(0, app.history.log("c").size)
        // What another device sends is kept, and waits. And what the syllabus does not know is not looked at.
        val theirs = Event(today * DAY, answer("p1-1", today), device = "b")
        app.take(listOf(theirs))
        val answered = AnswerReference(theirs.time, theirs.order, theirs.device)
        app.record(Fact.Amendment("p1-1", answered, EASY), today * DAY + 1)
        app.record(Fact.Void(VoidTarget.OneEvent(theirs.reference)), today * DAY + 2)
        app.record(Fact.Withdrawal("nothing"), today * DAY + 3)
        app.record(Fact.Reading("nothing", today), today * DAY + 4)
        // A syllabus that does not say which sections it has accepts any.
        app.record(Fact.Setting.targetRetention(0.8, "x"), today * DAY + 5)
        // That of a course does.
        val course = readCourse(
            """{"format": 1, "id": "c", "name": "C", "sections": [{"id": "s", "name": "S"},
                {"id": "t", "name": "T", "parent": "s"}], "items": [{"id": "p", "section": "t"}],
                "exercises": [{"id": "p-1", "item": "p", "type": "self-assessed", "level": "recall", "prompt": "?",
                "answer": "a"}]}""",
        ).course!!
        val own = App(course.syllabus())
        for (section in listOf("s", "t", null)) own.record(Fact.Setting.targetRetention(0.8, section), today * DAY)
        own.record(Fact.Reset(listOf("p")), today * DAY)
        assertEquals(
            "This course has no section \"x\"",
            assertFailsWith<IllegalArgumentException> {
                own.record(Fact.Setting.targetRetention(0.8, "x"), today * DAY)
            }.message,
        )
    }

    @Test
    fun whatIsDueIsWhatHasToBeAsked() {
        val items = listOf("a", "b", "c", "d", "e", "f").associateWith { SyllabusItem(isRetired = it == "d") }
        val rules = ScheduleRules(steps = listOf(3), afterLastStep = AfterLastStep.STOP, balanceWorkload = false)
        val app = App(SmallCourse(mapOf(null to rules), emptyMap(), items))
        for (item in listOf("a", "c", "d", "e")) app.answer(item, today)
        app.answer("b", today, INCORRECT)
        app.answer("a", today + 3)
        app.record(Fact.Exclusion("e", true), today * DAY + 9)
        app.record(Fact.Introduction("f", today + 3), (today + 3) * DAY + 9)
        fun due(day: Int) = app.calendar.dueOn(day).map { it.item }
        assertEquals(emptyList(), due(today))
        assertEquals(listOf("b"), due(today + 1))
        assertEquals(listOf("b", "c", "f"), due(today + 3), "Without the finished, the retired and the one set aside")
        assertTrue(app.calendar.state("d")!!.isRetired)
    }

    /** Nobody knows it in a fixed schedule, although the memory model could say something. */
    @Test
    fun aFixedScheduleHasNoProbabilityOfRecall() {
        val app = App(courseWith(exact.copy(steps = listOf(2, 10))))
        app.record(Fact.Introduction("p1", today), today * DAY)
        app.answer("p1", today + 1)
        assertNull(app.calendar.recallOn(today + 5, "p1"))
    }

    /** An app can tell a calendar twice about the same change, or about one that it was made with. */
    @Test
    fun takingInTheSameChangeAgainChangesNothing() {
        val app = started()
        val event = app.calendar.eventFor(answer("p3", today + 30), (today + 30) * DAY, "a")
        val change = app.history.add("c", listOf(event))
        val later = ReviewCalendar(app.history, "c", names.getValue("c"))
        assertEquals(1, app.calendar.update(change))
        val states = app.calendar.states().toSet()
        for (calendar in listOf(app.calendar, later)) {
            assertEquals(0, calendar.update(change))
            assertEquals(states, calendar.states().toSet())
        }
        // With every answer of the day, counting one twice would show.
        val every = App(courseWith(ScheduleRules(sameDayRepeat = SameDayRepeat.COUNT))).apply { answer("p3", today) }
        val courses = mapOf("c" to courseWith(ScheduleRules(sameDayRepeat = SameDayRepeat.COUNT)))
        val saved = openSnapshot(writeSnapshot(listOf(every.calendar), "m"), "s", courses)!!
        val quick = saved.calendars.getValue("c")
        val next = saved.history.add("c", listOf(quick.eventFor(answer("p3", today + 60), (today + 60) * DAY, "a")))
        assertEquals(listOf(1, 0), List(2) { quick.update(next) })
        assertEquals(2, quick.state("p3")!!.successes)
    }

    /** What is not an answer can also explain a date. */
    @Test
    fun theHistoryOfAnItemSaysWhatBroughtItCloser() {
        val app = App(courseWith(exact))
        app.answer("p1", today, EASY)
        app.record(Fact.Advance("p1", today + 1), today * DAY + 1)
        app.record(Fact.Exclusion("p1", true), today * DAY + 2)
        val (_, advance, exclusion) = app.calendar.historyOf("p1")
        assertEquals(Effect.CHANGED to Effect.CHANGED, advance.effect to exclusion.effect)
        assertTrue(advance.event.fact is Fact.Advance && exclusion.event.fact is Fact.Exclusion)
    }

    @Test
    fun aReadingKnowsTheResetsOfItsItems() {
        val course = readCourse(
            """{"format": 1, "id": "c", "name": "C", "readings": [{"id": "r", "title": "R",
            "passages": [{"id": "1", "text": "One."}]}], "items": [{"id": "p", "reading": "r"}, {"id": "q"}],
            "exercises": [{"id": "e", "item": "p", "type": "self-assessed", "level": "recall", "prompt": "?",
            "answer": "!"}]}""",
        ).course!!
        val app = App(course.syllabus())
        app.record(Fact.Reset(listOf("p")), 5)
        app.record(Fact.Reset(listOf("q")), 9)
        assertEquals(5, (app.record(Fact.Reading("r", 0), 20).fact as Fact.Reading).knownReset)
        assertNull((app.record(Fact.Reading("another", 0), 21).fact as Fact.Reading).knownReset)
    }

    /** With everything else equal, reviews do not pile up on a day. */
    @Test
    fun reviewsAreSpreadOverSimilarDays() {
        val app = App(courseWith(ScheduleRules(), items = 60))
        // The best interval is of 16 days, and from 14 to 18 serve almost as well.
        val answers = (0 until 60).map { app.answer("p$it", today, EASY, it.toLong()) }
        val ideal = answers.first().due!!
        assertEquals(today + 16, ideal)
        val days = answers.groupingBy { it.due!! }.eachCount()
        assertEquals((today + 14..today + 18).associateWith { 12 }, days)
        for (one in answers) assertEquals(if (one.due == ideal) null else ideal, one.unbalancedDue)
        for ((n, one) in answers.withIndex()) assertEquals(one.due, app.due("p$n"))
        val exactly = App(courseWith(exact, items = 60))
        repeat(60) { assertEquals(ideal, exactly.answer("p$it", today, EASY, it.toLong()).due) }
    }

    /** The first answer to anything leaves it with this stability. */
    private class Lasting(private val stability: Double) : MemoryModel by Fsrs6() {
        override fun first(rating: Rating) = MemoryState(stability, 5.0)
    }

    /** The first and the last interval that can be chosen for the next answer, whatever the reviews of each day. */
    private fun App.margin(result: AnswerResult = CORRECT, item: String = "p1"): IntRange {
        fun chosen(better: (Int) -> Double): Int {
            // Not the one of the app, which would also record it.
            val answer = this@ReviewCalendarTest.answer(item, today, result)
            val event = calendar.eventFor(answer, today * DAY, "a", workload = { better(it) })
            return (event.fact as Fact.Answer).due!! - today
        }
        return chosen { it.toDouble() }..chosen { 1e9 - it }
    }

    private fun marginWith(stability: Double, rules: ScheduleRules, result: AnswerResult = CORRECT) =
        App(courseWith(rules), model = Lasting(stability)).margin(result)

    /**
     * A day serves almost as well as the best one if the item would be recalled almost the same. The days of the cases
     * were looked for one by one, with the published formulas.
     */
    @Test
    fun theDaysThatCanBeChosenAreThoseOfTheCases() = runCases("margins.json") { case ->
        fun number(name: String) = case.getValue(name).asNumber
        val rules = ScheduleRules(targetRetention = number("target"), maxIntervalDays = number("longest").toInt())
        val margin = marginWith(number("stability"), rules)
        assertEquals(number("first").toInt()..number("last").toInt(), margin)
        assertTrue(number("best").toInt() in margin)
    }

    /** What was not known comes back the next day, although tomorrow and the day after would be nearly the same. */
    @Test
    fun whatComesBackTheNextDayIsNotMoved() {
        val rules = ScheduleRules(retryPartialNextDay = true)
        for (result in listOf(INCORRECT, AnswerResult.PARTIAL)) assertEquals(1..1, marginWith(300.0, rules, result))
        assertEquals(1..1, marginWith(300.0, ScheduleRules(), INCORRECT))
        assertEquals(marginWith(300.0, rules), marginWith(300.0, ScheduleRules(), AnswerResult.PARTIAL))
    }

    /** In a fixed schedule no model says what would be recalled. The longer steps can move by a tenth part. */
    @Test
    fun aLongFixedStepCanMoveABit() {
        val margins = listOf(1, 9, 10, 19, 20, 45, 100).map { marginWith(300.0, ScheduleRules(steps = listOf(it))) }
        assertEquals(listOf(1..1, 9..9, 9..11, 18..20, 18..22, 41..49, 90..110), margins)
    }

    /** With a memory that lasts three times as much, the days are those of a stability three times as long. */
    @Test
    fun theDaysThatCanBeChosenDependOnThePersonalFactor() {
        val app = App(courseWith(items = 100), model = Lasting(10.0))
        app.take((0 until 60).map {
            Event(5, Fact.PriorAnswer("p$it", 1, CORRECT, predictedRecall = 0.5))
        })
        assertEquals(3.0, app.calendar.personalFactorOf(null))
        assertEquals(marginWith(30.0, ScheduleRules()), app.margin(item = "p99"))
    }

    /** An interval can be of thousands of days, and the model is not asked about each one. */
    @Test
    fun theMarginOfALongIntervalIsFoundInAFewSteps() {
        val course = courseWith(ScheduleRules(maxIntervalDays = Int.MAX_VALUE, personalize = false))
        val exactly = App(course, model = Lasting(300_000.0)).margin()
        assertTrue(exactly.first < 500_000 && exactly.last > 650_000, "$exactly")
        // It is not where it should be, sooner or later, and then it is looked for by halves.
        for (times in listOf(1.0, 3.0)) {
            var asked = 0
            val model = object : MemoryModel by Lasting(300_000.0) {
                override fun recall(stability: Double, days: Int): Double {
                    asked++
                    return Fsrs6().recall(stability, days)
                }

                override fun timesUntil(recall: Double) = times
            }
            assertEquals(exactly, App(course, model = model).margin())
            assertTrue(asked < 200, "It was asked $asked times")
        }
    }

    @Test
    fun aDayOffIsUsedOnlyIfThereIsNoOther() {
        // The best interval is of 8 days, and 7 and 9 serve almost as well.
        val app = App(courseWith(ScheduleRules()), model = Lasting(4.2))
        fun chosen(workload: Workload): Int {
            val event = app.calendar.eventFor(answer("p1", today), today * DAY, "a", workload = workload)
            return (event.fact as Fact.Answer).due!! - today
        }
        val off = Double.POSITIVE_INFINITY
        assertEquals(8, chosen { 5.0 })
        assertEquals(9, chosen { if (it == today + 9) 1000.0 else off })
        assertEquals(8, chosen { off })
        assertEquals(7, chosen { if (it == today + 8) off else 0.0 })
        // No day can be less busy than an empty one.
        assertFailsWith<IllegalArgumentException> { chosen { -1.0 } }
    }

    /** What keeps failing does not come back after its limit, so a later day has the load of that of the limit. */
    @Test
    fun aDayBeyondTheLimitHasTheLoadOfTheLimit() {
        val model = object : MemoryModel by Lasting(4.2) {
            override fun next(before: MemoryState, days: Int, rating: Rating) = before
        }
        val app = App(courseWith(ScheduleRules(struggling = Struggling(1, 8))), model = model)
        app.answer("p1", today, INCORRECT)
        val day = today + 1
        // The best interval is of 8 days, which is the limit, and 7 and 9 serve almost as well.
        val event = app.calendar.eventFor(answer("p1", day), day * DAY, "a", workload = {
            when (it) {
                day + 8 -> Double.POSITIVE_INFINITY
                day + 9 -> 0.0
                else -> 5.0
            }
        })
        assertEquals(day + 7, (event.fact as Fact.Answer).due)
    }

    @Test
    fun aWorkloadHasToBeANumber() {
        val app = App(courseWith(ScheduleRules()), model = Lasting(4.2))
        assertFailsWith<IllegalArgumentException> { app.record(answer("p1", today), today * DAY) { Double.NaN } }
    }

    /** By default the reviews of the course are counted, for the minutes that the learner has on each day. */
    @Test
    fun aDayWithFewerMinutesGetsFewerReviews() {
        // The day 20,007 is a Friday.
        fun reviews(minutes: List<Int>?): List<Int> {
            val app = App(courseWith(ScheduleRules(), items = 90), model = Lasting(4.2))
            if (minutes != null) {
                app.take(listOf(Event(1, Fact.Setting.dailyMinutes(minutes), device = "a")), course = null)
            }
            val due = (0 until 90).map { app.answer("p$it", today, CORRECT, it.toLong()).due!! - today }
            return (7..9).map { day -> due.count { it == day } }
        }
        assertEquals(listOf(30, 30, 30), reviews(null))
        assertEquals(listOf(30, 30, 30), reviews(List(7) { 10 }))
        // From Monday to Sunday. Friday, Saturday and Sunday are the ones that can be chosen.
        assertEquals(listOf(0, 45, 45), reviews(listOf(30, 30, 30, 30, 0, 30, 30)))
        assertEquals(listOf(18, 36, 36), reviews(listOf(0, 0, 0, 0, 30, 60, 60)))
        assertEquals(listOf(30, 30, 30), reviews(List(7) { 0 }))
    }

    /** What is not asked takes no time. */
    @Test
    fun onlyWhatIsAskedCounts() {
        fun chosenAfter(retired: Boolean, prepare: App.() -> Unit): Int {
            val items = listOf("p0", "p1").associateWith { SyllabusItem(isRetired = retired && it == "p1") }
            val app = App(SmallCourse(mapOf(null to ScheduleRules()), emptyMap(), items), model = Lasting(4.2))
            app.answer("p1", today)
            app.prepare()
            return app.answer("p0", today).due!! - today
        }
        assertEquals(7, chosenAfter(retired = false) {})
        assertEquals(8, chosenAfter(retired = true) {})
        assertEquals(8, chosenAfter(retired = false) { record(Fact.Exclusion("p1", true), today * DAY + 1) })
    }

    /** The review that an answer replaces does not make its day busier. */
    @Test
    fun theReviewThatIsReplacedDoesNotCount() {
        val model = object : MemoryModel by Lasting(4.2) {
            override fun next(before: MemoryState, days: Int, rating: Rating) = before
        }
        val app = App(courseWith(ScheduleRules(sameDayRepeat = SameDayRepeat.COUNT)), model = model)
        repeat(3) { assertEquals(today + 8, app.answer("p1", today, time = it.toLong()).due) }
    }

    /** A learner who recalls more, or less, than what the model expects. Each section has its own factor. */
    @Test
    fun thePersonalFactorComesFromTheAnswersOfTheSection() {
        val rules = ScheduleRules(balanceWorkload = false)
        val course = SmallCourse(
            mapOf(null to rules, "never" to rules.copy(personalize = false)), emptyMap(),
            (0 until 180).associate { "p$it" to SyllabusItem(listOf("well", "badly", "never")[it % 3]) },
        )
        val app = App(course)
        fun result(n: Int, round: Int) = if (n % 3 != 1 || (n + round) % 5 < 2) CORRECT else INCORRECT
        repeat(60 * 3) { app.answer("p$it", today, time = it.toLong()) }
        assertEquals(1.0, app.calendar.personalFactorOf("well"))
        for (n in 0 until 49 * 3) app.answer("p$n", today + 20, result(n, 0), n.toLong())
        assertEquals(1.0, app.calendar.personalFactorOf("well"), "With 49 answers")
        for (n in 49 * 3 until 180) app.answer("p$n", today + 20, result(n, 0), n.toLong())
        val well = app.calendar.personalFactorOf("well")
        val badly = app.calendar.personalFactorOf("badly")
        assertTrue(well > 1.5 && badly < 0.8, "$well and $badly")
        assertEquals(1.0, app.calendar.personalFactorOf("never"))
        assertEquals(1.0, app.calendar.personalFactorOf(null))
        val with = app.answer("p0", today + 60)
        assertEquals(well, with.personalFactor)
        val state = app.calendar.state("p0")!!
        val days = Fsrs6().interval(state.memory!!.stability * well, 0.85, 36_500)
        assertEquals(today + 60 + days, with.due)
        assertEquals(Fsrs6().interval(state.memory.stability * well, 0.9, 36_500), state.memorySpan)
        assertEquals(Fsrs6().recall(state.memory.stability * well, 10), app.calendar.recallOn(today + 70, "p0"))
        assertEquals(1.0, app.calendar.recallOn(today + 60, "p0"))
        assertEquals(1.0, app.calendar.recallOn(today, "p0"), "Before its last answer")
        assertNull(app.calendar.recallOn(today, "unknown"))
    }

    /** With a clock that was behind, the days are counted from the last real one, as for an answer. */
    @Test
    fun theRecallAfterAClockThatWasBehind() {
        val app = App(courseWith(exact))
        app.answer("p1", today)
        app.answer("p1", today - 60)
        val stability = app.calendar.state("p1")!!.memory!!.stability
        assertEquals(1.0, app.calendar.recallOn(today, "p1"))
        assertEquals(Fsrs6().recall(stability, 10), app.calendar.recallOn(today + 10, "p1"))
        assertEquals(Fsrs6().recall(stability, 10), app.calendar.recallOn(today - 50, "p1"), "Still behind")
    }

    /** With help, by choice, on the same day or without counting, it does not say what would have been recalled. */
    @Test
    fun onlyFairAnswersInformThePersonalFactor() {
        fun factorWith(change: (Fact.Answer) -> Fact.Answer): Double {
            val app = App(courseWith(ScheduleRules(balanceWorkload = false), items = 60))
            repeat(60) { app.answer("p$it", today, time = it.toLong()) }
            repeat(60) { n -> change(answer("p$n", today + 30)).let { app.record(it, it.day * DAY + 100 + n) } }
            return app.calendar.personalFactorOf(null)
        }
        assertTrue(factorWith { it } > 1.5)
        assertEquals(1.0, factorWith { it.copy(hints = 1) })
        assertEquals(1.0, factorWith { it.copy(lookedAtText = true) })
        assertEquals(1.0, factorWith { it.copy(session = SessionKind.OPTIONAL_PRACTICE) })
        assertEquals(1.0, factorWith { it.copy(day = today) })
        assertEquals(1.0, factorWith { it.copy(isRepeat = true) })
        assertEquals(1.0, factorWith { it.copy(counts = false) })
    }

    /** Only the last two hundred answers are looked at, whatever the order in which they arrive. */
    @Test
    fun onlyTheLastAnswersInformThePersonalFactor() {
        fun prior(n: Int, isRecalled: Boolean) = Event(
            n * 1000L,
            Fact.PriorAnswer("p${n % 40}", 1, if (isRecalled) CORRECT else INCORRECT, predictedRecall = 0.9),
        )
        val old = (1..100).map { prior(it, isRecalled = false) }
        val last = (101..300).map { prior(it, isRecalled = it % 20 != 0) }
        fun factorOf(events: List<Event>) = App(courseWith()).apply { take(events) }.calendar.personalFactorOf(null)
        assertEquals(factorOf(last), factorOf(old + last))
        assertNotEquals(factorOf(last), factorOf(old + last.drop(50)))
        // One by one, while the factor is asked for, and from the last to the first.
        val app = App(courseWith())
        for (event in (old + last).reversed()) {
            app.calendar.personalFactorOf(null)
            app.take(listOf(event))
        }
        assertEquals(factorOf(last), app.calendar.personalFactorOf(null))
    }

    /** One by one, or all at once, and also with some that arrive late or share their place with others. */
    @Test
    fun theLastAnswersAreAlwaysTheSame() {
        val rules = ScheduleRules(balanceWorkload = false, sameDayRepeat = SameDayRepeat.COUNT)
        val course = courseWith(rules, items = 70)
        val app = App(course)
        fun check(what: String) {
            val history = History("s").apply { add("c", app.history.log("c").events) }
            val expected = ReviewCalendar(history, "c", course).personalFactorOf(null)
            assertEquals(expected, app.calendar.personalFactorOf(null), what)
        }
        for (round in 0 until 5) repeat(60) { n ->
            val result = if ((n * 7 + round * 3) % 11 < 2 + round) INCORRECT else CORRECT
            app.answer("p$n", today + 9 * round, result, n.toLong())
            if (n % 20 == 0) check("Round $round, answer $n")
        }
        // They are older than the last two hundred, and then younger than all of them.
        for ((n, day) in listOf(-50, 1, 2, 90, 100).withIndex()) {
            val late = (60 until 70).map {
                Event((today + day) * DAY + it, answer("p$it", today + day, INCORRECT), device = "b")
            }
            app.calendar.personalFactorOf(null)
            app.take(late)
            check("Arrival $n")
        }
        val simultaneous = (0 until 300).map { n ->
            val result = if (n % 6 == 0) INCORRECT else CORRECT
            val prior = Fact.PriorAnswer("p${n % 70}", 1, result, predictedRecall = 0.7 + n / 1500.0)
            Event((today + 200) * DAY + n / 150, prior, device = "d$n")
        }
        for (part in simultaneous.shuffled(Random(5)).chunked(20)) {
            app.calendar.personalFactorOf(null)
            app.take(part)
            check("Simultaneous")
        }
    }

    /** If the last ones are already known, something older does not take the place of any. */
    @Test
    fun whatArrivesLateDoesNotPushOutTheLastAnswers() {
        fun prior(time: Int, item: String, result: AnswerResult) =
            Event(time.toLong(), Fact.PriorAnswer(item, 1, result, predictedRecall = 0.6))
        val app = App(courseWith(items = 240))
        app.take((0 until 200).map { prior(1000 + it, "p${it % 40}", CORRECT) })
        assertEquals(3.0, app.calendar.personalFactorOf(null))
        for (n in 0 until 200) app.take(listOf(prior(100 + n, "p${40 + n}", INCORRECT)))
        assertEquals(3.0, app.calendar.personalFactorOf(null))
    }

    /** If more than two hundred share their place, every device leaves out the same ones, and never looks at more. */
    @Test
    fun neverMoreThanTwoHundredAnswersAreLookedAt() {
        fun factorOf(numbers: IntRange) = App(courseWith(items = 250)).apply {
            take(numbers.map { n ->
                Event(5, Fact.PriorAnswer("p$n", 1, if (n < 50) INCORRECT else CORRECT, predictedRecall = 0.9))
            })
        }.calendar.personalFactorOf(null)
        // What was not recalled goes first.
        assertEquals(factorOf(50 until 250), factorOf(0 until 250))
        assertNotEquals(factorOf(50 until 250), factorOf(1 until 200))
    }

    /** What is repeated is one of the last answers, although it says nothing. */
    @Test
    fun aRepetitionTakesThePlaceOfAnOlderAnswer() {
        val app = App(courseWith(items = 60))
        app.take((0 until 200).map { n ->
            val result = if (n % 2 == 0) CORRECT else INCORRECT
            Event(n.toLong(), Fact.PriorAnswer("p${n % 60}", 1, result, predictedRecall = 0.9))
        })
        assertEquals(0.5, app.calendar.personalFactorOf(null))
        repeat(150) { app.record(answer("p1", today, INCORRECT).copy(isRepeat = true), today * DAY + it) }
        assertEquals(0.5, app.calendar.personalFactorOf(null), "Fifty are left")
        app.record(answer("p1", today, INCORRECT).copy(isRepeat = true), today * DAY + 200)
        assertEquals(1.0, app.calendar.personalFactorOf(null), "Forty-nine are left")
    }

    @Test
    fun theFactorHasLimitsAndIgnoresWhatWasCertain() {
        fun factorOf(result: AnswerResult, recall: Double) = App(courseWith(items = 60)).apply {
            take((0 until 60).map { Event(5, Fact.PriorAnswer("p$it", 1, result, predictedRecall = recall)) })
        }.calendar.personalFactorOf(null)
        assertEquals(3.0, factorOf(CORRECT, 0.5))
        assertEquals(0.5, factorOf(INCORRECT, 0.5))
        assertEquals(1.0, factorOf(INCORRECT, 0.9995))
        assertEquals(1.0, factorOf(CORRECT, 0.0005))
    }

    /** What was recorded before starting over no longer says how well the learner recalls. */
    @Test
    fun startingOverAlsoErasesWhatInformsTheFactor() {
        val app = App(courseWith(items = 60))
        app.take((0 until 60).map { Event(5, Fact.PriorAnswer("p$it", 1, INCORRECT, predictedRecall = 0.9)) })
        assertEquals(0.5, app.calendar.personalFactorOf(null))
        app.record(Fact.Reset((0 until 60).map { "p$it" }), 9)
        assertEquals(1.0, app.calendar.personalFactorOf(null))
    }

    /** A prior answer says nothing if the log has the answer itself. */
    @Test
    fun aPriorAnswerThatIsInTheLogIsNotCountedTwice() {
        val app = App(courseWith(items = 60))
        val answers = (0 until 60).flatMap { n ->
            val result = if (n % 5 == 0) INCORRECT else CORRECT
            listOf(answer("p$n", today) to n.toLong(), answer("p$n", today + 9, result) to 9 * DAY + n)
        }
        for ((fact, time) in answers.sortedBy { it.second }) app.record(fact, today * DAY + time)
        val factor = app.calendar.personalFactorOf(null)
        assertTrue(factor in 0.51..2.99 && factor != 1.0, "$factor")
        val repeated = answers.map { (fact, time) ->
            Event(today * DAY + time, Fact.PriorAnswer(fact.item, fact.day, CORRECT, predictedRecall = 0.7))
        }
        app.take(repeated)
        assertEquals(factor, app.calendar.personalFactorOf(null))
        app.take(repeated.map { it.copy(time = it.time + 1, order = it.order + 1) })
        assertNotEquals(factor, app.calendar.personalFactorOf(null))
    }

    /**
     * A study brought from another program: for each item there is something that is already in its baseline, and then
     * what the log has with the same time, which [logged] makes of the answer. Gives the personal factor.
     */
    private fun factorWithPrior(
        item: (Int) -> String = { "p$it" },
        later: Long = 0,
        place: SyllabusItem = SyllabusItem(),
        logged: App.(Fact.Answer, Long) -> Unit,
    ): Double {
        val app = App(courseWith(items = 120, place = place))
        val time = today * DAY
        app.take((0 until 60).map {
            val result = if (it % 2 == 0) INCORRECT else CORRECT
            Event(time + it, Fact.PriorAnswer("p$it", today, result, predictedRecall = 0.9))
        })
        for (n in 0 until 60) app.logged(answer(item(n), today), time + n + later)
        return app.calendar.personalFactorOf(null)
    }

    private fun App.amend(answer: Event, result: AnswerResult): Event {
        val reference = AnswerReference(answer.time, answer.order, answer.device)
        val fact = Fact.Amendment((answer.fact as Fact.Answer).item, reference, result)
        return record(fact, answer.time + 100)
    }

    /** The answers of these tests are the first of their item, so only the prior ones say something of the factor. */
    @Test
    fun onlyAnAnswerThatCountsTakesThePlaceOfAPriorOne() {
        val alone = factorWithPrior { _, _ -> }
        val hidden = factorWithPrior { fact, time -> record(fact, time) }
        assertTrue(alone < 0.9, "$alone")
        assertEquals(1.0, hidden)
        val counting = listOf<(Fact.Answer) -> Fact.Answer>(
            { it.copy(hints = 1) }, { it.copy(isBlank = true, result = INCORRECT) }, { it.copy(isDoubtful = true) },
            { it.copy(session = SessionKind.OPTIONAL_PRACTICE) },
        )
        for (change in counting) assertEquals(hidden, factorWithPrior { fact, time -> record(change(fact), time) })
        val notCounting = listOf<(Fact.Answer) -> Fact.Answer>(
            { it.copy(counts = false) }, { it.copy(isRepeat = true) }, { it.copy(result = NOT_ASKED) },
        )
        for (change in notCounting) assertEquals(alone, factorWithPrior { fact, time -> record(change(fact), time) })
        // The second one of a day counts too.
        assertEquals(hidden, factorWithPrior { fact, time ->
            record(fact, time - 1)
            record(fact, time)
        })
        // And one of two with the same time is enough.
        assertEquals(hidden, factorWithPrior { fact, time ->
            record(fact.copy(counts = false), time)
            take(listOf(Event(time, fact, device = "b")))
        })
        // With another time, or about another item, it says nothing of the prior one.
        assertEquals(alone, factorWithPrior(later = 1_000) { fact, time -> record(fact, time) })
        assertEquals(alone, factorWithPrior(item = { "p${it + 60}" }) { fact, time -> record(fact, time) })
    }

    @Test
    fun anAmendmentSaysWhetherAnAnswerTakesThePlaceOfAPriorOne() {
        val alone = factorWithPrior { _, _ -> }
        fun amended(first: AnswerResult, vararg then: AnswerResult) = factorWithPrior { fact, time ->
            val answered = record(fact.copy(result = first), time)
            for (result in then) amend(answered, result)
        }
        assertEquals(alone, amended(INCORRECT, NOT_ASKED))
        assertEquals(1.0, amended(NOT_ASKED, CORRECT))
        // The last one holds, unless it was undone.
        assertEquals(1.0, amended(INCORRECT, NOT_ASKED, CORRECT))
        fun undone(first: AnswerResult, then: AnswerResult) = factorWithPrior { fact, time ->
            val answered = record(fact.copy(result = first), time)
            record(Fact.Void(VoidTarget.OneEvent(amend(answered, then).reference)), time + 200)
        }
        assertEquals(1.0, undone(INCORRECT, NOT_ASKED))
        assertEquals(alone, undone(NOT_ASKED, CORRECT))
    }

    /** What does not count for another reason hides nothing either. */
    @Test
    fun whatDoesNotCountForAnyOtherReasonDoesNotTakeThePlaceOfAPriorAnswer() {
        val alone = factorWithPrior { _, _ -> }
        val withdrawn = factorWithPrior { fact, time ->
            record(fact, time)
            record(Fact.Withdrawal(fact.exercise), time + 100)
        }
        // The answers do not say any version of the course, so theirs is an earlier one.
        val revised = factorWithPrior(place = SyllabusItem(validSince = "2027-01-02")) { fact, time ->
            record(fact, time)
        }
        // The prior answer sorts after starting over, and the answer before.
        val startedOver = factorWithPrior { fact, time ->
            // The same prior answer as before, saved again where starting over does not reach.
            val result = if (fact.item.drop(1).toInt() % 2 == 0) INCORRECT else CORRECT
            val prior = Fact.PriorAnswer(fact.item, today, result, predictedRecall = 0.9)
            take(listOf(
                Event(time, fact, device = "b"),
                Event(time + DAY / 2, Fact.Reset(listOf(fact.item)), device = "b"),
                Event(time, prior, order = time + DAY, device = "c"),
            ))
        }
        val inTheBaseline = factorWithPrior { fact, time ->
            val known = record(fact, time).order
            val baseline = Fact.Baseline(fact.item, today, known, today + 9, stability = 9.0, difficulty = 5.0)
            take(listOf(Event(known + 1, baseline)))
        }
        assertEquals(List(4) { alone }, listOf(withdrawn, revised, startedOver, inTheBaseline))
    }

    @Test
    fun aPriorAnswerNeverMovesItsItem() {
        val app = App(courseWith())
        val time = today * DAY
        val changes = listOf<(Fact.Answer) -> Fact.Answer>(
            { it }, { it.copy(counts = false) }, { it.copy(isRepeat = true) }, { it.copy(result = NOT_ASKED) },
        )
        changes.forEachIndexed { n, change -> app.record(change(answer("p$n", today)), time + n) }
        fun known() = app.calendar.states().map { listOf(it.item, it.due, it.memory, it.failures) }
        val before = known()
        app.take(changes.indices.map {
            Event(time + it, Fact.PriorAnswer("p$it", today, INCORRECT, predictedRecall = 0.9), device = "b")
        })
        assertEquals(before, known())
    }

    @Test
    fun aSnapshotGivesTheSameWithAPriorAnswerAndItsAmendment() {
        val course = courseWith(items = 60)
        val app = App(course)
        val time = today * DAY
        app.take((0 until 60).map {
            Event(time + it, Fact.PriorAnswer("p$it", today, INCORRECT, predictedRecall = 0.9))
        })
        val answers = (0 until 60).map { app.record(answer("p$it", today), time + it) }
        val text = writeSnapshot(listOf(app.calendar), "m")
        val courses = mapOf("c" to course)
        val saved = openSnapshot(text, "s", courses)!!.calendars.getValue("c")
        assertEquals(1.0, saved.personalFactorOf(null))
        val amendments = answers.map { app.amend(it, NOT_ASKED) }
        assertFailsWith<WholeHistoryNeededException> { saved.history.add("c", amendments) }
        val whole = App(course).apply { take(app.history.log("c").events) }.calendar
        assertTrue(app.calendar.personalFactorOf(null) < 0.9)
        assertEquals(whole.personalFactorOf(null), app.calendar.personalFactorOf(null))
        val again = openSnapshot(writeSnapshot(listOf(app.calendar), "m"), "s", courses)!!.calendars.getValue("c")
        assertEquals(whole.personalFactorOf(null), again.personalFactorOf(null))
        val next = answer("p1", today + 9)
        val dates = listOf(whole, app.calendar, again).map {
            (it.eventFor(next, time + 9 * DAY, "a").fact as Fact.Answer).due
        }
        assertEquals(List(3) { dates[0] }, dates)
    }

    @Test
    fun theLevelFollowsTheMemorySpan() {
        val levels = listOf(1, 10, 11, 40, 41, 400).map { days ->
            listOf(false, true).map { levelFor(isAnswered = true, days, isFailing = it) }
        }
        val (recognize, complete, recall, apply) = Level.entries
        assertEquals(
            listOf(
                listOf(complete, recognize), listOf(complete, recognize), listOf(recall, complete),
                listOf(recall, complete), listOf(apply, recall), listOf(apply, recall),
            ),
            levels,
        )
        assertEquals(recognize, levelFor(isAnswered = false, 0, isFailing = false))
    }

    @Test
    fun masteryBeginsAtSixteenDays() {
        fun isMastered(steps: List<Int>) = App(courseWith(exact.copy(steps = steps)))
            .apply { answer("p1", today) }.calendar.state("p1")!!.isMastered
        assertFalse(isMastered(listOf(15)))
        assertTrue(isMastered(listOf(16)))
    }

    /** No date goes beyond the last day that the format can write. */
    @Test
    fun aDateNeverGoesBeyondTheLastDay() {
        val app = App(courseWith(exact))
        val last = 100_000_000
        val saved = app.record(answer("p1", last - 3, EASY), (last - 3) * DAY).fact as Fact.Answer
        assertEquals(last, saved.due)
        app.record(answer("p2", last, INCORRECT), last * DAY)
        assertEquals(last, app.due("p2"))
        // From the first days, with a step that no date can have.
        val fixed = App(courseWith(exact.copy(steps = listOf(2_000_000_000))))
        assertEquals(last, fixed.answer("p1", 0).due)
    }

    /** What `recallOn` said the day before, with the factor that the last date had, and not that of the answer. */
    @Test
    fun whatWasExpectedIsWhatTheEngineSaidBefore() {
        val course = courseWith(exact)
        val app = App(course)
        val day = today + 9
        fun give(day: Int, factor: Double) =
            app.take(listOf(Event(day * DAY, answer("p1", day).copy(personalFactor = factor), device = "b")))
        give(today, 2.0)
        val said = app.calendar.recallOn(day, "p1")
        give(day, 0.5)
        val one = app.calendar.predictions().single()
        val stability = Fsrs6().first(Rating.GOOD).stability
        assertEquals(said, one.expected)
        assertEquals(Fsrs6().recall(stability * 2, 9), one.expected)
        assertEquals(Fsrs6().recall(stability, 9), one.withoutFactor)
        assertEquals((day * DAY).toDouble(), one.place)
        // Without the history, it would seem that there are no answers.
        val text = writeSnapshot(listOf(app.calendar), "m")
        val saved = assertNotNull(openSnapshot(text, "s", mapOf("c" to course)))
        assertFailsWith<WholeHistoryNeededException> { saved.calendars.getValue("c").predictions() }
    }

    // What merging must satisfy, one by one.

    /** Two devices with the same past, each with what it did on its own. */
    private fun twoDevices(rules: ScheduleRules, seed: Int): Triple<Random, App, App> {
        val random = Random(seed)
        val course = courseWith(rules)
        val one = App(course, "a")
        repeat(80) { one.answer("p${random.nextInt(40)}", today + it / 8, one(random), it.toLong()) }
        val other = App(course, "b")
        other.take(one.history.log("c").events)
        return Triple(random, one, other)
    }

    private fun one(random: Random) = listOf(CORRECT, CORRECT, EASY, INCORRECT, AnswerResult.PARTIAL).random(random)

    private fun App.dates() = (0 until 40).associate { "p$it" to calendar.state("p$it") }

    /** 1. With the same events, every device computes the same. Here, in three devices that merge in another order. */
    @Test
    fun withTheSameEventsEveryDeviceComputesTheSame() = repeat(20) { seed ->
        val study = RandomStudy(1000 + seed, restarts = false)
        val files = study.devices.map { it.file() }
        val results = study.devices.mapIndexed { n, device ->
            for (file in files.drop(n) + files.take(n)) device.receive(file)
            study.courses.map { (name, course) -> describe(device.calendars.getValue(name), course) }
        }
        assertEquals(1, results.toSet().size, "With seed $seed")
    }

    /** 2. No device forgets an event that it knew, and merging twice changes nothing. */
    @Test
    fun mergingForgetsNothingAndDoingItTwiceChangesNothing() = repeat(20) { seed ->
        val (random, one, other) = twoDevices(ScheduleRules(), seed)
        repeat(30) { other.answer("p${random.nextInt(40)}", today + 12, one(random), it.toLong()) }
        repeat(30) { one.answer("p${random.nextInt(40)}", today + 11, one(random), it.toLong()) }
        val known = one.history.log("c").events
        val arrived = other.history.log("c").events
        val change = one.history.add("c", arrived)
        assertEquals(30, change.added)
        assertTrue(one.calendar.update(change) > 0)
        assertEquals((known + arrived).toSet(), one.history.log("c").events.toSet())
        val before = one.dates()
        val again = one.history.add("c", arrived)
        assertEquals(0, again.added)
        assertEquals(0, one.calendar.update(again))
        assertEquals(before, one.dates())
    }

    /** 3. When only answers are exchanged, only the items answered on more than one device change their dates. */
    @Test
    fun onlyWhatWasAnsweredOnBothSidesChangesItsDate() = repeat(20) { seed ->
        val (random, one, other) = twoDevices(ScheduleRules(), seed)
        val here = (0 until 25).toList().shuffled(random).take(12)
        val there = (15 until 40).toList().shuffled(random).take(12)
        for (n in here) one.answer("p$n", today + 11 + random.nextInt(3), one(random), n.toLong())
        for (n in there) other.answer("p$n", today + 11 + random.nextInt(3), one(random), n.toLong())
        val (ofOne, ofOther) = one.dates() to other.dates()
        val count = one.take(other.history.log("c").events)
        var changed = 0
        for (n in 0 until 40) {
            val now = one.due("p$n")
            if (n !in there) assertEquals(ofOne["p$n"]?.due, now, "p$n was not answered there, with seed $seed")
            if (n in there && n !in here) {
                assertEquals(ofOther["p$n"]?.due, now, "p$n was not answered here, with seed $seed")
            }
            if ((ofOne["p$n"]?.due ?: NEVER) != (now ?: NEVER)) changed++
        }
        assertEquals(changed, count, "The number of dates that changed, with seed $seed")
    }

    /** 4. A clock that was once ahead moves no date except those of the items answered with it. */
    @Test
    fun aClockThatWasAheadMovesNoOtherDate() = repeat(20) { seed ->
        fun study(ahead: Int): Triple<Map<String, ItemState?>, Map<String, ItemState?>, Set<Int>> {
            val (random, one, other) = twoDevices(exact, seed)
            val wrong = (0 until 40).toList().shuffled(random).take(6).toSet()
            for (n in wrong) other.answer("p$n", today + 12 + ahead, one(random), n.toLong())
            for (round in 0 until 40) {
                val app = if (random.nextBoolean()) one else other
                app.answer("p${random.nextInt(40)}", today + 13 + round / 4, one(random), 100L + round)
                if (round == 20) one.take(other.history.log("c").events)
            }
            one.take(other.history.log("c").events)
            other.take(one.history.log("c").events)
            return Triple(one.dates(), other.dates(), wrong)
        }
        val (right, _, wrong) = study(ahead = 0)
        val (one, other, _) = study(ahead = 365)
        assertEquals(one, other)
        for (n in (0 until 40) - wrong) assertEquals(right["p$n"], one["p$n"], "p$n with seed $seed")
        // And they can be answered again without waiting for a year to go by.
        for (n in wrong) assertTrue(one.getValue("p$n") != null)
    }

    /** Undoing what was recorded with the wrong clock leaves no trace. */
    @Test
    fun aPeriodWithAWrongClockCanBeUndone() {
        val app = App(courseWith(exact))
        repeat(10) { app.answer("p$it", today, time = it.toLong()) }
        val before = app.dates()
        val ahead = (0 until 10).map { app.record(answer("p$it", today + 365), (today + 365) * DAY + it) }
        val (first, last) = ahead.first() to ahead.last()
        val range = VoidTarget.Range("a", first.order..last.order, first.time..last.time)
        val void = app.record(Fact.Void(range), (today + 1) * DAY)
        assertEquals(before, app.dates())
        val right = app.record(answer("p1", today + 1), (today + 1) * DAY)
        assertEquals(right.time, right.order)
        app.record(Fact.Void(VoidTarget.OneEvent(void.reference)), (today + 1) * DAY + 1)
        assertEquals(today + 365, app.calendar.state("p2")!!.lastDay)
    }

    // Snapshots.

    private val names = mapOf("c" to courseWith())

    private fun started() = App(names.getValue("c")).apply {
        repeat(60) { answer("p${it % 40}", today + it / 10, if (it % 7 == 0) INCORRECT else CORRECT, it.toLong()) }
        take(listOf(Event(1, Fact.Setting.dailyMinutes(List(7) { 10 }), device = "a")), course = null)
    }

    @Test
    fun aSnapshotOpensWithTheSame() {
        val app = started()
        val text = writeSnapshot(listOf(app.calendar), "sixty")
        val saved = assertNotNull(openSnapshot(text, "s", names))
        assertEquals("sixty", saved.mark)
        assertFalse(saved.history.isWhole)
        val quick = saved.calendars.getValue("c")
        assertEquals(app.calendar.states().toSet(), quick.states().toSet())
        assertEquals(app.history.log("c").size, saved.history.log("c").size)
        // Without the history, the same is decided, and it is written again the same.
        val fact = answer("p3", today + 30)
        val event = app.calendar.eventFor(fact, (today + 30) * DAY, "a")
        assertEquals(event, quick.eventFor(fact, (today + 30) * DAY, "a"))
        assertEquals(1, quick.update(saved.history.add("c", listOf(event))))
        app.take(listOf(event))
        assertEquals(app.calendar.states().toSet(), quick.states().toSet())
        val again = assertNotNull(openSnapshot(writeSnapshot(listOf(quick), "more"), "s", names))
        assertEquals(app.calendar.states().toSet(), again.calendars.getValue("c").states().toSet())
        assertEquals(app.history.log("c").size, again.history.log("c").size)
    }

    /** A snapshot has to keep that the step is still to be waited for. */
    @Test
    fun aSnapshotAfterAResultThatComesBackTheNextDay() {
        val rules = exact.copy(steps = listOf(30), afterLastStep = AfterLastStep.STOP, retryPartialNextDay = true)
        val once = courseWith(rules)
        for (result in listOf(INCORRECT, PARTIAL)) {
            val app = App(once)
            app.answer("p1", today, result)
            val saved = assertNotNull(openSnapshot(writeSnapshot(listOf(app.calendar), "m"), "s", mapOf("c" to once)))
            val quick = saved.calendars.getValue("c")
            assertEquals(app.calendar.states().toSet(), quick.states().toSet())
            fun answerBoth(day: Int) {
                val event = app.calendar.eventFor(answer("p1", day), day * DAY, "a")
                app.take(listOf(event))
                quick.update(saved.history.add("c", listOf(event)))
                assertEquals(app.calendar.states().toSet(), quick.states().toSet())
            }
            answerBoth(today + 1)
            assertEquals(today + 31, quick.state("p1")?.due, "$result")
            answerBoth(today + 31)
            assertEquals(NEVER, quick.state("p1")?.due, "$result")
        }
    }

    /** A snapshot that cannot be trusted is not used. */
    @Test
    fun aSnapshotThatDoesNotFitIsNotOpened() {
        val app = started()
        // Of an item that this course does not have yet, from a device with a newer one.
        app.take(listOf(app.history.log("c").eventFor(answer("later", today), today * DAY, "b")))
        val text = writeSnapshot(listOf(app.calendar), "m")
        fun opens(
            text: String,
            study: String = "s",
            course: Syllabus = names.getValue("c"),
            model: MemoryModel = Fsrs6(),
        ) = openSnapshot(text, study, mapOf("c" to course), model) != null
        assertTrue(opens(text))
        assertFalse(opens(""))
        assertFalse(opens("nothing"))
        assertFalse(opens(text.dropLast(1)))
        assertFalse(opens(text.replaceFirst("p3", "p4")))
        assertFalse(opens(text, study = "another"))
        assertFalse(opens(text, course = courseWith(ScheduleRules(maxIntervalDays = 20))))
        assertFalse(opens(text, course = courseWith(items = 39)), "Without an item that it has")
        assertFalse(opens(text, course = courseWith(place = SyllabusItem(isShownFirst = true))))
        assertFalse(opens(text, course = courseWith(place = SyllabusItem(validSince = "2"))))
        assertFalse(opens(text, course = courseWith(place = SyllabusItem(section = "s"))))
        val withMore = SmallCourse(
            mapOf(null to ScheduleRules()), emptyMap(), courseWith().items + ("later" to SyllabusItem()),
        )
        assertFalse(opens(text, course = withMore), "With an item that waited")
        assertFalse(opens(text, model = object : MemoryModel by Fsrs6() { override val name = "another" }))
        // Another version of the engine, with everything else in its place.
        fun forged(text: String) = text.substringBeforeLast('\n').let { "$it\n" }
            .let { body -> body + Checksum().also { it.addLine(body) } }
        assertTrue(opens(forged(text)))
        assertFalse(opens(forged(text.replaceFirst("\t$ENGINE_VERSION\t", "\t0.0\t"))))
        assertFalse(opens(forged(text.replaceFirst("\t$ENGINE_VERSION\t", "\t0.1\t"))), "From an earlier version")
        assertNull(openSnapshot(text, "s", emptyMap()))
    }

    /** With a course that has just been added there is nothing to look for. With one that was left out, there is. */
    @Test
    fun aCourseThatIsNotInTheSnapshot() {
        val history = History("s")
        val one = ReviewCalendar(history, "c", courseWith())
        val text = writeSnapshot(listOf(one), "m")
        val courses = names + ("d" to courseWith())
        val saved = assertNotNull(openSnapshot(text, "s", courses))
        val added = saved.calendars.getValue("d")
        added.update(saved.history.add("d", listOf(added.eventFor(answer("p1", today), today * DAY, "a"))))
        assertEquals(1, added.states().size)
        val change = history.add("d", listOf(Event(5, answer("p1", today), device = "a")))
        one.update(change)
        assertNull(openSnapshot(writeSnapshot(listOf(one), "m"), "s", courses))
    }

    /** What can change something earlier needs the whole history, and says so without having changed anything. */
    @Test
    fun aSnapshotSaysWhenItIsNotEnough() {
        val app = started()
        app.record(Fact.Withdrawal("p9-1"), today * DAY)
        val undone = app.answer("p9", today + 9).let { app.history.log("c").events.last() }
        val void = app.record(Fact.Void(VoidTarget.Range("a", undone.order..undone.order, undone.time..undone.time)), 7)
        val text = writeSnapshot(listOf(app.calendar), "m")
        val known = app.history.log("c").events.first { (it.fact as? Fact.Answer)?.item == "p3" }
        fun needsWhole(event: Event): Boolean {
            val saved = openSnapshot(text, "s", names)!!
            val calendar = saved.calendars.getValue("c")
            val before = calendar.states()
            val next = Event(1_900_000_000_000, answer("p4", today + 40), device = "a")
            val failure = runCatching { saved.history.add("c", listOf(next, event)) }.exceptionOrNull()
            if (failure == null) return false
            assertTrue(failure is WholeHistoryNeededException, "$failure")
            // Neither of the two was added.
            assertEquals(app.history.log("c").size, saved.history.log("c").size)
            assertEquals(before, calendar.states())
            return true
        }
        val later = 1_900_000_000_001
        fun at(fact: Fact, time: Long = later, device: String? = "a") = Event(time, fact, device = device)
        assertFalse(needsWhole(at(answer("p3", today + 40))))
        assertFalse(needsWhole(at(Fact.Introduction("new", today))))
        assertFalse(needsWhole(at(Fact.Exclusion("p3", true))))
        assertFalse(needsWhole(at(Fact.Advance("p3", today))))
        assertFalse(needsWhole(at(Fact.Setting.targetRetention(0.8), time = 3)))
        assertFalse(needsWhole(at(Fact.Reading("r", today), time = 3)))
        assertFalse(needsWhole(at(Fact.Activity("r", today))))
        assertFalse(needsWhole(at(Fact.Summary(1, 2))))
        assertFalse(needsWhole(at(Fact.Import("i", today))))
        assertTrue(needsWhole(at(answer("p3", today + 40), device = null)))
        assertTrue(needsWhole(at(answer("p3", today + 40)).copy(origin = listOf("i"))))
        assertTrue(needsWhole(at(answer("p3", today), time = known.time - 1)), "Before something that is known")
        assertTrue(needsWhole(known))
        assertTrue(needsWhole(undone), "In a period that was undone")
        assertTrue(needsWhole(at(Fact.Amendment("p3", AnswerReference(known.time, device = "a"), CORRECT))))
        assertTrue(needsWhole(at(Fact.Void(VoidTarget.OneEvent(void.reference)))))
        assertTrue(needsWhole(at(Fact.Reset(listOf("p3")))))
        assertTrue(needsWhole(at(Fact.Withdrawal("p3-1"))))
        assertTrue(needsWhole(at(Fact.Baseline("p3", today, later, today))))
        assertTrue(needsWhole(at(Fact.PriorAnswer("p3", today, CORRECT))))
        val saved = openSnapshot(text, "s", names)!!
        val calendar = saved.calendars.getValue("c")
        assertFailsWith<WholeHistoryNeededException> { calendar.historyOf("p3") }
        assertFailsWith<WholeHistoryNeededException> { saved.history.log("c").events }
        assertFailsWith<WholeHistoryNeededException> { saved.history.log("c").valid }
        assertFailsWith<WholeHistoryNeededException> { saved.history.logs() }
        assertFailsWith<WholeHistoryNeededException> { saved.history.undoImport("i", 1, "a") }
        assertFailsWith<WholeHistoryNeededException> { ReviewCalendar(saved.history, "c", names.getValue("c")) }
    }

    /** A void can arrive before what it names, and then the snapshot has to remember it. */
    @Test
    fun aSnapshotRemembersWhatWasUndoneBeforeArriving() {
        val app = started()
        val future = Event(1_900_000_000_000, answer("p3", today + 40), device = "b")
        app.take(listOf(Event(future.order + 1, Fact.Void(VoidTarget.OneEvent(future.reference)), device = "b")))
        val saved = openSnapshot(writeSnapshot(listOf(app.calendar), "m"), "s", names)!!
        assertFailsWith<WholeHistoryNeededException> { saved.history.add("c", listOf(future)) }
    }

    /** A device never gives the same order twice, and the snapshot only knows the last ones. */
    @Test
    fun aSnapshotKnowsTheLastOrdersOfEachDevice() {
        val app = App(courseWith())
        val first = today * DAY
        app.take((0 until 1500).map { Event(first + it, Fact.Reading("r$it", today), device = "a") })
        val saved = openSnapshot(writeSnapshot(listOf(app.calendar), "m"), "s", names)!!
        val calendar = saved.calendars.getValue("c")
        assertEquals(first + 1500, calendar.eventFor(answer("p1", today), first + 700, "a").order)
        assertEquals(first + 700, calendar.eventFor(answer("p1", today), first + 700, "b").order)
        assertFailsWith<WholeHistoryNeededException> { calendar.eventFor(answer("p1", today), first + 100, "a") }
    }

    // Warnings.

    /** Dates may be wrong with something that this version does not know. */
    @Test
    fun itSaysWhenItNeedsAnUpdate() {
        fun needsUpdate(line: String, course: String? = "c"): List<Boolean> {
            val app = App(courseWith())
            app.take(listOf(Device.read(line)), course)
            val saved = openSnapshot(writeSnapshot(listOf(app.calendar), "m"), "s", names)!!
            return listOf(app.calendar.needsUpdate, saved.calendars.getValue("c").needsUpdate)
        }
        val answer = """{"kind":"answer","time":5,"device":"a","item":"p1","exercise":"e","day":1,"result":"correct""""
        assertEquals(listOf(false, false), needsUpdate("$answer}"))
        assertEquals(listOf(false, false), needsUpdate("""$answer,"due":3,"model":"fsrs-6"}"""))
        // An app that has changed its model still knows the one of the engine.
        val own = object : MemoryModel by Fsrs6() { override val name = "own" }
        fun needsUpdateWith(model: String) = History("s")
            .apply { add("c", listOf(Device.read("""$answer,"due":3,"model":"$model"}"""))) }
            .let { ReviewCalendar(it, "c", courseWith(), own).needsUpdate }
        assertEquals(listOf(false, false, true), listOf("fsrs-6", "own", "another").map(::needsUpdateWith))
        assertEquals(listOf(true, true), needsUpdate("""$answer,"due":3,"model":"fsrs-7"}"""))
        assertEquals(listOf(true, true), needsUpdate("""{"kind":"speech","time":5,"device":"a"}"""))
        assertEquals(listOf(true, true), needsUpdate("""{"kind":"speech","time":5,"device":"a"}""", course = null))
        assertEquals(listOf(false, false), needsUpdate("""{"kind":"badge","time":5,"device":"a","skippable":true}"""))
    }

    // Histories made to take forever.

    private fun <T> quickly(what: String, make: () -> T): T {
        val (result, time) = measureTimedValue(make)
        println("$what: ${time.inWholeMilliseconds} ms")
        assertTrue(time < 20.seconds, "$what took $time")
        return result
    }

    @Test
    fun aHistoryMadeOnPurposeDoesNotStopTheApp() {
        val count = 20_000
        val course = courseWith(ScheduleRules(), items = 1)
        fun open(what: String, syllabus: Syllabus, events: List<Event>) = quickly(what) {
            val history = History("s")
            history.add("c", events)
            val calendar = ReviewCalendar(history, "c", syllabus)
            calendar.personalFactorOf(null)
            openSnapshot(writeSnapshot(listOf(calendar), "m"), "s", mapOf("c" to syllabus))!!
            calendar.states()
        }
        open("$count answers of one item", course, List(count) { Event(it.toLong(), answer("p0", it), device = "a") })
        open("$count changes of target", course, List(count) {
            if (it % 2 == 0) Event(it.toLong(), Fact.Setting.targetRetention(0.8 + it % 7 * 0.01), device = "a")
            else {
                val answer = answer("p0", it).copy(targetRetention = 0.9, knownTargetChange = it - 1L)
                Event(it.toLong(), answer, device = "a")
            }
        })
        // Each one names the one before, all of them were undone, and all the answers name the last one.
        val resets = List(count / 2) {
            Event(it.toLong(), Fact.Reset(listOf("p0"), knownReset = it - 1L), device = "a")
        }
        open(
            "${count / 2} resets that were undone", course,
            resets + resets.map { Event(it.time + count, Fact.Void(VoidTarget.OneEvent(it.reference)), device = "a") } +
                List(count / 2) { n ->
                    Event(3L * count + n, answer("p0", n).copy(knownReset = count / 2 - 1L), device = "b")
                },
        )
        val nested = object : Syllabus {
            override fun find(item: String) = SyllabusItem("s${count - 1}")
            override fun parentOf(section: String) = section.drop(1).toInt().let { if (it == 0) null else "s${it - 1}" }
            override fun rulesOf(section: String?) = ScheduleRules()
        }
        open("$count sections, one inside another", nested, List(count) {
            Event(it.toLong(), Fact.Setting.targetRetention(0.8, "s$it"), device = "a")
        } + Event(count * 2L, answer("p", 1), device = "a"))
        // They share what the course changes, instead of having it three hundred times.
        val names: List<String?> = List(300) { "s$it" } + null
        val wide = SmallCourse(
            names.associateWith { ScheduleRules() }, emptyMap(),
            (0 until 300).associate { "p$it" to SyllabusItem("s$it") },
        )
        open("$count changes of target for 300 sections", wide, List(count) {
            Event(it.toLong(), Fact.Setting.targetRetention(0.8 + it % 7 * 0.01), device = "a")
        } + List(300) { Event(count * 2L + it, answer("p$it", 1), device = "a") })
        open("$count baselines of one item", course, List(count) {
            Event(it.toLong(), Fact.Baseline("p0", it, 5, it + 9))
        })
        open("$count amendments of one answer", course, List(count) {
            Event(it + 9L, Fact.Amendment("p0", AnswerReference(1, device = "a"), CORRECT), device = "a")
        } + Event(1, answer("p0", 1), device = "a"))
    }

    /** Two answers with the same place are not two different ones for the factor in each device. */
    @Test
    fun theFactorDoesNotDependOnTheOrderOfWhatIsSimultaneous() {
        val events = (0 until 80).map { n ->
            val recall = 0.5 + n / 200.0
            Event(5, Fact.PriorAnswer("p$n", 1, if (n % 3 == 0) INCORRECT else CORRECT, predictedRecall = recall))
        }
        val factors = (0 until 5).map { seed ->
            App(courseWith(items = 80)).apply { for (part in events.shuffled(Random(seed)).chunked(7)) take(part) }
                .calendar.personalFactorOf(null)
        }
        assertEquals(1, factors.toSet().size, "$factors")
        assertTrue(abs(factors.first() - 1) > 0.05, "$factors")
    }
}
