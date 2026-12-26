/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/. */

package retentiva.grading

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import retentiva.course.Task
import retentiva.memory.ReviewCalendar
import retentiva.memory.syllabus
import retentiva.progress.AnswerReference
import retentiva.progress.AnswerResult
import retentiva.progress.AnswerResult.CORRECT
import retentiva.progress.AnswerResult.INCORRECT
import retentiva.progress.AnswerResult.PARTIAL
import retentiva.progress.Event
import retentiva.progress.Fact
import retentiva.progress.History
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class AppealTest {
    private var time = 1_800_000_000_000

    private fun Grading.asEvent(device: String = "a") =
        Event(++time, answerOn(20_833), order = time + 5, device = device)

    /** In a history with nothing else. */
    private fun Grader.appeal(answer: Event, parts: Set<String>? = null, generate: Generator? = null) =
        appeal(ReviewCalendar(History("s"), "c", course.syllabus()), answer, parts, generate)

    private fun graderOf(exercise: String, more: String? = null) =
        Grader(courseWith(json(exercise) as JsonObject, more?.let { json(it) as JsonObject }))

    @Test
    fun theResultIsWhatItWouldHaveBeen() {
        val grader = Grader(courseAsking("voiture", more = """, "validButNotAsked": ["char"]"""))
        fun appealed(text: String, hints: Int = 0, isDoubtful: Boolean = false): AnswerResult? {
            val grading = grader.grade("x", Attempt(JsonPrimitive(text), hints = hints, isDoubtful = isDoubtful))
            val amendment = grader.appeal(grading.asEvent())
            assertEquals(grading.canAppeal, amendment != null, "$text with $hints hints")
            return amendment?.result
        }
        assertEquals(listOf(CORRECT, CORRECT, CORRECT), listOf("auto", "voitrue", "char").map { appealed(it) })
        assertEquals(PARTIAL, appealed("auto", hints = 1))
        assertEquals(PARTIAL, appealed("auto", isDoubtful = true))
        // It would be worth the same.
        assertEquals(null, appealed("auto", hints = 2))
        assertEquals(null, appealed("voitrue", hints = 1))
        assertEquals(null, appealed("voiture"))
        assertEquals(null, appealed(" "))
    }

    @Test
    fun itNamesItsAnswer() {
        val grader = Grader(courseAsking("voiture"))
        val answer = grader.write("auto").asEvent()
        val expected = Fact.Amendment("x", AnswerReference(answer.time, answer.order, "a"), CORRECT, "learner")
        assertEquals(expected, grader.appeal(answer))
        assertFailsWith<IllegalArgumentException> { grader.appeal(Event(1, expected)) }
        // The course does not have the exercise any more.
        assertEquals(null, grader.appeal(answer.copy(fact = (answer.fact as Fact.Answer).copy(exercise = "y"))))
        assertEquals(null, grader.appeal(answer.copy(fact = (answer.fact as Fact.Answer).copy(item = "y"))))
    }

    @Test
    fun onlyWhatIsWrittenCanBeAppealed() {
        val chosen = graderOf("""{ "type": "choice", "options": ["a", "b"], "correct": 0 }""")
        assertFalse(chosen.grade("x", Attempt(JsonPrimitive("b"))).canAppeal)
        val gaps = graderOf(
            """{ "type": "gap-fill", "text": "[[1]] [[2]]", "gaps": [["a"], ["b"]], "distractors": ["c"] }""",
        )
        // The first one was chosen and the second one was typed.
        assertFalse(gaps.grade("x", Attempt(json("""["c", "z"]"""))).canAppeal)
        assertTrue(gaps.grade("x", Attempt(json("""["a", "z"]"""))).canAppeal)
        val typed = gaps.grade("x", Attempt(json("""["a", "z"]"""))).asEvent()
        assertEquals(CORRECT, gaps.appeal(typed)!!.result)
        val number = graderOf("""{ "type": "short-answer", "answers": ["7"], "answerKind": "number" }""")
        assertTrue(number.write("VII").canAppeal)
        val made = graderOf("""{ "type": "generated", "generator": "g", "parameters": 1 }""")
        val sum = Task.ShortAnswer(answers = listOf("4"))
        val answer = made.grade("x", Attempt(JsonPrimitive("four"), generated = sum)).asEvent()
        assertEquals(null, made.appeal(answer))
        assertEquals(CORRECT, made.appeal(answer, generate = { _, _, _ -> sum })!!.result)
    }

    /** What the learner says does not depend on what a plug-in would. */
    @Test
    fun withoutItsLanguageItCanBeAppealed() {
        val grader = Grader(courseAsking("voiture", course = """{ "rules": { "grader": "fr" } }"""))
        assertEquals(CORRECT, grader.appeal(grader.write("voitrue").asEvent())!!.result)
    }

    @Test
    fun someOfTheParts() {
        val gaps =
            graderOf("""{ "type": "gap-fill", "text": "[[1]] [[2]] [[3]]", "gaps": [["one"], ["two"], ["three"]] }""")
        val answer = gaps.grade("x", Attempt(json("""["one", "deux", "trois"]"""))).asEvent()
        assertEquals(CORRECT, gaps.appeal(answer)!!.result)
        assertEquals(null, gaps.appeal(answer, setOf("2")))
        assertEquals(CORRECT, gaps.appeal(answer, setOf("2", "3"))!!.result)
        assertFailsWith<IllegalArgumentException> { gaps.appeal(answer, setOf("4")) }
        // What was left blank stays blank.
        assertEquals(null, gaps.appeal(gaps.grade("x", Attempt(json("""["one", "deux", ""]"""))).asEvent()))

        val set = graderOf(
            """{ "type": "question-set", "reading": "r", "passMark": 3, "nearPassMark": 2, "questions": [
                { "id": "a", "type": "short-answer", "prompt": "?", "answers": ["one"] },
                { "id": "b", "type": "gap-fill", "prompt": "?", "text": "[[1]] [[2]]", "gaps": [["two"], ["three"]] },
                { "id": "c", "type": "true-false", "prompt": "?", "statement": "s", "isTrue": true }
            ] }""", """{ "readings": [{ "id": "r", "title": "R", "passages": [] }] }""",
        )
        fun answered(last: Boolean) =
            set.grade("x", Attempt(json("""{ "a": "un", "b": ["two", "trois"], "c": $last }"""))).asEvent()
        assertEquals(INCORRECT, (answered(true).fact as Fact.Answer).result)
        assertEquals(CORRECT, set.appeal(answered(true))!!.result)
        assertEquals(PARTIAL, set.appeal(answered(true), setOf("b"))!!.result)
        assertEquals(PARTIAL, set.appeal(answered(false))!!.result)
        assertEquals(null, set.appeal(answered(false), setOf("a")))
    }

    /** The last amendment is the one that holds, and an appeal never makes it worse. */
    @Test
    fun itIsComparedWithWhatItIsWorthNow() {
        val grader = graderOf("""{ "type": "gap-fill", "text": "[[1]] [[2]]", "gaps": [["mer"], ["école"]] }""")
        val history = History("s")
        val calendar = ReviewCalendar(history, "c", grader.course.syllabus())
        fun add(event: Event) = event.also { calendar.update(history.add("c", listOf(it))) }
        val answer = add(grader.grade("x", Attempt(json("""["océan", "ecole"]"""))).asEvent())
        val some = grader.appeal(calendar, answer, setOf("1"))!!
        assertEquals(PARTIAL, some.result)
        add(Event(++time, some, device = "a"))
        assertEquals(null, grader.appeal(calendar, answer, setOf("1")))
        val all = grader.appeal(calendar, answer)!!
        assertEquals(CORRECT, all.result)
        add(Event(++time, all, device = "a"))
        assertEquals(listOf(null, null), listOf(setOf("1"), null).map { grader.appeal(calendar, answer, it) })
    }

    @Test
    fun aQuestionThatWasGeneratedCanBeAppealed() {
        val set = graderOf(
            """{ "type": "question-set", "reading": "r", "passMark": 1, "questions": [
                { "id": "q", "type": "generated", "prompt": "?", "generator": "g", "parameters": 1 }
            ] }""", """{ "readings": [{ "id": "r", "title": "R", "passages": [] }] }""",
        )
        val sum = Task.ShortAnswer(answers = listOf("4"))
        val attempt = Attempt(json("""{ "q": "four" }"""), questions = mapOf("q" to Supplied(generated = sum)))
        val answer = set.grade("x", attempt).asEvent()
        assertEquals(null, set.appeal(answer))
        val asked = mutableListOf<String?>()
        assertEquals(CORRECT, set.appeal(answer, generate = { _, question, _ -> asked += question; sum })!!.result)
        assertEquals(listOf<String?>("q"), asked)
    }

    @Test
    fun theAuthorCanLookAtThem() {
        val grader = Grader(courseAsking("voiture", course = """{ "version": "2027-01-02", "exercises": [
            { "id": "g", "item": "x", "type": "gap-fill", "level": "recall", "prompt": "?", "text": "[[1]] [[2]]",
              "gaps": [["un"], ["deux"]] }
        ] }"""))
        val history = History("s")
        fun add(event: Event) = event.also { history.add("c", listOf(it)) }
        fun appeal(answer: Event, device: String = "a") = add(Event(++time, grader.appeal(answer)!!, device = device))
        val answers = List(3) { add(grader.write("auto").asEvent()) }
        appeal(answers[0])
        appeal(answers[1])
        // The same one, on another device.
        appeal(answers[1], "b")
        val gaps = add(grader.grade("g", Attempt(json("""["un", "dos"]"""))).asEvent())
        appeal(gaps)
        // What the course corrected is not here, and neither is what was not appealed.
        val other = add(grader.write("char").asEvent())
        add(Event(++time, Fact.Amendment("x", other.answerReference, CORRECT, "course"), device = "a"))
        val appeals = grader.appeals(history.log("c"))
        assertEquals(
            listOf("""x "auto" 2 [] false""", """g ["un","dos"] 1 [2] false"""),
            appeals.map { "${it.exercise} ${it.response} ${it.times} ${it.parts} ${it.isAcceptedNow}" },
        )
        assertEquals(listOf("x", 2, null), appeals[0].run { listOf(item, times, version) })
        assertTrue(appeals[0].lastTime < appeals[1].lastTime)
        val now = Grader(courseAsking("voiture", "auto"))
        assertEquals(listOf(true, false), now.appeals(history.log("c")).map { it.isAcceptedNow })
    }
}
