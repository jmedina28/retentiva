/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/. */

package retentiva.session

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import retentiva.course.Course
import retentiva.grading.Attempt
import retentiva.grading.Grader
import retentiva.memory.openSnapshot
import retentiva.memory.syllabus
import retentiva.memory.writeSnapshot
import retentiva.progress.AnswerResult
import retentiva.progress.Event
import retentiva.progress.Fact
import retentiva.progress.WholeHistoryNeededException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** An exam that is left halfway and finished another day. */
class ExamDaysTest {
    private val names = listOf("x", "y", "z")

    private fun course(isTrue: Boolean = true, more: String = "", feedback: String = "at-end"): Course = courseOf(
        """{"format":1,"id":"course","name":"C","version":"2027-01-0${if (isTrue) 1 else 2}",
        "rules":{"balanceWorkload":false},"sections":[{"id":"s","name":"S"}],
        "items":[${names.joinToString(",") { """{"id":"$it","section":"s"$more}""" }}],
        "exercises":[${names.joinToString(",") {
            """{"id":"$it-1","item":"$it","type":"true-false","level":"recall","prompt":"?","statement":"x",""" +
                """"isTrue":$isTrue}"""
        }}],
        "mockExams":[{"id":"e","name":"E","from":[{"section":"s","count":3}],"minutes":10,
        "feedback":"$feedback"}]}""",
    )

    private fun ExamSession.place(item: String) = questions.indexOfFirst { it.item.id == item }

    private fun ExamSession.say(item: String, isRight: Boolean, moment: Moment, milliseconds: Long = 1000) =
        answer(place(item), attemptAt(questions[place(item)].exercise, isRight), milliseconds, moment)

    private fun App.save(reply: ExamReply): ExamSession {
        save(reply.events)
        study.add(reply.events)
        return reply.session
    }

    private fun App.review(item: String, isRight: Boolean, day: Int) {
        val moment = now(day)
        val result = if (isRight) AnswerResult.CORRECT else AnswerResult.INCORRECT
        val event = study.eventFor("course", Fact.Answer(item, "$item-1", day, result), moment)
        save(listOf(event))
        study.add(listOf(event))
    }

    private val ExamReply.byItem: Map<String, Event>
        get() = events.flatMap { it.events }.associateBy { (it.fact as Fact.Answer).item }

    private fun App.known(item: String) = calendars.getValue("course").state(item)

    @Test
    fun eachAnswerHasTheDayOnWhichItWasGiven() {
        val app = App(listOf(course()))
        var exam = app.study.exam("course", "e", app.now(10))
        val first = app.now(10)
        exam = exam.say("x", isRight = true, moment = first).session
        exam = exam.say("y", isRight = true, moment = app.now(10)).session
        app.open()
        exam = assertNotNull(app.study.openExam(exam.write()))
        // Changed later, so it is another answer.
        val second = app.now(12)
        exam = exam.say("y", isRight = false, moment = second).session
        // Without its answer again, nothing of it was given.
        exam = exam.say("z", isRight = true, moment = app.now(12)).session
        exam = exam.answer(exam.place("z"), Attempt(null, isBlank = true), 1000, app.now(12)).session
        val end = app.now(17)
        val events = exam.finish(end).byItem
        assertEquals(mapOf("x" to 10, "y" to 12, "z" to 17), events.mapValues { (it.value.fact as Fact.Answer).day })
        assertEquals(listOf(first.time, second.time, end.time), names.map { events.getValue(it).time })
        assertEquals(events.mapValues { it.value.time }, events.mapValues { it.value.order })
        assertTrue((events.getValue("z").fact as Fact.Answer).isBlank)
    }

