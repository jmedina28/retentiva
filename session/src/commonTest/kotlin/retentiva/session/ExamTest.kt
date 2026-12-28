/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/. */

package retentiva.session

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import retentiva.course.Task
import retentiva.grading.Attempt
import retentiva.grading.Effort
import retentiva.grading.SelfAssessment
import retentiva.grading.Supplied
import retentiva.progress.AnswerResult
import retentiva.progress.Fact
import retentiva.progress.SessionKind
import retentiva.progress.VoidTarget
import retentiva.progress.reference
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** What a learner is asked without the plan: practices and mock exams. */
class ExamTest {
    private fun exam(more: String, exercises: String = "", id: String = "e") = courseOf(
        """{"format":1,"id":"course","name":"C",
        "sections":[{"id":"s","name":"S"},{"id":"in","name":"I","parent":"s"},{"id":"o","name":"O"}],
        "readings":[{"id":"r","title":"R","passages":[{"id":"1","text":"x"}]}],
        "items":[{"id":"a","section":"s","introduction":{"text":"a"}},{"id":"b","section":"in"},
        {"id":"c","section":"o","alsoIn":["s"]},{"id":"d","section":"o"}],
        "exercises":[
        {"id":"a-1","item":"a","type":"true-false","level":"recall","prompt":"?","statement":"x","isTrue":true},
        {"id":"a-2","item":"a","type":"self-assessed","level":"recall","prompt":"?","answer":"x"},
        {"id":"b-1","item":"b","type":"true-false","level":"recall","prompt":"?","statement":"x","isTrue":true},
        {"id":"b-2","item":"b","type":"true-false","level":"apply","prompt":"?","statement":"y","isTrue":true},
        {"id":"c-1","item":"c","type":"question-set","level":"apply","prompt":"?","reading":"r","passMark":2,
        "questions":[{"id":"q1","type":"true-false","prompt":"?","statement":"x","isTrue":true},
        {"id":"q2","type":"true-false","prompt":"?","statement":"y","isTrue":true,"marks":3}]},
        {"id":"d-1","item":"d","type":"true-false","level":"recall","prompt":"?","statement":"x","isTrue":true}
        $exercises],
        "mockExams":[{"id":"$id","name":"E",$more}]}""",
    )

    private fun right(step: Step.Question, isRight: Boolean = true) = attemptAt(step.exercise, isRight)

    @Test
    fun theQuestionsComeFromTheirSectionsWithoutRepeating() {
        val app = App(listOf(exam(""""from":[{"section":"s","count":5},{"section":"o","count":3}]""")))
        for (time in 1..40) {
            app.time = time * 1000L
            val session = app.study.exam("course", "e", Moment(app.time, 0, "d"))
            val names = session.questions.map { it.exercise.id }
            // The set counts as two. What the learner has to judge is not there, and nothing is twice.
            assertEquals(setOf("a-1", "b-1", "b-2", "c-1"), names.take(4).toSet(), "$names")
            assertEquals(listOf("d-1"), names.drop(4))
            // One of each item goes before the second one of any.
            assertEquals(names.toSet().size, names.size)
            // Two of the same item, or about the same text, are not one after the other.
            val items = session.questions.map { it.item.id }
            assertTrue(items.zipWithNext().none { (one, next) -> one == next }, "$items")
        }
        fun orderAt(time: Long) = app.study.exam("course", "e", Moment(time, 0, "d")).questions.map { it.exercise.id }
        val orders = (1..40L).map(::orderAt)
        assertTrue(orders.toSet().size > 5, "Always the same: ${orders.first()}")
        assertEquals(orders, (1..40L).map(::orderAt))
    }

    @Test
    fun oneOfEachItemGoesBeforeTheSecondOfAny() {
        val app = App(listOf(exam(""""from":[{"section":"in","count":1},{"section":"s","count":2}]""")))
        for (time in 1..30L) {
            val items = app.study.exam("course", "e", Moment(time, 0, "d")).questions.map { it.item.id }
            // The second part has a, b and c, and c is a set of two.
            assertEquals("b", items.first())
            assertTrue(items.drop(1) == listOf("c") || items.drop(1).toSet() == setOf("a", "b"), "$items")
        }
    }

    @Test
    fun noItemComesTwiceWhileThereAreOthers() {
        val app = App(listOf(exam(""""from":[{"section":"s","count":2}]""")))
        for (time in 1..40L) {
            val items = app.study.exam("course", "e", Moment(time, 0, "d")).questions.map { it.item.id }
            assertEquals(items.toSet().size, items.size, "$items")
        }
    }

    @Test
    fun relatedQuestionsOfAnExamAreKeptApart() {
        val items = listOf("a" to "g", "b" to "g", "c" to "h", "d" to "i")
        val written = items.joinToString(",") { (id, group) -> """{"id":"$id","section":"s","group":"$group"}""" }
        val exercises = items.joinToString(",") { (id, _) ->
            """{"id":"$id-1","item":"$id","type":"true-false","level":"recall","prompt":"?","statement":"x",""" +
                """"isTrue":true}"""
        }
        val course = courseOf(
            """{"format":1,"id":"course","name":"C","sections":[{"id":"s","name":"S"}],"items":[$written],
            "exercises":[$exercises],"mockExams":[{"id":"e","name":"E","from":[{"section":"s","count":4}]}]}""",
        )
        val app = App(listOf(course))
        for (time in 1..40L) {
            val order = app.study.exam("course", "e", Moment(time, 0, "d")).questions.map { it.item.id }
            assertEquals(setOf("a", "b", "c", "d"), order.toSet())
            assertTrue(order.zipWithNext().none { it.toList().toSet() == setOf("a", "b") }, "$order")
        }
    }

