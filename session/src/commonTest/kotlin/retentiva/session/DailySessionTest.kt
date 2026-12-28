/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/. */

package retentiva.session

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import retentiva.grading.Attempt
import retentiva.progress.AnswerResult
import retentiva.progress.Fact
import retentiva.progress.VoidTarget
import retentiva.progress.reference
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** What a session gives, step by step. Everything takes half a minute. */
class DailySessionTest {
    /** Does the whole session. The items of [failing] are failed as many times as it says. */
    private fun run(
        app: App, first: StudySession, failing: Map<String, Int> = emptyMap(), day: Int = first.day,
        each: (StudySession) -> Unit = {},
    ): List<String> {
        var session = first
        val steps = mutableListOf<String>()
        val failures = HashMap<String, Int>()
        while (true) {
            each(session)
            val step = session.step
            steps += describe(step)
            check(steps.size < 500) { "It never ends: ${steps.take(100)}" }
            session = when (step) {
                null -> return steps
                is Step.Question -> {
                    val item = step.item.id
                    val isRight = (failures[item] ?: 0) >= (failing[item] ?: 0)
                    if (!isRight) failures[item] = (failures[item] ?: 0) + 1
                    app.take(session.answer(attemptAt(step.exercise, isRight), 30_000, app.now(day)))
                }
                else -> app.take(session.shown(30_000, app.now(day)))
            }
        }
    }

    private fun names(vararg names: String) = names.toList()

    @Test
    fun whatIsNewIsShownAndAskedWithFiveThingsInBetween() {
        val app = App(listOf(courseOf(('a'..'h').map { "$it intro" })))
        app.setMinutes(8)
        val steps = run(app, app.start(10))
        assertEquals(
            names(
                "show a", "show b", "show c", "show d", "show e", "show f", "a-1", "show g", "b-1", "show h", "c-1",
                "d-1", "e-1", "f-1", "g-1", "h-1", "end",
            ),
            steps,
        )
        for (n in 'a'..'h') assertTrue(steps.indexOf("$n-1") - steps.indexOf("show $n") > 5, "$n")
    }

    /** With nothing to put in between, nothing waits for ever. */
    @Test
    fun withNothingElseItIsAskedAtOnce() {
        val app = App(listOf(courseOf(listOf("a intro"))))
        assertEquals(names("show a", "a-1", "end"), run(app, app.start(10)))
        val failing = App(listOf(courseOf(listOf("a intro"))))
        val steps = run(failing, failing.start(10), mapOf("a" to 9))
        assertEquals(names("show a", "a-1", "a-2 again", "a-1 again", "end"), steps)
    }

    @Test
    fun aFailureComesBackAfterTwentyQuestionsInAnotherExercise() {
        val app = App(listOf(courseOf((10..40).map { "i$it" })))
        app.setMinutes(20)
        val steps = run(app, app.start(10), mapOf("i10" to 1, "i12" to 2))
        assertEquals("i10-1", steps[0])
        assertEquals("i10-2 again", steps[21])
        assertEquals("i12-2 again", steps[23])
        // There are not twenty more, and it is repeated anyway at the end.
        assertEquals(names("i40-1", "i12-1 again", "end"), steps.takeLast(3))
        val answers = app.study.history.log("course").valid.mapNotNull { it.fact as? Fact.Answer }
        assertEquals(names("i10-2", "i12-2", "i12-1"), answers.filter { it.isRepeat }.map { it.exercise })
        assertEquals(1, answers.map { it.sessionStart }.distinct().size)
    }

    /** What is remembered worst goes in between, as long as there is time for it and for the repetition. */
    @Test
    fun ifThereIsNothingElseOtherItemsGoInBetween() {
        val app = App(listOf(courseOf((10..30).map { "i$it" })))
        app.setMinutes(60)
        run(app, app.start(1))
        // Of the 21 items, only one is due. The rest fill the time.
        app.record("course", Fact.Advance("i15", 3), 2)
        app.setMinutes(3)
        val steps = run(app, app.start(3), mapOf("i15" to 1))
        assertEquals("i15-2", steps.first())
        assertEquals("i15-1 again", steps[steps.size - 2])
        assertEquals(6, steps.count { "again" !in it && it != "end" } + 1)
    }