    /** Whatever happened meanwhile, it is as if each answer had been recorded when it was given. */
    @Test
    fun whatWasDoneMeanwhileIsKnownToComeLater() {
        val cases = listOf(true, false).flatMap { one -> listOf(true, false, null).map { one to it } }
        for ((inTheExam, afterwards) in cases) for (delay in 0..30 step 5) {
            fun study(isLate: Boolean): App {
                val app = App(listOf(course()))
                for (day in listOf(1, 3, 10)) app.review("x", isRight = true, day = day)
                val exam = app.study.exam("course", "e", app.now(20))
                val moment = app.now(20)
                val answered = exam.say("x", inTheExam, moment)
                if (!isLate) app.save(answered.session.finish(moment))
                if (afterwards != null) app.review("x", afterwards, 22)
                if (isLate) {
                    val opened = assertNotNull(app.study.openExam(answered.session.write()))
                    app.save(opened.finish(app.now(22 + delay)))
                }
                app.open()
                return app
            }
            val (late, inTime) = study(isLate = true).known("x") to study(isLate = false).known("x")
            assertEquals(inTime, late, "$inTheExam on day 20, $afterwards on 22 and finished on ${22 + delay}")
        }
    }

    @Test
    fun whatWasAnsweredBeforeStartingOverDoesNotCount() {
        val app = App(listOf(course()))
        val exam = app.study.exam("course", "e", app.now(20))
        val answered = exam.say("x", isRight = true, moment = app.now(20)).session
        app.record("course", Fact.Reset(names, "s"), 22)
        app.save(answered.finish(app.now(27)))
        assertFalse(app.known("x")?.isAnswered == true)
    }

    /** That of a day on which it had not been shown lately. */
    @Test
    fun failingWhatWasShownDependsOnTheDayOfTheAnswer() {
        val app = App(listOf(course(more = ""","introduction":{"text":"t"}""")))
        val exam = app.study.exam("course", "e", app.now(20))
        val answered = exam.say("x", isRight = false, moment = app.now(20)).session
        app.record("course", Fact.Introduction("x", 22), 22)
        app.record("course", Fact.Introduction("y", 22), 22)
        val events = answered.finish(app.now(22)).byItem.mapValues { (it.value.fact as Fact.Answer).counts }
        assertEquals(mapOf("x" to false, "y" to true, "z" to false), events)
    }

    @Test
    fun fromASnapshotItMayNeedTheWholeHistory() {
        val app = App(listOf(course()))
        val exam = app.study.exam("course", "e", app.now(20))
        val answered = exam.say("x", isRight = true, moment = app.now(20)).session
        fun fromASnapshot(): Study {
            val snapshot = writeSnapshot(listOf(app.calendars.getValue("course")), "m")
            val saved = assertNotNull(openSnapshot(snapshot, "study", mapOf("course" to course().syllabus())))
            val own = CourseToStudy(course(), saved.calendars.getValue("course"), Grader(course()))
            return Study(listOf(own), estimate = { RoundTimes })
        }
        app.review("y", isRight = true, day = 22)
        val text = answered.write()
        assertEquals(3, assertNotNull(fromASnapshot().openExam(text)).finish(app.now(27)).events.size)
        app.review("x", isRight = true, day = 28)
        val opened = assertNotNull(fromASnapshot().openExam(text))
        assertFailsWith<WholeHistoryNeededException> { opened.finish(app.now(29)) }
        assertEquals(3, assertNotNull(app.study.openExam(text)).finish(app.now(29)).events.size)
    }