    /** With hesitation it is right too, and a tenth three times is three tenths. */
    @Test
    fun theMarkHasNoLooseDecimals() {
        val marks = """"marks":{"correct":0.1,"wrong":0,"blank":0}"""
        val app = App(listOf(exam(""""from":[{"section":"s","count":3}],$marks""")))
        // One that has three questions of one mark each, and not the set.
        val time = (1..100L).first { start ->
            app.study.exam("course", "e", Moment(start, 0, "d")).questions.none { it.exercise.id == "c-1" }
        }
        var session = app.study.exam("course", "e", Moment(time, 0, "d"))
        for (n in session.questions.indices) {
            val attempt = right(session.questions[n]).copy(isDoubtful = n == 0)
            session = session.answer(n, attempt, 1000, Moment(time, 0, "d")).session
        }
        val hinted = session.answer(0, right(session.questions[0]).copy(hints = 2), 1000, Moment(time, 0, "d")).session
        assertEquals(1, hinted.finish(Moment(time, 0, "d")).session.mark!!.wrong, "With two hints it is wrong")
        val reply = session.finish(Moment(time, 0, "d"))
        assertEquals(3, reply.session.mark!!.right)
        assertEquals(0.3, reply.session.mark!!.marks)
        assertTrue(reply.gradings.any { it?.result == AnswerResult.PARTIAL })
    }

    @Test
    fun everythingIsGradedAtTheEnd() {
        val marks = """"marks":{"correct":1,"wrong":-0.1,"blank":0},"passMark":3.8,"minutes":1"""
        val app = App(listOf(exam(""""from":[{"section":"s","count":5}],$marks""")))
        var session = app.study.exam("course", "e", app.now(10))
        assertEquals(60_000L, session.millisecondsLeft)
        fun place(exercise: String) = session.questions.indexOfFirst { it.exercise.id == exercise }
        fun answer(exercise: String, attempt: Attempt) {
            val reply = session.answer(place(exercise), attempt, 10_000, app.now(10))
            assertEquals(emptyList(), reply.events)
            session = reply.session
        }
        answer("a-1", right(session.questions[place("a-1")], isRight = false))
        answer("b-1", right(session.questions[place("b-1")], isRight = false))
        // The learner goes back and changes it.
        answer("b-1", right(session.questions[place("b-1")]))
        // Of the set, only the question that is worth three.
        answer("c-1", Attempt(JsonObject(mapOf("q2" to JsonPrimitive(true)))))
        assertEquals(20_000L, session.millisecondsLeft)
        session = session.spend(place("b-2"), 30_000)
        assertEquals(0L, session.millisecondsLeft)
        assertNull(session.mark)
        // The app closes, and goes on.
        assertNull(app.study.open(session.write(), app.now(10)))
        session = assertNotNull(app.study.openExam(session.write()))
        assertEquals(JsonPrimitive(true), session.responseTo(place("b-1")))
        val reply = session.finish(app.now(10))
        app.save(reply.events)
        app.study.add(reply.events)
        val mark = assertNotNull(reply.session.mark)
        // Right: b-1 and q2. Wrong: a-1. Blank: q1 and b-2.
        assertEquals(listOf(2, 1, 2), listOf(mark.right, mark.wrong, mark.blank))
        assertEquals(3.9, mark.marks)
        assertEquals(7.0, mark.most)
        assertEquals(true, mark.isPassed)
        assertTrue(reply.session.isOver)
        assertFailsWith<IllegalArgumentException> { reply.session.finish(app.now(10)) }
        val answers = app.study.history.log("course").valid.map { it.fact as Fact.Answer }.associateBy { it.exercise }
        assertEquals(setOf("e"), answers.values.map { it.exam }.toSet())
        assertEquals(setOf(SessionKind.MOCK_EXAM), answers.values.map { it.session }.toSet())
        assertEquals(20_000L, answers.getValue("b-1").milliseconds)
        assertTrue(answers.getValue("b-2").isBlank)
        // Nobody had shown it, so failing it says nothing. What has nothing to be shown does count.
        assertFalse(answers.getValue("a-1").counts)
        assertTrue(answers.getValue("b-2").counts)
        assertEquals(AnswerResult.INCORRECT, answers.getValue("c-1").result)
    }