    @Test
    fun theTimeEndsTheSessionAndTheLearnerCanGoOn() {
        val app = App(listOf(courseOf((10..19).map { "i$it" })))
        app.setMinutes(3)
        var session = app.start(10)
        // Each question takes three times as long as expected.
        repeat(2) {
            val step = session.step as Step.Question
            session = app.take(session.answer(attemptAt(step.exercise, isRight = it == 0), 90_000, app.now(10)))
        }
        assertNull(session.step)
        assertTrue(session.isTimeOver)
        assertEquals(4, session.summary.newLeft)
        assertEquals(listOf("course" to "i11"), session.summary.failed)
        session = app.take(session.goOn())
        assertFalse(session.isTimeOver)
        assertEquals(names("i12-1", "i13-1", "i14-1", "i15-1", "i11-2 again", "end"), run(app, session))
    }

    @Test
    fun relatedQuestionsAreNotAskedInARow() {
        val items = listOf("a group=g", "b group=g", "c", "d group=g", "e")
        val app = App(listOf(courseOf(items)))
        assertEquals(names("a-1", "c-1", "b-1", "e-1", "d-1", "end"), run(app, app.start(10)))
        // With nothing else, they are.
        val only = App(listOf(courseOf(items.filter { "group" in it })))
        assertEquals(names("a-1", "b-1", "d-1", "end"), run(only, only.start(10)))
    }

    /** Two related questions go in a row rather than asking about something that has not been shown. */
    @Test
    fun whatHasNotBeenShownIsNotAskedAlthoughNothingElseCanBe() {
        val related = List(8) { "a$it group=g" }
        val app = App(listOf(courseOf(related + "new intro")))
        val steps = run(app, app.start(10))
        assertEquals(names("a0-1", "a1-1", "a2-1", "show new", "a3-1"), steps.take(5))
        assertEquals("new-1", steps[9], "$steps")
    }

    /** What was failed goes before a question of the plan, if both are related to the last one. */
    @Test
    fun whatWasFailedGoesFirstIfEverythingIsRelated() {
        val items = List(24) { "a${it + 10} group=g" }
        val app = App(listOf(courseOf(items)))
        app.setMinutes(40)
        val steps = run(app, app.start(10), failing = mapOf("a10" to 1))
        assertEquals("a10-2 again", steps[21], "$steps")
    }

    @Test
    fun aQuestionCanComeInTheMiddleOfAReading() {
        val items = listOf("a reading=r after:2", "b reading=r", "c reading=r after:1")
        val app = App(listOf(courseOf(items, listOf("r"))))
        val steps = run(app, app.start(10))
        assertEquals(names("read r 1", "c-1", "read r 2", "a-1", "read r 3", "b-1", "end"), steps)
        val readings = app.study.history.log("course").valid.mapNotNull { it.fact as? Fact.Reading }
        assertEquals(listOf(90_000L), readings.map { it.milliseconds })
    }

    @Test
    fun tryingFirstOnlyCountsIfItIsRight() {
        val app = App(listOf(courseOf(listOf("a intro", "b intro"))))
        var session = app.start(10)
        val steps = mutableListOf<String>()
        for (isRight in listOf(true, false)) {
            assertTrue((session.step as Step.Introduce).canTryFirst)
            session = app.take(session.tryFirst())
            steps += describe(session.step)
            val attempt = attemptAt((session.step as Step.Question).exercise, isRight)
            session = app.take(session.answer(attempt, 1000, app.now(10)))
        }
        assertFalse((session.step as Step.Introduce).canTryFirst)
        // What was right is neither shown nor asked again.
        assertEquals(names("a-1 try", "b-1 try", "show b", "b-2", "end"), steps + run(app, session))
        val answers = app.study.history.log("course").valid.mapNotNull { it.fact as? Fact.Answer }
        assertEquals(listOf(true, false, true), answers.map { it.counts })
        assertEquals(listOf(false, false, false), answers.map { it.isRepeat })
    }

    @Test
    fun whatWasNotAskedForStaysOnTheScreen() {
        val course = courseOf(
            """{"format":1,"id":"course","name":"C","items":[{"id":"a"}],"exercises":[{"id":"a-1","item":"a",
            "type":"short-answer","level":"recall","prompt":"?","answers":["house"],"validButNotAsked":["home"]}]}""",
        )
        val app = App(listOf(course))
        var session = app.start(10)
        val home = Attempt(JsonPrimitive("home"))
        val reply = session.answer(home, 1000, app.now(10))
        assertEquals(AnswerResult.NOT_ASKED, reply.grading!!.result)
        session = app.take(reply)
        assertEquals("a-1", describe(session.step))
        assertEquals(names("a-1", "end"), run(app, session))
        assertEquals(2, app.study.history.log("course").valid.size)
    }