    /** What is graded again waits for the whole history too, and then it is decided in its place. */
    @Test
    fun fromASnapshotNothingIsDecidedAgainWithWhatCameLater() {
        val app = App(listOf(course()))
        app.review("x", isRight = true, day = 10)
        val given = app.study.exam("course", "e", app.now(20)).say("x", isRight = true, moment = app.now(20))
        val text = given.session.write()
        val other = course(isTrue = false)
        val whole = App(listOf(other)).also { it.saved += app.saved; it.time = app.time; it.open() }
        fun fromASnapshot(): Study {
            val snapshot = writeSnapshot(listOf(whole.calendars.getValue("course")), "m")
            val saved = assertNotNull(openSnapshot(snapshot, "study", mapOf("course" to other.syllabus())))
            val own = CourseToStudy(other, saved.calendars.getValue("course"), Grader(other))
            return Study(listOf(own), estimate = { RoundTimes })
        }
        fun ExamSession.end() = finish(Moment(27 * DAY, 27, "d")).byItem.getValue("x")
        val expected = assertNotNull(whole.study.openExam(text)).end()
        assertEquals(expected, assertNotNull(fromASnapshot().openExam(text)).end())
        whole.review("x", isRight = false, day = 21)
        val opened = assertNotNull(fromASnapshot().openExam(text))
        assertFailsWith<WholeHistoryNeededException> { opened.end() }
        assertEquals(expected, assertNotNull(whole.study.openExam(opened.write())).end())
    }

    @Test
    fun anotherVersionOfTheCourseGradesItAgain() {
        val app = App(listOf(course()))
        val exam = app.study.exam("course", "e", app.now(20))
        val text = exam.say("x", isRight = true, moment = app.now(20)).session.write()
        fun recordedWith(course: Course): Event {
            val new = App(listOf(course)).also { it.time = app.time }
            val reply = assertNotNull(new.study.openExam(text)).finish(new.now(27))
            assertEquals(new.study.graderOf("course").grade("x-1", Attempt(JsonPrimitive(true))).result,
                reply.gradings.filterNotNull().first { !it.answerOn(0).isBlank }.result)
            return reply.byItem.getValue("x")
        }
        val same = recordedWith(course())
        val other = recordedWith(course(isTrue = false))
        assertEquals(same.time, other.time)
        val (before, after) = (same.fact as Fact.Answer) to (other.fact as Fact.Answer)
        assertEquals(listOf(AnswerResult.CORRECT, AnswerResult.INCORRECT), listOf(before.result, after.result))
        assertEquals(listOf(20, 20), listOf(before.day, after.day))
        // It says with which version it was asked, so that a text that was revised later takes it away.
        assertEquals(listOf<String?>("2027-01-01", "2027-01-01"), listOf(before.version, after.version))
        assertEquals(21, after.due)
    }

    /** The same learner, with an exam that was right from the beginning and with one that is graded again. */
    @Test
    fun whatIsGradedAgainStaysInItsPlace() {
        val between = mapOf<String, App.() -> Unit>(
            "nothing" to {},
            "a right review" to { review("x", isRight = true, day = 21) },
            "a wrong one" to { review("x", isRight = false, day = 21) },
            "starting over" to { record("course", Fact.Reset(listOf("x")), 21) },
            "being shown" to {
                record("course", Fact.Introduction("x", 21), 21)
                review("x", isRight = true, day = 21)
            },
        )
        for (more in listOf("", ""","introduction":{"text":"x"}""")) for ((name, happen) in between) {
            for (isKnown in listOf(true, false)) {
                fun after(isRight: Boolean): Pair<Fact.Answer, App> {
                    val app = App(listOf(course(isTrue = isRight, more)))
                    if (isKnown) {
                        app.review("x", isRight = true, day = 10)
                        app.review("x", isRight = true, day = 14)
                    }
                    val exam = app.study.exam("course", "e", app.now(20))
                    // The same response, that a new version accepts.
                    val given = exam.say("x", isRight, app.now(20))
                    app.happen()
                    val new = App(listOf(course(isTrue = true, more)))
                    new.saved += app.saved
                    new.time = app.time
                    new.open()
                    val reply = assertNotNull(new.study.openExam(given.session.write())).finish(new.now(27))
                    new.save(reply)
                    val event = reply.byItem.getValue("x")
                    assertEquals(event.time, event.order)
                    return (event.fact as Fact.Answer) to new
                }
                val (expected, right) = after(isRight = true)
                val (fact, again) = after(isRight = false)
                val what = "$name, $more, $isKnown"
                assertEquals(AnswerResult.CORRECT, fact.result)
                assertEquals(expected.counts, fact.counts, what)
                assertEquals(expected.knownReset, fact.knownReset, what)
                if (name != "starting over") assertEquals(expected.due, fact.due, what)
                assertEquals(right.known("x"), again.known("x"), what)
            }
        }
    }

