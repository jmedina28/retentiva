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
import retentiva.progress.VoidTarget
import retentiva.progress.reference
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class AppealTest {
    private var time = 1_800_000_000_000

    private fun Grading.asEvent(device: String = "a", version: String? = null) =
        Event(++time, answerOn(20_833).copy(version = version), order = time + 5, device = device)

    private fun inVersion(day: Int, exercise: String) = graderOf(
        exercise, """{ "version": "2027-01-0$day", "readings": [{ "id": "r", "title": "R", "passages": [] }] }""",
    )

    /** A word and another question. One of the two is enough to come close. */
    private fun two(day: Int, other: String, vararg accepted: String = arrayOf("grey")) = inVersion(
        day, """{ "type": "question-set", "reading": "r", "passMark": 2, "nearPassMark": 1, "questions": [
            { "id": "a", "type": "short-answer", "prompt": "?",
              "answers": [${accepted.joinToString { "\"$it\"" }}] },
            { "id": "b", "prompt": "?", $other }
        ] }""",
    )

    /** What an appeal gives with the grader [now], of an answer that was given with [then]. */
    private fun appealed(
        then: Grader, now: Grader, response: String, parts: Set<String>? = null,
    ): AnswerResult? {
        val answer = then.grade("x", Attempt(json(response))).asEvent(version = then.course.version)
        return now.appeal(answer, parts)?.result
    }

    @Test
    fun onlyWhatIsAppealedChanges() {
        fun statement(day: Int, text: String, isTrue: Boolean) =
            two(day, """"type": "true-false", "statement": "$text", "isTrue": $isTrue""")
        val response = """{ "a": "gray", "b": true }"""
        // The other part was right, and the author has changed its sentence.
        val right = appealed(statement(1, "One", true), statement(2, "Two", false), response, setOf("a"))
        assertEquals(CORRECT, right)
        // It was wrong, and it stays wrong.
        val (then, now) = statement(1, "One", false) to statement(2, "Two", true)
        assertEquals(
            listOf(PARTIAL, PARTIAL, null),
            listOf(setOf("a"), null, setOf("b")).map { appealed(then, now, response, it) },
        )
        assertEquals(null, appealed(then, now, response, emptySet()))
    }

    @Test
    fun theOtherPartsAreWorthTheBetterOfThenAndNow() {
        fun word(day: Int, vararg accepted: String) =
            two(day, """"type": "short-answer", "answers": [${accepted.joinToString { "\"$it\"" }}]""")
        val response = """{ "a": "gray", "b": "center" }"""
        val (one, both) = word(1, "centre") to word(2, "centre", "center")
        assertEquals(CORRECT, appealed(one, both, response, setOf("a")))
        assertEquals(CORRECT, appealed(word(1, "centre", "center"), word(2, "centre"), response, setOf("a")))
        // Graded with a newer course, it is left for a device that has it.
        assertEquals(PARTIAL, appealed(word(3, "centre"), both, response, setOf("a")))
    }

    @Test
    fun whatWasNotWrittenCannotBeAppealed() {
        fun choice(correct: Int) = """{ "type": "choice", "options": ["x", "y"], "correct": $correct }"""
        fun pairs(one: String, other: String) = """{ "type": "match", "pairs": [
            { "left": "l", "right": "$one" }, { "left": "m", "right": "$other" } ] }"""
        val cases = listOf(
            Triple(
                """{ "type": "true-false", "statement": "One", "isTrue": false }""",
                """{ "type": "true-false", "statement": "Two", "isTrue": true }""", "true",
            ),
            Triple(choice(0), choice(1), """"y""""),
            Triple(pairs("a", "b"), pairs("b", "a"), """["b", "a"]"""),
            Triple(
                """{ "type": "order", "steps": ["1", "2"] }""", """{ "type": "order", "steps": ["2", "1"] }""",
                """["2", "1"]""",
            ),
        )
        for ((then, now, response) in cases) {
            val results = listOf(1, 2).map { appealed(inVersion(1, then), inVersion(it, now), response) }
            assertEquals(listOf(null, null), results, now)
        }
    }

    /** A gap of another version may have offered words then. */
    @Test
    fun aGapIsOnlyWrittenWithTheSameVersion() {
        val gap = """{ "type": "gap-fill", "text": "[[1]]", "gaps": [["colour"]] }"""
        val (first, second) = inVersion(1, gap) to inVersion(2, gap)
        assertEquals(CORRECT, appealed(first, first, """["color"]"""))
        assertEquals(null, appealed(first, second, """["color"]"""))
        // Nor is it known of an answer that does not say its version.
        assertEquals(null, second.appeal(second.grade("x", Attempt(json("""["color"]"""))).asEvent()))
        // In a set, the question with a word is still written, and the one with gaps is not.
        fun set(day: Int) = two(day, """"type": "gap-fill", "text": "[[1]]", "gaps": [["colour"]]""")
        val response = """{ "a": "gray", "b": ["color"] }"""
        assertEquals(PARTIAL, appealed(set(1), set(2), response))
        assertEquals(null, appealed(set(1), set(2), response, setOf("b")))
        assertEquals(CORRECT, appealed(set(1), set(1), response))
    }

    @Test
    fun aSentenceWithoutItsLanguageWasWrittenAllTheSame() {
        fun grader(kind: String) = Grader(courseAsking(
            "Il pleut", more = """, "answerKind": "$kind"""", course = """{ "rules": { "grader": "fr" } }""",
        ))
        val answer = Event(
            1, Fact.Answer("x", "x", 20_833, INCORRECT, response = JsonPrimitive("Il pleu")), device = "a",
        )
        assertEquals(CORRECT, grader("sentence").appeal(answer)?.result)
        assertEquals(null, grader("dictation").appeal(answer))
    }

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

    /** The history adds to the first appeal what the answer said, and the second one still goes with it. */
    @Test
    fun oneAppealAddsToAnotherAlsoWithoutADevice() {
        val word = """"type": "short-answer", "prompt": "?", "answers": ["grey"]"""
        val grader = graderOf(
            """{ "type": "question-set", "reading": "r", "passMark": 2, "nearPassMark": 1,
                "questions": [{ "id": "1", $word }, { "id": "2", $word }] }""",
            """{ "readings": [{ "id": "r", "title": "R", "passages": [] }] }""",
        )
        val given = grader.grade("x", Attempt(json("""{ "1": "gris", "2": "grau" }"""))).answerOn(20_833)
        val answer = Event(1_800_000_000_000, given, origin = listOf("i"))
        val history = History("s").apply { add("c", listOf(answer)) }
        fun appeal(part: String) =
            grader.appeal(ReviewCalendar(history, "c", grader.course.syllabus()), answer, setOf(part))!!
        history.add("c", listOf(history.log("c").eventFor(appeal("1"), 1_800_000_000_001, "a")))
        assertEquals(CORRECT to listOf("1", "2"), appeal("2").run { result to parts })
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

    /** Three words to write. One right comes close, and all of them are needed to be right. */
    private inner class ThreeWords {
        val grader = graderOf(
            """{ "type": "question-set", "reading": "r", "passMark": 3, "nearPassMark": 1, "questions": [
                { "id": "a", "type": "short-answer", "prompt": "?", "answers": ["one"] },
                { "id": "b", "type": "short-answer", "prompt": "?", "answers": ["two"] },
                { "id": "c", "type": "short-answer", "prompt": "?", "answers": ["three"] }
            ] }""", """{ "readings": [{ "id": "r", "title": "R", "passages": [] }] }""",
        )
        private val history = History("s")
        private val calendar = ReviewCalendar(history, "c", grader.course.syllabus())
        val answer = add(grader.grade("x", Attempt(json("""{ "a": "un", "b": "deux", "c": "trois" }"""))).asEvent())

        fun add(event: Event) = event.also { calendar.update(history.add("c", listOf(it))) }
        fun record(fact: Fact) = add(Event(++time, fact, device = "a"))
        fun amend(result: AnswerResult, by: String, vararg parts: String) =
            record(Fact.Amendment("x", answer.answerReference, result, by, parts.asList().ifEmpty { null }))

        fun appeal(vararg parts: String) = grader.appeal(calendar, answer, parts.toSet())
        fun appealAll() = grader.appeal(calendar, answer)
    }

    @Test
    fun oneAppealAddsToAnother() = with(ThreeWords()) {
        val first = appeal("c")!!
        assertEquals(PARTIAL to listOf("c"), first.result to first.parts)
        record(first)
        // In the order of the exercise, and each one once.
        val both = appeal("c", "b", "a")!!
        assertEquals(CORRECT to listOf("a", "b", "c"), both.result to both.parts)
        assertEquals(both, appeal("b", "a"))
        // Naming none is all of them, as before.
        assertEquals(CORRECT to null, appealAll()!!.run { result to parts })
        assertEquals(null, appeal())
    }

    /** All the amendments of the learner that hold, and not only the last one. */
    @Test
    fun thePartsOfEveryAppealAreAdded() = with(ThreeWords()) {
        amend(PARTIAL, "learner", "c")
        amend(PARTIAL, "learner", "b")
        assertEquals(listOf("a", "b", "c"), appeal("a")!!.parts)
    }

    @Test
    fun whatWasUndoneOrNotSaidByTheLearnerIsNotAdded() {
        with(ThreeWords()) {
            val undone = amend(PARTIAL, "learner", "c")
            record(Fact.Void(VoidTarget.OneEvent(undone.reference)))
            val some = appeal("a", "b")
            assertEquals(null, some?.parts?.takeIf { "c" in it })
        }
        with(ThreeWords()) {
            amend(PARTIAL, "course", "c")
            amend(PARTIAL, "teacher", "c")
            // One of before does not say which ones they were.
            amend(PARTIAL, "learner")
            assertEquals(null, appeal("a", "b"))
        }
    }

    @Test
    fun aPartThatIsGoneIsLeftOut() = with(ThreeWords()) {
        amend(PARTIAL, "learner", "gone", "c")
        assertEquals(listOf("a", "b", "c"), appeal("a", "b")!!.parts)
        assertFailsWith<IllegalArgumentException> { appeal("a", "gone") }
        Unit
    }

    /** It has no parts, and the list of an amendment cannot be empty. */
    @Test
    fun anExerciseWithoutPartsNamesNone() {
        val grader = Grader(courseAsking("voiture"))
        assertEquals(null, grader.appeal(grader.write("auto").asEvent(), emptySet())!!.parts)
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
        // A gap is only known to have been written if the answer says that it had this version.
        val gaps = add(grader.grade("g", Attempt(json("""["un", "dos"]"""))).asEvent(version = "2027-01-02"))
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