    @Test
    fun twoItemsThatAreConfusedAreShownTogether() {
        val app = App(listOf(courseOf(listOf("poison", "poisson", "c", "d"))))
        app.setMinutes(30)
        fun confuse(day: Int, item: String, other: String): List<String> {
            var session = app.start(day)
            val steps = mutableListOf<String>()
            while (true) {
                val step = session.step ?: return steps
                steps += describe(step)
                session = if (step is Step.Question) {
                    val isIt = step.item.id == item
                    val text = if (isIt) other else step.item.id
                    val attempt = Attempt(JsonPrimitive(text))
                    app.take(session.answer(attempt, 1000, app.now(day)))
                } else app.take(session.shown(1000, app.now(day)))
                if (steps.size > 6) return steps
            }
        }
        // The first time it is only a failure. The second one, when it is repeated, it is more than that.
        assertEquals(
            names("poison-1", "poisson-1", "c-1", "d-1", "poison-2 again", "compare poison poisson", "poison-1 again"),
            confuse(1, "poison", "poisson"),
        )
        // Another day, and in the other direction.
        val second = confuse(2, "poisson", "poison")
        assertEquals("compare poisson poison", second[second.indexOfFirst { it.startsWith("poisson-") } + 1])
    }

    @Test
    fun anActivityIsDoneOnceItsQuestionsAre() {
        val plan = ""","studyPlan":{"activities":[{"id":"drill","action":"practice","count":2,"fixed":true},
            {"id":"letter","action":"external","minutes":2,"fixed":true},
            {"id":"talk","action":"external","minutes":1}]}"""
        val app = App(listOf(courseOf(listOf("a", "b", "c"), more = plan)))
        app.setMinutes(6)
        assertEquals(names("a-1", "b-1", "do letter", "do talk", "c-1", "end"), run(app, app.start(10)))
        val done = app.study.history.log("course").valid.mapNotNull { it.fact as? Fact.Activity }
        val expected = listOf("drill" to null, "letter" to 30_000L, "talk" to 30_000L)
        assertEquals(expected, done.map { it.activity to it.milliseconds })
        assertEquals(emptyList(), app.study.plan(10, 6).entries.filter { it.activity != null })
    }

    @Test
    fun anActivityCanBeSkipped() {
        val plan = ""","studyPlan":{"activities":[{"id":"letter","action":"external","minutes":2,"fixed":true}]}"""
        val app = App(listOf(courseOf(listOf("a"), more = plan)))
        val session = app.start(10)
        val reply = session.skip(app.now(10))
        val after = app.take(reply)
        val skipped = app.study.history.log("course").valid.single()
        assertEquals(Fact.Activity("letter", 10, isSkipped = true), skipped.fact)
        // Neither today nor in a session that was open somewhere else, and tomorrow again.
        assertEquals("a-1", describe(assertNotNull(app.study.open(session.write(), app.now(10))).let(app::take).step))
        assertEquals(names("a-1", "end"), run(app, after))
        assertEquals(emptyList(), app.study.plan(10).entries)
        assertEquals("letter", app.study.plan(11).entries.first().activity)
        app.record("course", Fact.Void(VoidTarget.OneEvent(skipped.reference)), 10)
        assertEquals("letter", app.study.plan(10).entries.single().activity)
    }

    @Test
    fun skippingAnActivityOnAnotherDayEndsTheSession() {
        val plan = ""","studyPlan":{"activities":[{"id":"drill","action":"practice","count":1,"fixed":true},
            {"id":"letter","action":"external","minutes":2,"fixed":true}]}"""
        val app = App(listOf(courseOf(listOf("a", "b", "c"), more = plan)))
        app.setMinutes(6)
        for (item in listOf("a", "b", "c")) {
            app.record("course", Fact.Answer(item, "$item-1", 1, AnswerResult.CORRECT), 1)
        }
        val started = app.start(10)
        val question = started.step as Step.Question
        val session = app.take(started.answer(attemptAt(question.exercise, false), 1000, app.now(10)))
        assertEquals("do letter", describe(session.step))
        val asks = session.state.pending.filterIsInstance<Pending.Ask>()
        assertTrue(asks.any { it.isRepeat } && asks.any { it.isReview && !it.isRepeat }, "$asks")
        val after = app.take(session.skip(app.now(11)))
        assertNull(after.step)
        assertFalse(after.isTimeOver)
        val skipped = app.study.history.log("course").valid.last().fact
        assertEquals(Fact.Activity("letter", 11, isSkipped = true), skipped)
        assertNull(app.study.open(after.write(), app.now(11)))
    }