    /** A new version no longer accepts it. Whether it had been shown is what was true then, and not what is now. */
    @Test
    fun whatIsWrongNowCountsIfItHadBeenShown() {
        val introduced = ""","introduction":{"text":"x"}"""
        for (wasShown in listOf(true, false)) {
            val app = App(listOf(course(isTrue = true, introduced)))
            if (wasShown) app.record("course", Fact.Introduction("x", 19), 19)
            val given = app.study.exam("course", "e", app.now(20)).say("x", isRight = true, moment = app.now(20))
            // Later it is learned, or a long time goes by and it would have to be shown again.
            if (!wasShown) {
                app.record("course", Fact.Introduction("x", 21), 21)
                app.review("x", isRight = true, day = 21)
            } else app.record("course", Fact.Introduction("y", 40), 40)
            val new = App(listOf(course(isTrue = false, introduced)))
            new.saved += app.saved
            new.time = app.time
            new.open()
            val reply = assertNotNull(new.study.openExam(given.session.write())).finish(new.now(41))
            val fact = reply.byItem.getValue("x").fact as Fact.Answer
            assertEquals(AnswerResult.INCORRECT to wasShown, fact.result to fact.counts)
        }
    }

    /** The day was chosen when it was answered, and nobody changes it for another one that would serve as well. */
    @Test
    fun whatIsWorthTheSameKeepsItsDate() {
        val balanced = courseOf(
            """{"format":1,"id":"course","name":"C","sections":[{"id":"s","name":"S"}],
            "items":[{"id":"x","section":"s"}],"exercises":[{"id":"x-1","item":"x","type":"true-false",
            "level":"recall","prompt":"?","statement":"x","isTrue":true}],
            "mockExams":[{"id":"e","name":"E","from":[{"section":"s","count":1}]}]}""",
        )
        val app = App(listOf(balanced))
        for (day in listOf(1, 5, 20)) app.review("x", isRight = true, day = day)
        val text = app.study.exam("course", "e", app.now(80)).say("x", isRight = true, moment = app.now(80))
            .session.write()
        fun due() = (assertNotNull(app.study.openExam(text)).finish(app.now(81)).byItem.getValue("x").fact
            as Fact.Answer).due!!
        val due = due()
        // That day is now one without study.
        app.record(null, Fact.Setting.dailyMinutes(List(7) { if (it == (due + 3) % 7) 0 else 20 }), 81)
        assertEquals(due, due())
    }

    /** It failed something that nobody had shown, and it is still wrong. */
    @Test
    fun whatDidNotCountStillDoesNotIfItIsStillWrong() {
        fun set(isTrue: Boolean) = courseOf(
            """{"format":1,"id":"course","name":"C","sections":[{"id":"s","name":"S"}],
            "readings":[{"id":"r","title":"R","passages":[{"id":"1","text":"x"}]}],
            "items":[{"id":"c","section":"s","introduction":{"text":"c"}}],
            "exercises":[{"id":"c-1","item":"c","type":"question-set","level":"apply","prompt":"?","reading":"r",
            "passMark":2,"questions":[{"id":"q1","type":"true-false","prompt":"?","statement":"x","isTrue":false},
            {"id":"q2","type":"true-false","prompt":"?","statement":"y","isTrue":$isTrue}]}],
            "mockExams":[{"id":"e","name":"E","from":[{"section":"s","count":2}]}]}""",
        )
        val app = App(listOf(set(false)))
        val both = Attempt(JsonObject(mapOf("q1" to JsonPrimitive(true), "q2" to JsonPrimitive(true))))
        val text = app.study.exam("course", "e", app.now(20)).answer(0, both, 1000, app.now(20)).session.write()
        app.review("c", isRight = true, day = 21)
        val new = App(listOf(set(true))).also { it.saved += app.saved; it.time = app.time; it.open() }
        val fact = assertNotNull(new.study.openExam(text)).finish(new.now(22)).byItem.getValue("c").fact as Fact.Answer
        assertEquals(AnswerResult.CORRECT, fact.parts!!.getValue("q2"))
        assertEquals(AnswerResult.INCORRECT to false, fact.result to fact.counts)
    }