    /** The time was over in the middle of it. What was answered counts. */
    @Test
    fun aSetThatWasLeftHalfDoneIsNotBlank() {
        val questions = (1..3).joinToString(",") {
            """{"id":"q$it","type":"true-false","prompt":"?","statement":"x","isTrue":true}"""
        }
        val set = """,{"id":"d-2","item":"d","type":"question-set","level":"apply","prompt":"?","reading":"r",
            "passMark":2,"questions":[$questions]}"""
        val app = App(listOf(exam(""""from":[{"section":"o","count":6}],"minutes":1""", set)))
        val session = app.study.exam("course", "e", app.now(10))
        val place = session.questions.indexOfFirst { it.exercise.id == "d-2" }
        val half = Attempt(JsonObject(mapOf("q1" to JsonPrimitive(true), "q3" to JsonPrimitive(true))))
        val over = session.answer(place, half, 60_000, app.now(10)).session
        assertEquals(0L, over.millisecondsLeft)
        val reply = over.finish(app.now(10))
        val answer = reply.events.flatMap { it.events }.map { it.fact as Fact.Answer }.single { it.exercise == "d-2" }
        assertEquals(AnswerResult.CORRECT, answer.result)
        assertFalse(answer.isBlank)
        // The question that was not answered is blank in the mark.
        assertEquals(listOf(2, 0, 4), reply.session.mark!!.run { listOf(right, wrong, blank) })
    }