    @Test
    fun skippingAComparisonOnAnotherDayEndsTheSession() {
        for (day in 1..2) {
            val app = App(listOf(courseOf(listOf("poison", "poisson", "c", "d"))))
            app.setMinutes(30)
            var session = app.start(1)
            while (session.step !is Step.Compare) {
                val item = (session.step as Step.Question).item.id
                val attempt = Attempt(JsonPrimitive(if (item == "poison") "poisson" else item))
                session = app.take(session.answer(attempt, 1000, app.now(1)))
            }
            val reply = session.skip(app.now(day))
            assertEquals(emptyList(), reply.events)
            val after = app.take(reply)
            assertEquals(if (day == 1) "poison-1 again" else "end", describe(after.step))
            assertFalse(after.isTimeOver)
        }
    }

    /** One device skips it, and another one does it. */
    @Test
    fun whatIsDoneAfterSkippingItIsDone() {
        val plan = ""","studyPlan":{"activities":[{"id":"letter","action":"external","minutes":2,"perWeek":1}]}"""
        val done = Fact.Activity("letter", 12, milliseconds = 1000)
        val skipped = Fact.Activity("letter", 12, isSkipped = true)
        for (facts in listOf(listOf(done, skipped), listOf(skipped, done))) {
            val app = App(listOf(courseOf(listOf("a"), more = plan)))
            fun isThere(day: Int) = app.study.plan(day).entries.any { it.activity == "letter" }
            app.record("course", facts[0], 12)
            assertEquals(facts[0] == skipped, isThere(13))
            app.record("course", facts[1], 12)
            assertFalse(isThere(12))
            assertFalse(isThere(13))
        }
    }

    /** What a session does is done, although the learner had said elsewhere that it would not be. */
    @Test
    fun whatTheSessionFinishesIsDoneAlthoughItWasSkippedElsewhere() {
        val plan = ""","studyPlan":{"activities":[{"id":"drill","action":"practice","count":1,"fixed":true}]}"""
        val app = App(listOf(courseOf(listOf("a", "b"), more = plan)))
        val session = app.start(10)
        app.record("course", Fact.Activity("drill", 10, isSkipped = true), 10)
        run(app, session)
        val done = app.study.history.log("course").valid.mapNotNull { it.fact as? Fact.Activity }
        assertEquals(listOf(true, false), done.map { it.isSkipped })
    }

    @Test
    fun ifTheDayChangesTheRestIsPlannedAgain() {
        val app = App(listOf(courseOf(listOf("a", "b", "c"))))
        val session = app.start(10)
        val attempt = attemptAt((session.step as Step.Question).exercise, true)
        val after = app.take(session.answer(attempt, 1000, app.now(11)))
        assertNull(after.step)
        assertFalse(after.isTimeOver)
        assertEquals(11, (app.study.history.log("course").valid.last().fact as Fact.Answer).day)
        assertNull(app.study.open(after.write(), app.now(11)))
        assertEquals(listOf("b-1", "c-1"), app.start(11).let { run(app, it) }.dropLast(1))
    }

    @Test
    fun whatHappensElsewhereLeavesTheSession() {
        val app = App(listOf(courseOf(listOf("a", "b", "c", "d", "e"))))
        val session = app.start(10)
        app.record("course", Fact.Answer("b", "b-1", 10, AnswerResult.CORRECT), 10)
        app.record("course", Fact.Exclusion("c", true), 10)
        app.record("course", Fact.Withdrawal("d-1"), 10)
        assertEquals(names("a-1", "d-2", "e-1", "end"), run(app, session))
    }

    @Test
    fun aDamagedTextOrOneOfAnotherVersionIsNotUsed() {
        val app = App(listOf(courseOf(listOf("a", "b"))))
        val text = app.start(10).write()
        assertNotNull(app.study.open(text, app.now(10)))
        for (bad in listOf("", "1", text.dropLast(3), "2" + text.drop(1), text.replace("pending", "waiting"))) {
            assertNull(app.study.open(bad, app.now(10)), bad)
        }
    }

