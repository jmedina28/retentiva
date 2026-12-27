/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/. */

package retentiva.grading

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import retentiva.course.Task
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class GradingCasesTest {
    private fun Grading.asText() = "${result.written} ${verdict.reason}"

    /** The fields of an exercise that are in a case with the same name. */
    private fun writtenExercise(case: JsonObject) = JsonObject(buildMap {
        put("type", JsonPrimitive("short-answer"))
        case["kind"]?.let { put("answerKind", it) }
        for (name in listOf("answers", "validButNotAsked", "confusables", "unit", "trains")) {
            case[name]?.let { put(name, it) }
        }
    })

    private fun graderOf(case: JsonObject, exercise: JsonObject) = Grader(
        courseWith(exercise, case["course"] as JsonObject?), decimalSign = case["decimalSign"].asText?.single(),
    )

    @Test
    fun whatIsWritten() = runCases("written.json") { case ->
        val grader = graderOf(case, writtenExercise(case))
        val given = case.getValue("given") as JsonObject
        assertEquals(
            given.map { (text, expected) -> text to expected.asText },
            given.map { (text, _) -> text to grader.write(text).asText() },
        )
        for ((text, solution) in (case["solutions"] as JsonObject?).orEmpty()) {
            assertEquals(solution, grader.write(text).verdict.solution, "The solution for $text")
        }
    }

    /** A gap that is typed follows the same rules as a word. */
    @Test
    fun whatIsWrittenInAGap() = runCases("written.json") { case ->
        val isWord = listOf("kind", "validButNotAsked", "confusables", "trains").none { it in case }
        if (!isWord) return@runCases
        val gaps = JsonArray(listOf(case.getValue("answers")))
        val grader = graderOf(case, JsonObject(mapOf(
            "type" to JsonPrimitive("gap-fill"), "text" to JsonPrimitive("[[1]]"), "gaps" to gaps,
        )))
        for ((text, expected) in case.getValue("given") as JsonObject) {
            val grading = grader.grade("x", Attempt(JsonArray(listOf(JsonPrimitive(text)))))
            val part = grading.verdict.parts.getValue("1")
            assertEquals(expected.asText, "${part.result.written} ${part.reason}", "In a gap, $text")
            assertEquals(part.result, grading.result)
        }
    }

    private fun assessmentOf(value: JsonElement?) = (value as JsonObject?)?.let { said ->
        SelfAssessment(
            (said.getValue("knewIt") as JsonPrimitive).content == "true",
            said["effort"].asText?.let(Effort::valueOf) ?: Effort.NORMAL,
        )
    }

    private fun taskOf(value: JsonElement?): Task? =
        value?.let { courseWith(it as JsonObject).exercises.first().task }

    private fun suppliedOf(value: JsonObject) = Supplied(assessmentOf(value["assessment"]), taskOf(value["generated"]))

    @Test
    fun everyTypeOfExercise() = runCases("exercises.json") { case ->
        val grader = Grader(courseWith(case.getValue("exercise") as JsonObject, case["course"] as JsonObject?))
        for (given in case.getValue("given").asList.map { it as JsonObject }) {
            val (assessment, generated) = suppliedOf(given)
            val questions =
                (given["questions"] as JsonObject?).orEmpty().mapValues { suppliedOf(it.value as JsonObject) }
            val attempt =
                Attempt(given["response"], given["blank"].isTrue, 0, false, false, assessment, generated, questions)
            val what = "With ${given["response"]}"
            val error = given["error"].asText
            if (error != null) {
                val message = assertFailsWith<IllegalArgumentException>(what) { grader.grade("x", attempt) }.message!!
                assertTrue(error in message, "$what, the message is: $message")
                continue
            }
            val grading = grader.grade("x", attempt)
            assertEquals(given["expect"].asText, grading.asText(), what)
            given["solution"]?.let { assertEquals(it, grading.verdict.solution, "$what, the solution") }
            given["parts"]?.let { expected ->
                val parts = (expected as JsonObject).mapValues { it.value.asText!! }
                val own = grading.verdict.partResults.orEmpty().mapValues { it.value.written }
                assertEquals(parts, own, "$what, the parts")
            }
            given["reasons"]?.let { expected ->
                val reasons = (expected as JsonObject).mapValues { it.value.asText!! }
                assertEquals(reasons, grading.verdict.parts.mapValues { it.value.reason.name }, "$what, the reasons")
            }
        }
    }

    @Test
    fun theConditionsLowerTheResult() = runCases("conditions.json") { case ->
        val grader = Grader(courseAsking("right", more = """, "validButNotAsked": ["other"]"""))
        val attempt = Attempt(
            case.getValue("given").takeUnless { it is JsonNull }, case["blank"].isTrue, case["hints"]?.asInt ?: 0,
            case["doubtful"].isTrue, case["lookedAtText"].isTrue,
        )
        val grading = grader.grade("x", attempt)
        assertEquals(case["expect"].asText, listOfNotNull(grading.result.written, grading.limit).joinToString(" "))
        assertEquals(case["canAppeal"].isTrue, grading.canAppeal, "Whether it can be appealed")
        val answer = grading.answerOn(20_000)
        assertEquals(
            listOf(attempt.response, attempt.isBlank, attempt.hints, attempt.isDoubtful, attempt.lookedAtText),
            listOf(answer.response, answer.isBlank, answer.hints, answer.isDoubtful, answer.lookedAtText),
        )
        assertEquals(
            listOf("x", "x", 20_000, grading.result),
            listOf(answer.item, answer.exercise, answer.day, answer.result),
        )
    }

    private val JsonElement?.isTrue get() = (this as? JsonPrimitive)?.content == "true"

    /** There is no response to give, because the learner has answered aloud. */
    @Test
    fun whatIsJudgedNeedsNoResponse() {
        val made = json("""{ "type": "generated", "generator": "g", "parameters": 1 }""") as JsonObject
        val known = SelfAssessment(knewIt = true)
        val grading = Grader(courseWith(made))
            .grade("x", Attempt(assessment = known, generated = Task.SelfAssessed(answer = "4")))
        assertEquals("correct LEARNER", grading.asText())
        val set = json("""{ "type": "question-set", "reading": "r", "passMark": 1,
            "questions": [{ "id": "q", "type": "self-assessed", "prompt": "?", "answer": "4" }] }""") as JsonObject
        val reading = json("""{ "readings": [{ "id": "r", "title": "R", "passages": [] }] }""") as JsonObject
        val attempt = Attempt(questions = mapOf("q" to Supplied(known)))
        assertEquals("correct ACCEPTED", Grader(courseWith(set, reading)).grade("x", attempt).asText())
    }

    /** Where the conditions have not changed the result, the result already says it. */
    @Test
    fun whatTheLearnerSaidIsRecordedIfTheResultDoesNotSayIt() {
        val judged = Grader(courseWith(json("""{ "type": "self-assessed", "answer": "4" }""") as JsonObject))
        fun recorded(attempt: Attempt, grader: Grader = judged) = grader.grade("x", attempt).answerOn(1).assessment
        val (easy, normal, hard) = listOf(Effort.NONE, Effort.NORMAL, Effort.HARD).map { SelfAssessment(true, it) }
        val changed = listOf(
            Attempt(assessment = easy, hints = 1), Attempt(assessment = normal, isDoubtful = true),
            Attempt(assessment = normal, lookedAtText = true), Attempt(assessment = hard, hints = 2),
        )
        assertEquals(changed.map { it.assessment }, changed.map { recorded(it) })
        val same = listOf(
            Attempt(assessment = easy), Attempt(assessment = hard, hints = 1),
            Attempt(assessment = SelfAssessment(false), hints = 2), Attempt(assessment = easy, isBlank = true),
        )
        assertEquals(List(same.size) { null }, same.map { recorded(it) })
        // It may have been generated.
        val made = Grader(courseWith(json("""{ "type": "generated", "generator": "g", "parameters": 1 }""") as JsonObject))
        val generated = Attempt(assessment = easy, hints = 1, generated = Task.SelfAssessed(answer = "4"))
        assertEquals(easy, recorded(generated, made))
        // No other type has one, and in a set each part already says what its question was worth.
        val written = Attempt(JsonPrimitive("right"), hints = 1, assessment = easy)
        assertEquals(null, recorded(written, Grader(courseAsking("right"))))
        val set = json("""{ "type": "question-set", "reading": "r", "passMark": 1,
            "questions": [{ "id": "q", "type": "self-assessed", "prompt": "?", "answer": "4" }] }""") as JsonObject
        val reading = json("""{ "readings": [{ "id": "r", "title": "R", "passages": [] }] }""") as JsonObject
        val questions = Attempt(hints = 1, assessment = easy, questions = mapOf("q" to Supplied(easy)))
        assertEquals(null, recorded(questions, Grader(courseWith(set, reading))))
    }

    @Test
    fun aMistakeOfTheAppIsAnError() {
        val grader = Grader(courseAsking("right"))
        assertFailsWith<IllegalArgumentException> { grader.grade("y", Attempt(JsonPrimitive("right"))) }
        assertFailsWith<IllegalArgumentException> { grader.grade("x", Attempt()) }
        assertFailsWith<IllegalArgumentException> { grader.grade("x", Attempt(JsonPrimitive("right"), hints = -1)) }
        // What the learner wrote is private, and does not go in a message.
        val message = assertFailsWith<IllegalArgumentException> {
            grader.grade("x", Attempt(JsonArray(listOf(JsonPrimitive("a secret")))))
        }.message!!
        assertTrue("secret" !in message, message)
    }

    @Test
    fun theWordThatIsPointedAt() {
        fun pointed(text: String, wrong: String, places: List<Int>) = Grader(courseWith(json(
            """{ "type": "spot-error", "text": "$text", "wrongWord": "$wrong", "correctWord": "-" }""",
        ) as JsonObject)).run { places.map { wordAt("x", it) } }
        assertEquals(
            listOf("nine Years", "nine Years", "not", null),
            pointed("nine Years, not", "nine Years", listOf(0, 6, 12, 10)),
        )
        // Of a minus sign or a dash on its own, nobody can say anything.
        assertEquals(listOf(null, "5"), pointed("es de -5 grados", "grados", listOf(6, 7)))
        // The one that changed is on its own, and the one inside `minding` is another word.
        assertEquals(listOf("minding", "in", "the"), pointed("minding in the", "in", listOf(1, 8, 11)))
        // Nobody knows where a Japanese word ends, except the one that changed.
        val japanese = "わたしはがくせいです"
        assertEquals(listOf(japanese, "がくせい", japanese), pointed(japanese, "がくせい", listOf(3, 4, 8)))
        val apart = listOf("わたしは", null, "がくせい", "です")
        assertEquals(apart, pointed("わたしは がくせい です", "がくせい", listOf(3, 4, 5, 11)))
    }

    /** They would take too long, and nobody would read them. */
    @Test
    fun thereAreNoDifferencesBetweenVeryLongTexts() {
        val short = Grader(courseAsking("right")).write("wrong ".repeat(1_000))
        assertEquals(emptyList(), short.verdict.differences)
        val long = Grader(courseAsking("right ".repeat(300))).write("wrong ".repeat(300))
        assertEquals(emptyList(), long.verdict.differences)
        val usual = Grader(courseAsking("right ".repeat(100))).write("wrong ".repeat(100))
        assertEquals(100, usual.verdict.differences.size)
    }

    /** If the text was left empty, it is recorded as blank although the app does not say it. */
    @Test
    fun anEmptyTextIsBlank() {
        val grading = Grader(courseAsking("right")).write("  ")
        assertTrue(grading.answerOn(1).isBlank)
        assertEquals(null, grading.limit)
    }
}