    @Test
    fun withImmediateCorrectionsEachAnswerStays() {
        val app = App(listOf(exam(""""from":[{"section":"in","count":2}],"feedback":"immediate"""")))
        val session = app.study.exam("course", "e", app.now(10))
        val first = session.answer(0, right(session.questions[0]), 1000, app.now(10))
        assertEquals(1, first.events.size)
        assertEquals(AnswerResult.CORRECT, first.gradings.single()?.result)
        assertFailsWith<IllegalArgumentException> {
            first.session.answer(0, right(session.questions[0]), 1000, app.now(10))
        }
        val last = first.session.finish(app.now(10))
        assertEquals(1, last.events.size)
        assertEquals(listOf(1.0, 2.0), last.session.mark!!.run { listOf(marks, most) })
        assertNull(last.session.mark!!.isPassed)
    }

    @Test
    fun aPracticeAsksWhatTheLearnerChooses() {
        val app = App(listOf(exam(""""from":[{"section":"s","count":1}]""")))
        assertEquals(listOf("a", "b", "c"), app.study.itemsWithin("course", "s"))
        app.record("course", Fact.Setting.studied(false), 9)
        app.record("course", Fact.Exclusion("d", true), 9)
        var session = app.study.practice("course", listOf("a", "d", "b", "nothing"), 5, app.now(10))
        val asked = mutableListOf<String>()
        while (true) {
            val step = session.step as? Step.Question ?: break
            asked += step.exercise.id
            session = app.take(session.answer(right(step, isRight = false), 1000, app.now(10)))
        }
        // One of each, and then another exercise of those that have one. Nothing comes back.
        assertEquals(setOf("a", "b", "d"), asked.take(3).map { it.substringBefore('-') }.toSet())
        assertEquals(setOf("a-1", "a-2", "b-1", "b-2", "d-1"), asked.toSet())
        assertEquals(5, asked.size)
        val answers = app.study.history.log("course").valid.mapNotNull { it.fact as? Fact.Answer }
        assertEquals(setOf(SessionKind.OPTIONAL_PRACTICE), answers.map { it.session }.toSet())
        assertTrue(answers.none { it.isRepeat })
        // Nobody has shown `a` yet.
        assertEquals(listOf("a"), answers.filter { !it.counts }.map { it.item }.distinct())
        val step = app.study.practice("course", listOf("b"), 1, app.now(11), counts = false)
        app.take(step.answer(right(step.step as Step.Question), 1000, app.now(11)))
        assertFalse((app.study.history.log("course").valid.last().fact as Fact.Answer).counts)
    }

    private val generatedExercise = """,{"id":"g-1","item":"d","type":"generated","level":"recall","prompt":"?",
        "generator":"sum","parameters":1}"""
    private val onlyGenerated = """"from":[{"section":"o","count":6}]"""
    private val sum = Attempt(JsonPrimitive("4"), generated = Task.ShortAnswer(answers = listOf("4")))

    private fun App.send(reply: ExamReply): ExamSession {
        save(reply.events)
        study.add(reply.events)
        return reply.session
    }

    private fun App.answersOfTheExam() = study.history.log("course").valid.mapNotNull { it.fact as? Fact.Answer }

    private fun ExamSession.places(exercise: String) =
        questions.indices.filter { questions[it].exercise.id == exercise }

    private val ExamSession.said: List<Any?>
        get() = mark!!.run { listOf(marks, most, passMark, isPassed, right, wrong, blank) }

    /** The app closed after saving the events of the end, and before saving the text: the mark is not lost. */
    @Test
    fun anExamWhoseEventsWereSavedOnlyLacksItsMark() {
        val app = App(listOf(exam(onlyGenerated, generatedExercise)))
        for (answered in 0..1) {
            var session = app.study.exam("course", "e", app.now(10))
            assertTrue(session.places("g-1").size >= 3)
            if (answered > 0) {
                val place = session.places("g-1")[answered]
                session = session.answer(place, sum, 1000, app.now(10), JsonPrimitive(1)).session
            }
            val text = session.write()
            val finished = app.send(session.finish(app.now(10)))
            val size = app.answersOfTheExam().size
            val again = assertNotNull(app.study.openExam(text))
            assertFalse(again.isOver)
            val reply = again.finish(app.now(11))
            assertEquals(emptyList(), reply.events)
            assertEquals(finished.said, reply.session.said)
            assertNull(app.study.openExam(finished.write()))
            assertEquals(size, app.answersOfTheExam().size)
        }
    }

    @Test
    fun anExamGoesOnWithWhatTheHistoryLacks() {
        val app = App(listOf(exam(""""from":[{"section":"in","count":2}]""")))
        var session = app.study.exam("course", "e", app.now(10))
        session = session.answer(0, right(session.questions[0]), 1000, app.now(10)).session
        val text = session.write()
        // Only the first of the events was saved.
        val events = session.finish(app.now(10)).events
        app.save(events.take(1))
        app.study.add(events.take(1))
        val again = assertNotNull(app.study.openExam(text))
        assertEquals(session.millisecondsLeft, again.millisecondsLeft)
        assertEquals(1000, again.state.used)
        assertFailsWith<IllegalArgumentException> {
            again.answer(0, right(again.questions[0]), 1, app.now(10))
        }
        val reply = again.finish(app.now(10))
        assertEquals(1, reply.events.size)
        app.send(reply)
        assertEquals(2, app.answersOfTheExam().size)
    }

    /** Questions that are left blank are alike, and still each one has its own event. */
    @Test
    fun aBlankAnswerGoesToOneQuestionOnly() {
        val more = """"from":[{"section":"o","count":6}],"feedback":"immediate""""
        for (saved in 1..2) {
            val app = App(listOf(exam(more, generatedExercise)))
            var session = app.study.exam("course", "e", app.now(10))
            assertEquals(3, session.places("g-1").size)
            // The others are answered first, so that only the three that are alike are left.
            for (place in session.questions.indices - session.places("g-1").toSet()) {
                session = app.send(session.answer(place, right(session.questions[place]), 1000, app.now(10)))
            }
            val text = session.write()
            val events = session.finish(app.now(10)).events
            assertEquals(3, events.size)
            app.save(events.take(saved))
            app.study.add(events.take(saved))
            val again = assertNotNull(app.study.openExam(text))
            assertEquals(3 - saved, again.state.exams.count { it.result == null })
            assertEquals(3 - saved, again.finish(app.now(10)).events.size)
        }
    }

    @Test
    fun anAnswerOfAnImmediateExamIsNotGivenTwice() {
        val app = App(listOf(exam(""""from":[{"section":"o","count":3}],"feedback":"immediate","minutes":9""")))
        val started = app.study.exam("course", "e", app.now(10))
        val place = started.places("c-1").single()
        val half = Attempt(JsonObject(mapOf("q2" to JsonPrimitive(true))))
        val text = started.write()
        val answered = app.send(started.answer(place, half, 2000, app.now(10)))
        val again = assertNotNull(app.study.openExam(text))
        assertEquals(answered.state, again.state)
        assertFailsWith<IllegalArgumentException> { again.answer(place, half, 1, app.now(10)) }
        // Nor is the time added again if the text had it.
        assertEquals(answered.state, assertNotNull(app.study.openExam(answered.write())).state)
        // And it still counts if it is undone.
        val own = app.study.history.log("course").valid.single()
        app.record("course", Fact.Void(VoidTarget.OneEvent(own.reference)), 10)
        assertEquals(answered.state, assertNotNull(app.study.openExam(text)).state)
        assertEquals(answered.finish(app.now(10)).session.mark!!.marks, again.finish(app.now(10)).session.mark!!.marks)
        assertEquals(3.0, again.finish(app.now(10)).session.mark!!.marks)
    }

    @Test
    fun anImmediateExamWithEverythingCorrectedOnlyLacksItsMark() {
        val app = App(listOf(exam(""""from":[{"section":"in","count":2}],"feedback":"immediate"""")))
        val started = app.study.exam("course", "e", app.now(10))
        var session = app.send(started.answer(0, right(started.questions[0]), 1000, app.now(10)))
        session = app.send(session.answer(1, right(session.questions[1]), 1000, app.now(10)))
        for (text in listOf(started.write(), session.write())) {
            val reply = assertNotNull(app.study.openExam(text)).finish(app.now(11))
            assertEquals(emptyList(), reply.events)
            assertEquals(2, reply.session.mark!!.right)
            assertNull(app.study.openExam(reply.session.write()))
        }
    }

    @Test
    fun anEmptyResponseIsStillAnAnswerAfterClosing() {
        val generated = """,{"id":"d-2","item":"d","type":"short-answer","level":"recall","prompt":"?",
            "answers":["x"]}"""
        val marks = """"marks":{"correct":1,"wrong":-1,"blank":0}"""
        val app = App(listOf(exam(""""from":[{"section":"o","count":6}],"feedback":"immediate",$marks""", generated)))
        val started = app.study.exam("course", "e", app.now(10))
        val place = started.places("d-2").single()
        val answered = app.send(started.answer(place, Attempt(JsonPrimitive("")), 1000, app.now(10)))
        val again = assertNotNull(app.study.openExam(started.write()))
        assertEquals(answered.isAnswered, again.isAnswered)
    }

    private val toBeBlank = """,{"id":"d-2","item":"d","type":"short-answer","level":"recall","prompt":"?",
        "answers":["x"]},
        {"id":"d-3","item":"d","type":"gap-fill","level":"recall","prompt":"?","text":"[[1]] [[2]]",
        "gaps":[["x"],["y"]]},
        {"id":"d-4","item":"d","type":"question-set","level":"apply","prompt":"?","reading":"r","passMark":1,
        "questions":[{"id":"q1","type":"true-false","prompt":"?","statement":"x","isTrue":true},
        {"id":"q2","type":"short-answer","prompt":"?","answers":["x"]},
        {"id":"q3","type":"short-answer","prompt":"?","answers":["x"]},
        {"id":"q4","type":"short-answer","prompt":"?","answers":["x"]},
        {"id":"q5","type":"short-answer","prompt":"?","answers":["x"]}]}"""

    /** An exam of ten questions, to answer one of them. */
    private fun halfMarks(feedback: String, exercises: String = toBeBlank) = App(
        listOf(
            exam(
                """"from":[{"section":"o","count":10}],"marks":{"correct":1,"wrong":-0.5,"blank":0}$feedback""",
                exercises,
            ),
        ),
    )

    private val ExamSession.counted: List<Any> get() = mark!!.run { listOf(marks, right, wrong, blank) }

    /** The mark of what is answered, also after closing at any point. */
    private fun assertMarked(
        feedback: String, exercise: String, attempts: List<Attempt>, expected: List<Any>, exercises: String = toBeBlank,
    ) {
        val app = halfMarks(feedback, exercises)
        var session = app.study.exam("course", "e", app.now(10))
        val started = session.write()
        val place = session.places(exercise).single()
        for (attempt in attempts) session = app.send(session.answer(place, attempt, 1000, app.now(10)))
        val text = session.write()
        fun check(from: String) =
            assertEquals(expected, assertNotNull(app.study.openExam(from)).finish(app.now(10)).session.counted)
        check(text)
        val reply = session.finish(app.now(10))
        assertEquals(expected, reply.session.counted, "$exercise $attempts")
        app.send(reply)
        check(text)
        check(started)
        val fact = app.answersOfTheExam().single { it.exercise == exercise }
        assertEquals(attempts.last().response, fact.response)
        assertEquals(expected == listOf(0.0, 0, 0, 10), fact.isBlank, "$exercise $attempts")
    }

    private fun text(value: String) = Attempt(JsonPrimitive(value))
    private fun gaps(vararg values: String) = Attempt(JsonArray(values.map { JsonPrimitive(it) }))
    private fun set(vararg values: Pair<String, JsonElement>) = Attempt(JsonObject(mapOf(*values)))

    @Test
    fun whatIsStoredAsBlankIsBlankInTheMark() {
        val blank = listOf(0.0, 0, 0, 10)
        val cases = listOf(
            Triple("d-2", text(""), blank),
            Triple("d-2", text("   "), blank),
            Triple("d-2", Attempt(isBlank = true), blank),
            Triple("d-3", gaps("", ""), blank),
            Triple("d-3", gaps("z", ""), listOf(-0.5, 0, 1, 9)),
            Triple(
                "d-4",
                set(
                    "q1" to JsonPrimitive(true), "q2" to JsonPrimitive(""), "q3" to JsonPrimitive("  "),
                    "q4" to JsonNull,
                ),
                listOf(1.0, 1, 0, 9),
            ),
            Triple("d-4", set("q1" to JsonPrimitive(true), "q2" to JsonPrimitive("z")), listOf(0.5, 1, 1, 8)),
            Triple("d-4", set("q1" to JsonPrimitive(true)).copy(isBlank = true), blank),
        )
        for (feedback in listOf("", ""","feedback":"immediate"""")) {
            for ((exercise, attempt, expected) in cases) assertMarked(feedback, exercise, listOf(attempt), expected)
        }
        // Only with the corrections at the end can it be changed.
        assertMarked("", "d-2", listOf(text("x"), text("")), blank)
        assertMarked("", "d-2", listOf(text("x"), Attempt(isBlank = true)), blank)
    }

    /** A set of seven questions, so that the exam still has ten. */
    private fun setOfSeven(questions: String) =
        """,{"id":"d-2","item":"d","type":"question-set","level":"apply","prompt":"?","reading":"r","passMark":1,
        "questions":[$questions]}"""

    @Test
    fun aQuestionOfASetWithEveryPartEmptyIsBlank() {
        fun gapFill(id: String) = """{"id":"$id","type":"gap-fill","prompt":"?","text":"[[1]] [[2]]",
            "gaps":[["x"],["y"]]}"""
        val set = setOfSeven(
            """{"id":"q1","type":"short-answer","prompt":"?","answers":["x"]},
            ${gapFill("q2")},
            {"id":"q3","type":"true-false","prompt":"?","statement":"x","isTrue":true},
            {"id":"q4","type":"match","prompt":"?","pairs":[{"left":"a","right":"x"},{"left":"b","right":"y"}]},
            {"id":"q5","type":"order","prompt":"?","steps":[{"text":"x"},{"text":"y"}]},
            ${gapFill("q6")},
            {"id":"q7","type":"short-answer","prompt":"?","answers":["x"]}""",
        )
        fun texts(vararg values: String) = JsonArray(values.map { JsonPrimitive(it) })
        val right = "q3" to JsonPrimitive(true)
        val cases = listOf(
            set("q1" to JsonPrimitive(" "), "q2" to texts("", ""), right) to listOf(1.0, 1, 0, 9),
            set("q2" to texts("  ", ""), right, "q4" to texts("", ""), "q5" to texts("", ""), "q6" to texts()) to
                listOf(1.0, 1, 0, 9),
            set("q2" to texts("z", ""), right) to listOf(0.5, 1, 1, 8),
        )
        for (feedback in listOf("", ""","feedback":"immediate"""")) {
            for ((attempt, expected) in cases) assertMarked(feedback, "d-2", listOf(attempt), expected, set)
        }
    }

    @Test
    fun aQuestionThatIsRightIsNotBlankAlthoughNothingWasWritten() {
        val others = (2..7).joinToString(",") {
            """{"id":"q$it","type":"true-false","prompt":"?","statement":"x","isTrue":true}"""
        }
        val set = setOfSeven(
            """{"id":"q1","type":"generated","prompt":"?","generator":"talk","parameters":1},$others""",
        )
        fun judged(said: SelfAssessment, vararg responses: Pair<String, JsonElement>) = Attempt(
            if (responses.isEmpty()) null else JsonObject(mapOf(*responses)),
            questions = mapOf("q1" to Supplied(said, Task.SelfAssessed(answer = "x"))),
        )
        val knew = SelfAssessment(true)
        val cases = listOf(
            judged(knew) to listOf(1.0, 1, 0, 9),
            judged(SelfAssessment(true, Effort.HARD)) to listOf(1.0, 1, 0, 9),
            judged(knew, "q1" to JsonPrimitive(""), "q2" to JsonPrimitive(true)) to listOf(2.0, 2, 0, 8),
            // Nothing tells it from one that was left blank.
            judged(SelfAssessment(false), "q2" to JsonPrimitive(true)) to listOf(1.0, 1, 0, 9),
        )
        for (feedback in listOf("", ""","feedback":"immediate"""")) {
            for ((attempt, expected) in cases) assertMarked(feedback, "d-2", listOf(attempt), expected, set)
        }
    }

    /** A text written before has nothing but what the app said. */
    @Test
    fun whatTheAppSaidThatWasBlankIsStillBlankWithAnEarlierText() {
        val app = halfMarks(""","feedback":"immediate"""")
        val started = app.study.exam("course", "e", app.now(10))
        val place = started.places("d-2").single()
        val answered = app.send(started.answer(place, Attempt(isBlank = true), 1000, app.now(10)))
        val old = answered.write().replace(",\"isBlank\":true", "")
        val again = assertNotNull(app.study.openExam(old))
        assertEquals(listOf(0.0, 0, 0, 10), again.finish(app.now(10)).session.counted)
    }

    private val judgedExercises = mapOf(
        "g-1" to """,{"id":"g-1","item":"d","type":"generated","level":"recall","prompt":"?",
            "generator":"talk","parameters":1}""",
        "g-2" to """,{"id":"g-2","item":"d","type":"question-set","level":"apply","prompt":"?","reading":"r",
            "passMark":1,"questions":[{"id":"q1","type":"generated","prompt":"?","generator":"talk","parameters":1},
            {"id":"q2","type":"true-false","prompt":"?","statement":"x","isTrue":true}]}""",
    )

    /** What is stored of the answer to one question of an exam. */
    private fun storedOf(feedback: String, exercise: String, attempt: Attempt, isClosed: Boolean): Fact.Answer {
        val own = judgedExercises.getValue(exercise)
        val app = App(listOf(exam(""""from":[{"section":"o","count":10}]$feedback""", own)))
        var session = app.study.exam("course", "e", app.now(10))
        session = app.send(session.answer(session.places(exercise).first(), attempt, 1000, app.now(10)))
        if (isClosed) session = assertNotNull(app.study.openExam(session.write()))
        app.send(session.finish(app.now(10)))
        return app.answersOfTheExam().single { it.exercise == exercise && !it.isBlank }
    }

    @Test
    fun whatTheLearnerJudgesIsKeptUntilTheEnd() {
        val judged = Task.SelfAssessed(answer = "x")
        val judgedSet = courseOf(
            """{"format":1,"id":"c","name":"C","readings":[{"id":"r","title":"R","passages":[{"id":"1","text":"x"}]}],
            "items":[{"id":"i"}],"exercises":[{"id":"i-1","item":"i","type":"question-set","level":"apply",
            "prompt":"?","reading":"r","passMark":1,
            "questions":[{"id":"s1","type":"self-assessed","prompt":"?","answer":"x"}]}]}""",
        ).exercises.orEmpty().single().task
        val knew = SelfAssessment(true)
        fun alone(said: SelfAssessment, hints: Int = 0) =
            Attempt(assessment = said, hints = hints, generated = judged)
        fun within(said: SelfAssessment, response: JsonObject? = null) =
            Attempt(response, questions = mapOf("q1" to Supplied(said, judged)))
        val cases = listOf(
            Triple("g-1", alone(knew), AnswerResult.CORRECT),
            Triple("g-1", alone(SelfAssessment(false)), AnswerResult.INCORRECT),
            Triple("g-1", alone(knew, hints = 1), AnswerResult.PARTIAL),
            Triple("g-1", alone(SelfAssessment(true, Effort.HARD)), AnswerResult.PARTIAL),
            Triple("g-2", within(knew), AnswerResult.CORRECT),
            Triple("g-2", within(SelfAssessment(false)), AnswerResult.INCORRECT),
            Triple("g-2", within(knew, JsonObject(mapOf("q2" to JsonPrimitive(true)))), AnswerResult.CORRECT),
            // What the generator makes can be a set, and then only the assessment is of its questions.
            Triple(
                "g-1",
                Attempt(generated = judgedSet, questions = mapOf("s1" to Supplied(knew))),
                AnswerResult.CORRECT,
            ),
        )
        for ((exercise, attempt, result) in cases) {
            val expected = storedOf(""","feedback":"immediate"""", exercise, attempt, isClosed = false)
            assertEquals(result, expected.result, "$attempt")
            for (isClosed in listOf(false, true)) {
                assertEquals(expected, storedOf("", exercise, attempt, isClosed), "$isClosed $attempt")
            }
        }
    }

    /** The same exercise can be there twice, and each answer goes back to its own question. */
    @Test
    fun theAnswersOfAnExerciseThatIsTwiceGoToTheirQuestions() {
        val app = App(listOf(exam("""$onlyGenerated,"feedback":"immediate"""", generatedExercise)))
        val started = app.study.exam("course", "e", app.now(10))
        val (one, two) = started.places("g-1")
        val first = app.send(started.answer(two, sum, 1000, app.now(10), JsonPrimitive(2)))
        val second = app.send(first.answer(one, sum, 3000, app.now(10), JsonPrimitive(1)))
        // The text has the first one, and not the second one.
        val again = assertNotNull(app.study.openExam(first.write()))
        assertEquals(second.isAnswered, again.isAnswered)
        assertEquals(listOf(JsonPrimitive(1), JsonPrimitive(2)), listOf(one, two).map { again.state.exams[it].inputs })
        assertEquals(4000, again.state.used)
    }

    @Test
    fun theAnswersOfOtherExamsChangeNothing() {
        val app = App(listOf(exam(""""from":[{"section":"in","count":2}]""")))
        val session = app.study.exam("course", "e", app.now(10))
        val own = session.state.exams.first()
        val fact = Fact.Answer(
            own.item, own.exercise, 10, AnswerResult.CORRECT, session = SessionKind.MOCK_EXAM,
            sessionStart = session.state.start, exam = "e",
        )
        app.record("course", fact.copy(exam = "other"), 10)
        app.record("course", fact.copy(sessionStart = session.state.start + 1), 10)
        val elsewhere = app.study.eventFor("course", fact, app.now(10).copy(device = "other"))
        app.save(listOf(elsewhere))
        app.study.add(listOf(elsewhere))
        assertEquals(session.state, assertNotNull(app.study.openExam(session.write())).state)
    }

    @Test
    fun aResponseThatNoLongerFitsIsNotAnswered() {
        fun choice(option: String) = exam(
            """"from":[{"section":"o","count":6}]""",
            """,{"id":"d-2","item":"d","type":"choice","level":"recall","prompt":"?","options":["x","$option"],
                "correct":0}""",
        )
        val app = App(listOf(choice("y")))
        val session = app.study.exam("course", "e", app.now(10))
        val place = session.places("d-2").single()
        val text = session.answer(place, Attempt(JsonPrimitive("y")), 1000, app.now(10)).session.write()
        val new = App(listOf(choice("z"))).also { it.time = app.time }
        val again = assertNotNull(new.study.openExam(text))
        assertFalse(again.isAnswered[place])
        assertNull(again.responseTo(place))
        assertEquals(1000, again.state.exams[place].milliseconds)
        assertEquals(1000, again.state.used)
        assertTrue(again.finish(new.now(10)).session.isOver)
    }

    @Test
    fun aQuestionThatCanNoLongerBeGradedLeavesTheExam() {
        fun version(type: String) = exam(
            """"from":[{"section":"o","count":6}]""",
            """,{"id":"d-2","item":"d","level":"recall","prompt":"?",$type}""",
        )
        val app = App(listOf(version(""""type":"short-answer","answers":["x"]""")))
        val session = app.study.exam("course", "e", app.now(10))
        val size = session.questions.size
        val new = App(listOf(version(""""type":"external","kind":"talk""""))).also { it.time = app.time }
        val again = assertNotNull(new.study.openExam(session.write()))
        assertEquals(size - 1, again.questions.size)
        assertTrue(again.finish(new.now(10)).session.isOver)
    }

    @Test
    fun anExamWithoutAnyQuestionLeftIsNotOpened() {
        val app = App(listOf(exam(""""from":[{"section":"in","count":2}]""")))
        val text = app.study.exam("course", "e", app.now(10)).write()
        val gone = courseOf(
            """{"format":1,"id":"course","name":"C","sections":[{"id":"s","name":"S"}],
            "items":[{"id":"z","section":"s"}],"exercises":[{"id":"z-1","item":"z","type":"true-false",
            "level":"recall","prompt":"?","statement":"x","isTrue":true}],
            "mockExams":[{"id":"e","name":"E","from":[{"section":"s","count":1}]}]}""",
        )
        assertNull(App(listOf(gone)).study.openExam(text))
    }

    @Test
    fun theMarkDoesNotGradeAgain() {
        fun set(isTrue: Boolean) = courseOf(
            """{"format":1,"id":"course","name":"C","sections":[{"id":"s","name":"S"}],
            "readings":[{"id":"r","title":"R","passages":[{"id":"1","text":"x"}]}],
            "items":[{"id":"c","section":"s"},{"id":"d","section":"s"}],"exercises":[
            {"id":"c-1","item":"c","type":"question-set","level":"apply","prompt":"?","reading":"r","passMark":1,
            "questions":[{"id":"q1","type":"true-false","prompt":"?","statement":"x","isTrue":$isTrue}]},
            {"id":"d-1","item":"d","type":"true-false","level":"recall","prompt":"?","statement":"x","isTrue":true}],
            "mockExams":[{"id":"e","name":"E","from":[{"section":"s","count":2}],"feedback":"immediate"}]}""",
        )
        val app = App(listOf(set(true)))
        val started = app.study.exam("course", "e", app.now(10))
        val place = started.places("c-1").single()
        val right = Attempt(JsonObject(mapOf("q1" to JsonPrimitive(true))))
        val answered = app.send(started.answer(place, right, 1000, app.now(10)))
        val new = App(listOf(set(false))).also { it.saved += app.saved; it.time = app.time; it.open() }
        for (text in listOf(started.write(), answered.write())) {
            val again = assertNotNull(new.study.openExam(text))
            assertEquals(1, again.finish(new.now(10)).session.mark!!.right)
        }
    }

    @Test
    fun whatIsGeneratedCanComeAgain() {
        val generated = """,{"id":"g-1","item":"d","type":"generated","level":"recall","prompt":"?",
            "generator":"sum","parameters":1}"""
        val app = App(listOf(exam(""""from":[{"section":"o","count":6}]""", generated)))
        val session = app.study.exam("course", "e", app.now(10))
        val names = session.questions.map { it.exercise.id }
        assertTrue(names.count { it == "g-1" } >= 3, "$names")
        val seeds = session.questions.filter { it.exercise.id == "g-1" }.map { it.seed }
        assertEquals(seeds.size, seeds.toSet().size)
        val place = names.indexOf("g-1")
        val four = Task.ShortAnswer(answers = listOf("4"))
        val attempt = Attempt(JsonPrimitive("4"), generated = four)
        val reply = session.answer(place, attempt, 1000, app.now(10), JsonPrimitive(22))
        val again = assertNotNull(app.study.openExam(reply.session.write()))
        val fact = again.finish(app.now(10)).events.flatMap { it.events }.map { it.fact as Fact.Answer }
            .single { !it.isBlank }
        assertEquals(AnswerResult.CORRECT, fact.result)
        assertEquals(JsonPrimitive(22), fact.inputs)
    }

    /** The exam is the one of the course, whatever the learner studies every day. */
    @Test
    fun whatWasSetAsideIsInTheExamToo() {
        val app = App(listOf(exam(""""from":[{"section":"s","count":4}]""")))
        fun names() = app.study.exam("course", "e", Moment(1, 0, "d")).questions.map { it.exercise.id }
        val before = names()
        app.record("course", Fact.Exclusion("b", isExcluded = true), 1)
        app.record("course", Fact.Setting.studied(false, "s"), 1)
        assertEquals(before, names())
        assertTrue(before.any { it.startsWith("b") }, "$before")
    }

    @Test
    fun whatIsGeneratedIsNotInTwoParts() {
        val generated = """,{"id":"g-1","item":"b","type":"generated","level":"recall","prompt":"?",
            "generator":"sum","parameters":1}"""
        val app = App(listOf(exam(""""from":[{"section":"in","count":3},{"section":"s","count":9}]""", generated)))
        val names = app.study.exam("course", "e", app.now(10)).questions.map { it.exercise.id }
        assertEquals(listOf("b-1", "b-2", "g-1"), names.take(3).sorted())
        assertFalse(names.drop(3).any { it == "g-1" || it.startsWith("b") }, "$names")
    }

    @Test
    fun whatIsGeneratedOnlyComesAgainAfterTheOthersOfItsItem() {
        val generated = """,{"id":"g-1","item":"b","type":"generated","level":"recall","prompt":"?",
            "generator":"sum","parameters":1}"""
        fun namesOf(count: Int, start: Long): List<String> {
            val app = App(listOf(exam(""""from":[{"section":"in","count":$count}]""", generated)))
            return app.study.exam("course", "e", Moment(start, 0, "d")).questions.map { it.exercise.id }.sorted()
        }
        for (start in 1..40L) {
            assertEquals(listOf("b-1", "b-2", "g-1"), namesOf(3, start))
            assertEquals(listOf("b-1", "b-2", "g-1", "g-1", "g-1"), namesOf(5, start))
        }
    }
}