    /** Each course has its own groups. */
    @Test
    fun theSameGroupInAnotherCourseIsNotRelated() {
        val one = courseOf(listOf("a group=g", "b"), id = "one")
        val two = courseOf(listOf("x group=g", "a group=g"), id = "two")
        val app = App(listOf(one, two))
        assertEquals(names("a-1", "x-1", "b-1", "a-1", "end"), run(app, app.start(10)))
    }

    /** Its question is about another text, so it has nothing to do in the middle of this one. */
    @Test
    fun aQuestionAboutAnotherReadingDoesNotComeInTheMiddle() {
        val passages = """[{"id":"1","text":"One."},{"id":"2","text":"Two."}]"""
        val course = courseOf(
            """{"format":1,"id":"course","name":"C","readings":[{"id":"r","title":"R","passages":$passages},
            {"id":"s","title":"S","passages":$passages}],"items":[{"id":"a","reading":"r"}],
            "exercises":[{"id":"a-1","item":"a","type":"question-set","level":"recall","prompt":"?","reading":"s",
            "passMark":1,"afterPassage":"1",
            "questions":[{"id":"q","type":"true-false","prompt":"?","statement":"x","isTrue":true}]}]}""",
        )
        val app = App(listOf(course))
        assertEquals(names("read r", "read s", "a-1", "end"), run(app, app.start(10)))
    }

    private val learning = ""","studyPlan":{"activities":[{"id":"new","action":"learn","perWeek":7,"count":5}]}"""
    private fun App.activities() =
        study.history.log("course").valid.mapNotNull { (it.fact as? Fact.Activity)?.activity }

    /** Its first question has already come, so nothing is left of the activity once the reading ends. */
    @Test
    fun aQuestionInTheMiddleIsTheFirstOne() {
        val app = App(listOf(courseOf(listOf("a reading=r after:1"), listOf("r"), more = learning)))
        assertEquals(names("read r 1", "a-1", "read r 23", "end"), run(app, app.start(10)))
        assertEquals(names("new"), app.activities())
        // Nor is there when it comes at the very end.
        val last = App(listOf(courseOf(listOf("a reading=r after:3"), listOf("r"), more = learning)))
        assertEquals(names("read r", "a-1", "end"), run(last, last.start(10)))
        assertEquals(names("new"), last.activities())
    }

    /** What was tried is asked again in the middle of the reading, and then a failure counts. */
    @Test
    fun whatWasTriedComesInTheMiddleToo() {
        val app = App(listOf(courseOf(listOf("a reading=r after:1", "b reading=r"), listOf("r"))))
        var session = app.take(app.start(10).tryFirst())
        val steps = mutableListOf<String>()
        while (true) {
            val step = session.step
            steps += describe(step)
            session = app.take(
                when (step) {
                    null -> break
                    is Step.Question -> {
                        session.answer(attemptAt(step.exercise, isRight = step.isRepeat), 30_000, app.now(10))
                    }
                    else -> session.shown(30_000, app.now(10))
                },
            )
        }
        assertEquals("a-1", steps[steps.indexOfFirst { "read r" in it } + 1].take(3), "$steps")
        val answers = app.saved.filter { "\"item\":\"a\"" in it.second }
        assertEquals(listOf(true, false), answers.take(2).map { "\"counts\":false" in it.second }, "$answers")
    }

    /** What is tried before reading, and what is asked in the middle, is among what is left only once. */
    @Test
    fun whatIsLeftToLearnIsCountedOnce() {
        val app = App(listOf(courseOf(listOf("a reading=r after:1", "b reading=r", "c"), listOf("r"))))
        val session = app.start(10)
        assertEquals("read r 1", describe(session.step))
        assertEquals(3, session.summary.newLeft)
        val trying = app.take(session.tryFirst())
        assertEquals("a-1 try", describe(trying.step))
        assertEquals(3, trying.summary.newLeft)
    }

