/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/. */

package retentiva.grading

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import retentiva.progress.AnswerResult
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlin.time.measureTime

/** Answers and courses that were made to block the app. */
class HostileAnswersTest {
    /** Far more than what any of them takes, because the computer can be busy. */
    private val limit: Duration = 10.seconds

    private fun assertQuick(what: String, grader: Grader, response: JsonElement, result: AnswerResult? = null) {
        val time = measureTime {
            val grading = grader.grade("x", Attempt(response))
            grading.verdict.differences
            if (result != null) assertEquals(result, grading.result, what)
        }
        if (time > 200.milliseconds) println("$what: $time")
        assertTrue(time < limit, "$what takes $time")
    }

    private fun longTexts(size: Int) = mapOf(
        "a letter" to "a".repeat(size), "words" to "ab ".repeat(size / 3), "spaces" to " ".repeat(size),
        "accents" to "a" + "\u0301\u0300".repeat(size / 2), "loose accents" to " \u0301".repeat(size / 2),
        "hyphens" to "a-".repeat(size / 2), "only hyphens" to "-".repeat(size), "apostrophes" to "a'".repeat(size / 2),
        "digits" to "1".repeat(size), "thousands" to "1" + ".000".repeat(size / 4), "a list" to "1,".repeat(size / 2),
        "numbers" to "1 ".repeat(size / 2), "signs" to "+".repeat(size), "asterisks" to "*a".repeat(size / 2),
        "half characters" to HALF.repeat(size), "whole characters" to "\ud83d\ude00".repeat(size / 2),
        "Korean" to "각".repeat(size), "invisible" to "\u200b".repeat(size), "periods" to "a.".repeat(size / 2),
        "raised digits" to "²".repeat(size), "exponents" to "^2".repeat(size / 2), "initials" to "a. ".repeat(size / 3),
        "dates" to "1/1/2000 ".repeat(size / 9), "minus signs" to "- ".repeat(size / 2),
        "variables" to "a - ".repeat(size / 4),
        "Chinese with spaces" to "中 ".repeat(size / 2), "dots" to "ab·".repeat(size / 3),
        "strokes" to "=" + "\u0338".repeat(size), "decimals" to "1.5 ".repeat(size / 4),
    )

    @Test
    fun aVeryLongAnswer() {
        val short = Grader(courseAsking("the House of Representatives", "Congress"))
        for ((what, text) in longTexts(1_000_000)) assertQuick(what, short, JsonPrimitive(text), AnswerResult.INCORRECT)
    }

    /** The answer that is asked for can be long too. */
    @Test
    fun aVeryLongAnswerToALongOne() {
        val texts = longTexts(30_000)
        // A course cannot ask for something that nobody sees, or for half of a character.
        for ((what, text) in texts - listOf("spaces", "invisible", "loose accents", "half characters")) {
            val grader = Grader(courseAsking(text.reversed() + "b", text))
            assertQuick("the same, $what", grader, JsonPrimitive(text), AnswerResult.CORRECT)
            assertQuick("almost the same, $what", grader, JsonPrimitive(text.dropLast(3) + "xyz"))
            assertQuick("another, $what", grader, JsonPrimitive(texts.getValue("words")))
        }
    }

    @Test
    fun manyAnswers() {
        val answers = Array(10_000) { "answer number $it, with some more words" }
        val grader = Grader(courseAsking(*answers))
        assertQuick("many answers", grader, JsonPrimitive("answer number x, with some more words"))
        assertQuick("the last one", grader, JsonPrimitive(answers.last()), AnswerResult.CORRECT)
    }

    private fun list(texts: List<String>) = JsonArray(texts.map(::JsonPrimitive))

    @Test
    fun manyParts() {
        // A course with more than these has a problem.
        val texts = List(1_000) { "step $it" }
        val order = JsonObject(mapOf("type" to JsonPrimitive("order"), "steps" to list(texts)))
        assertQuick("steps", Grader(courseWith(order)), list(texts.reversed()), AnswerResult.INCORRECT)
        val left = JsonPrimitive("a")
        val pairs = JsonArray(texts.map { JsonObject(mapOf("left" to left, "right" to JsonPrimitive(it))) })
        val match = JsonObject(mapOf("type" to JsonPrimitive("match"), "pairs" to pairs))
        assertQuick("pairs", Grader(courseWith(match)), list(texts.reversed()), AnswerResult.CORRECT)
        val gaps = JsonObject(mapOf(
            "type" to JsonPrimitive("gap-fill"), "gaps" to JsonArray(texts.map { list(listOf(it)) }),
            "text" to JsonPrimitive(texts.indices.joinToString(" ") { "[[${it + 1}]]" }),
        ))
        assertQuick("gaps", Grader(courseWith(gaps)), list(texts), AnswerResult.CORRECT)
        val words = List(10_000) { "option $it" }
        val options = JsonObject(mapOf(
            "type" to JsonPrimitive("choice"), "options" to list(words),
            "correctOptions" to JsonArray(words.indices.map(::JsonPrimitive)),
        ))
        assertQuick("options", Grader(courseWith(options)), list(words.reversed()), AnswerResult.CORRECT)
        val questions = JsonArray(texts.map { id ->
            JsonObject(mapOf(
                "id" to JsonPrimitive(id), "type" to JsonPrimitive("true-false"), "prompt" to JsonPrimitive("?"),
                "statement" to JsonPrimitive("s"), "isTrue" to JsonPrimitive(true),
            ))
        })
        val set = JsonObject(mapOf(
            "type" to JsonPrimitive("question-set"), "reading" to JsonPrimitive("r"), "questions" to questions,
            "passMark" to JsonPrimitive(texts.size),
        ))
        val more = json("""{ "readings": [{ "id": "r", "title": "R", "passages": [] }] }""") as JsonObject
        val all = JsonObject(texts.associateWith { JsonPrimitive(true) })
        assertQuick("questions", Grader(courseWith(set, more)), all, AnswerResult.CORRECT)
    }

    @Test
    fun aLongTextWithAChangedWord() {
        val task = JsonObject(mapOf(
            "type" to JsonPrimitive("spot-error"), "text" to JsonPrimitive("a b ".repeat(20_000) + "b c"),
            "wrongWord" to JsonPrimitive("b c"), "correctWord" to JsonPrimitive("d"),
        ))
        val grader = Grader(courseWith(task))
        assertQuick("a changed word", grader, JsonPrimitive("b"), AnswerResult.INCORRECT)
        val time = measureTime { grader.wordAt("x", 79_990) }
        assertTrue(time < limit, "Pointing at a word takes $time")
    }

    /** Half of a character is saved in another way, and the answer has to be worth the same afterwards. */
    @Test
    fun halfACharacter() {
        val grader = Grader(courseAsking("caf\ufffd", "\ud83d\ude00"))
        assertEquals(AnswerResult.CORRECT, grader.write("caf$HALF").result)
        assertEquals(AnswerResult.CORRECT, grader.write("\ud83d\ude00").result)
        assertEquals(AnswerResult.INCORRECT, grader.write(0xDE00.toChar() + HALF).result)
    }
}