    @Test
    fun thePartsOfASetAreGradedAgainToo() {
        fun set(isTrue: Boolean) = courseOf(
            """{"format":1,"id":"course","name":"C","sections":[{"id":"s","name":"S"}],
            "readings":[{"id":"r","title":"R","passages":[{"id":"1","text":"x"}]}],"items":[{"id":"c","section":"s"}],
            "exercises":[{"id":"c-1","item":"c","type":"question-set","level":"apply","prompt":"?","reading":"r",
            "passMark":1,"questions":[{"id":"q1","type":"true-false","prompt":"?","statement":"x","isTrue":true},
            {"id":"q2","type":"true-false","prompt":"?","statement":"y","isTrue":$isTrue}]}],
            "mockExams":[{"id":"e","name":"E","from":[{"section":"s","count":2}]}]}""",
        )
        val app = App(listOf(set(true)))
        val both = Attempt(JsonObject(mapOf("q1" to JsonPrimitive(true), "q2" to JsonPrimitive(true))))
        val text = app.study.exam("course", "e", app.now(20)).answer(0, both, 1000, app.now(20)).session.write()
        val new = App(listOf(set(false))).also { it.time = app.time }
        val fact = assertNotNull(new.study.openExam(text)).finish(new.now(20)).byItem.getValue("c").fact as Fact.Answer
        assertEquals(AnswerResult.CORRECT, fact.result)
        assertEquals(AnswerResult.INCORRECT, fact.parts!!.getValue("q2"))
    }

    @Test
    fun lookingAtAQuestionTakesTime() {
        val app = App(listOf(course()))
        var exam = app.study.exam("course", "e", app.now(20))
        exam = exam.spend(exam.place("x"), 5_000).say("x", isRight = true, moment = app.now(20)).session
        exam = exam.spend(exam.place("x"), 300).spend(exam.place("y"), 40_000)
        assertEquals(600_000L - 46_300, exam.millisecondsLeft)
        exam = assertNotNull(app.study.openExam(exam.write()))
        val events = exam.finish(app.now(20)).byItem.mapValues { (it.value.fact as Fact.Answer).milliseconds }
        assertEquals(mapOf<String, Long?>("x" to 6_300, "y" to 40_000, "z" to 0), events)
        assertFailsWith<IllegalArgumentException> { exam.spend(3, 1) }
        assertFailsWith<IllegalArgumentException> { exam.spend(0, -1) }
    }

    @Test
    fun whatIsAlreadyRecordedKeepsItsTime() {
        val app = App(listOf(course(feedback = "immediate")))
        var exam = app.study.exam("course", "e", app.now(20))
        val reply = exam.spend(exam.place("x"), 5_000).say("x", isRight = true, moment = app.now(20))
        assertEquals(6_000L, (reply.byItem.getValue("x").fact as Fact.Answer).milliseconds)
        exam = app.save(reply)
        exam = exam.spend(exam.place("x"), 10_000)
        assertEquals(600_000L - 16_000, exam.millisecondsLeft)
        val events = exam.finish(app.now(21)).byItem
        assertEquals(setOf("y", "z"), events.keys)
        assertEquals(setOf(21), events.values.map { (it.fact as Fact.Answer).day }.toSet())
    }
}