    /** A reading is finished with its questions, but what is only being tried stops. */
    @Test
    fun whenTheTimeIsOverOnlyWhatWasBegunIsFinished() {
        val course = courseOf(listOf("a reading=r after:1", "b reading=r"), listOf("r"))
        fun after(start: (StudySession, App) -> Reply): List<String> {
            val app = App(listOf(course)).also { it.setMinutes(1) }
            var session = app.take(start(app.start(10), app))
            val steps = mutableListOf<String>()
            while (true) {
                val step = session.step
                steps += describe(step)
                session = app.take(
                    when (step) {
                        null -> return steps
                        is Step.Question -> {
                            session.answer(attemptAt(step.exercise, isRight = false), 600_000, app.now(10))
                        }
                        else -> session.shown(600_000, app.now(10))
                    },
                )
            }
        }
        assertEquals(names("a-1", "read r 23", "end"), after { it, app -> it.shown(600_000, app.now(10)) })
        assertEquals(names("a-1 try", "end"), after { it, _ -> it.tryFirst() })
    }

    @Test
    fun whatWasRightBeforeReadingIsDone() {
        val app = App(listOf(courseOf(listOf("a intro"), more = learning)))
        val session = app.take(app.start(10).tryFirst())
        app.take(session.answer(attemptAt((session.step as Step.Question).exercise, true), 1000, app.now(10)))
        assertEquals(names("new"), app.activities())
    }

    @Test
    fun anActivityDoesNotWaitForItsRepetitions() {
        val plan = ""","studyPlan":{"activities":[{"id":"drill","action":"practice","count":1,"fixed":true}]}"""
        val app = App(listOf(courseOf(listOf("a"), more = plan)))
        assertEquals(names("a-1", "a-2 again", "end"), run(app, app.start(10), mapOf("a" to 1)))
        val kinds = app.study.history.log("course").valid.map { (it.fact as? Fact.Answer)?.exercise ?: "done" }
        assertEquals(names("a-1", "done", "a-2"), kinds)
    }

    /** Writing it again is not worth it if the words are there to choose. */
    @Test
    fun onlyWhatWasWrittenIsWrittenAgain() {
        fun isWorthIt(more: String): Boolean {
            val course = courseOf(
                """{"format":1,"id":"course","name":"C","items":[{"id":"a"}],"exercises":[{"id":"a-1","item":"a",
                "type":"gap-fill","level":"recall","prompt":"?","text":"[[1]]","gaps":[["house"]]$more}]}""",
            )
            val app = App(listOf(course))
            val attempt = Attempt(JsonArray(listOf(JsonPrimitive("home"))))
            val reply = app.start(10).answer(attempt, 1000, app.now(10))
            assertEquals(AnswerResult.INCORRECT, reply.grading!!.result)
            return reply.isToBeWrittenAgain
        }
        assertTrue(isWorthIt(""))
        assertFalse(isWorthIt(""","distractors":["home"]"""))
        assertFalse(isWorthIt(""","gapOptions":[["house","home"]]"""))
    }

    /** What the learner writes for each item, until there is nothing else or for some steps. */
    private fun write(app: App, day: Int, texts: Map<String, String>, most: Int): List<String> {
        var session = app.start(day)
        val steps = mutableListOf<String>()
        while (steps.size < most) {
            val step = session.step ?: return steps
            steps += describe(step)
            session = app.take(
                if (step is Step.Question) {
                    val text = texts[step.item.id] ?: step.item.id
                    session.answer(Attempt(JsonPrimitive(text)), 1000, app.now(day))
                } else session.shown(1000, app.now(day)),
            )
        }
        return steps
    }

    @Test
    fun twoItemsAreComparedOnceInASession() {
        val app = App(listOf(courseOf(listOf("poison", "poisson"))))
        app.setMinutes(30)
        val confused = mapOf("poison" to "poisson", "poisson" to "poison")
        val steps = write(app, 10, confused, 20)
        assertEquals(6, steps.count { !it.startsWith("compare") }, "$steps")
        assertEquals(1, steps.count { it.startsWith("compare") }, "$steps")
    }

    @Test
    fun whatWasConfusedLongAgoIsForgotten() {
        fun stepsAfter(days: Int): List<String> {
            val app = App(listOf(courseOf(listOf("poison", "poisson"))))
            write(app, 10, mapOf("poison" to "poisson"), 1)
            return write(app, 10 + days, mapOf("poison" to "poisson"), 3)
        }
        assertTrue(stepsAfter(89).any { it.startsWith("compare") })
        assertFalse(stepsAfter(90).any { it.startsWith("compare") })
    }
}
