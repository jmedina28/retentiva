/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/. */

package retentiva.grading

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import retentiva.course.Problem
import retentiva.course.readCourse
import retentiva.course.validate
import retentiva.example.Exercises
import retentiva.example.French
import retentiva.memory.ReviewCalendar
import retentiva.memory.syllabus
import retentiva.progress.AnswerResult
import retentiva.progress.History
import kotlin.test.Test
import kotlin.test.assertEquals

/** What `docs/grading.md` says is what grading does. */
class DocumentationTest {
    private val document = readProjectFile("docs/grading.md")

    /** The text between a heading and the next one. */
    private fun section(name: String) = document.substringAfter("\n### $name\n").substringBefore("\n#")

    /** A language plug-in that knows one thing. */
    private object English : Language {
        override fun areEquivalent(written: String, accepted: String, asked: Asked) =
            written == "color" && accepted == "colour"

        override fun isAnotherWord(slip: Slip, asked: Asked) = slip.written == "poison"
    }

    /** What the author has to say in each row, besides the answer, and what the engine has to find. */
    private val rows = listOf(
        "" to Reason.ACCEPTED,
        """, "validButNotAsked": ["automobile"]""" to Reason.NOT_ASKED,
        """, "nearMisses": ["voitures"]""" to Reason.NEAR_MISS,
        """, "confusables": [{ "value": "ou", "meaning": "or" }]""" to Reason.CONFUSABLE,
        "" to Reason.EQUIVALENT,
        "" to Reason.ACCENTS,
        "" to Reason.HYPHEN,
        "" to Reason.TYPO,
        """, "validButNotAsked": ["automobile"]""" to Reason.NOT_ASKED,
        "" to Reason.ANOTHER_WORD,
    )

    @Test
    fun theOrderOfTheChecks() {
        val example = Regex("""\| \d+ \| [^|]+ \| `([^`]+)` for `([^`]+)` \| `([a-z-]+)`""")
        val found = example.findAll(section("Order of checks")).toList()
        assertEquals(rows.size, found.size)
        for ((n, row) in found.withIndex()) {
            val (written, accepted, result) = row.destructured
            val (more, reason) = rows[n]
            val isGap = "nearMisses" in more
            val type = if (isGap) """"type": "gap-fill", "text": "[[1]]", "gaps": [["$accepted"]]"""
                else """"type": "short-answer", "answers": ["$accepted"]"""
            val course = courseWith(
                json("{ $type $more }") as JsonObject, json("""{ "rules": { "grader": "en" } }""") as JsonObject,
            )
            val response = if (isGap) json("""["$written"]""") else JsonPrimitive(written)
            val grading = Grader(course, mapOf("en" to English)).grade("x", Attempt(response))
            val verdict = if (isGap) grading.verdict.parts.getValue("1") else grading.verdict
            assertEquals(listOf(result, reason), listOf(grading.result.written, verdict.reason), "Row ${n + 1}")
        }
    }

    /** Whoever reads the document has to find every word that grading can say. */
    @Test
    fun everythingThatItSaysIsInTheDocument() {
        val text = document.substringAfter("\n## What grading says\n").substringBefore("\n## ")
        val reasons = Regex("""\| `([A-Z_]+)` \|""").findAll(text).map { it.groupValues[1] }.toList()
        assertEquals(Reason.entries.map { it.name }.sorted(), reasons.sorted())
        fun codes(start: String): List<String> {
            val own = text.substringAfter(start).substringBefore("\n- **").substringBefore("\n\n")
            return Regex("`([A-Z_]+)`").findAll(own).map { it.groupValues[1] }.toList()
        }
        assertEquals(Limit.entries.map { it.name }, codes("**What lowered the result,**"))
        val differences = DifferenceKind.entries.map { it.name } + LetterChange.entries.map { it.name }
        assertEquals(differences, codes("**The differences**"))
    }

    @Test
    fun theExampleInKotlinIsTheOneThatIsTested() {
        val example = readProjectFile("docs/using-the-library.md").substringAfter("```kotlin\n").substringBefore("```")
        val source = readProjectFile("grading/src/commonTest/kotlin/retentiva/example/GradingExample.kt")
        assertEquals(source.substring(source.indexOf("import kotlinx")), example)
        val history = History("s")
        val course = courseWith(
            json("""{ "type": "gap-fill", "text": "[[1]] [[2]]", "gaps": [["à"], ["deux"]] }""") as JsonObject,
            json("""{ "rules": { "grader": "fr" }, "exercises": [
                { "id": "s", "item": "x", "type": "self-assessed", "level": "recall", "prompt": "?", "answer": "a" }
            ] }""") as JsonObject,
        )
        val calendar = ReviewCalendar(history, "c", course.syllabus())
        var time = 1_800_000_000_000
        val exercises = Exercises(course, calendar) { fact ->
            calendar.update(history.add("c", listOf(calendar.eventFor(fact, ++time, "a"))))
        }
        val gaps = exercises.fillGaps("x", listOf("a", "dos"), hints = 1, day = 20_833, milliseconds = 900)
        assertEquals(listOf(Reason.ANOTHER_WORD, Reason.DIFFERENT), gaps.verdict.parts.values.map { it.reason })
        val answer = history.log("c").valid.single()
        assertEquals(listOf(false, true), listOf(setOf(2), setOf(1, 2)).map { exercises.appeal(answer, it) })
        assertEquals(AnswerResult.PARTIAL, exercises.judge("s", knewIt = true, wasHard = true, day = 20_833).result)
        exercises.courseHasChanged()
        assertEquals(3, history.log("c").valid.size)
        val sentence = courseAsking(
            "Le pain.", more = """, "answerKind": "sentence"""", course = """{ "rules": { "grader": "fr" } }""",
        )
        assertEquals(AnswerResult.CORRECT, Grader(sentence, mapOf("fr" to French)).write(" le pain").result)
    }

    private fun resultOf(answer: String, written: String, more: String = "") =
        Grader(courseAsking(answer, more = more)).write(written).result

    @Test
    fun whatIsTheSameText() {
        val text = section("What is the same text")
        val row = Regex("""\| `([^`]+)`(?:, a number in `([^`]+)`)? \| `([^`]+)` \| `([^`]+)` \|""")
        val rows = row.findAll(text).map { it.destructured }.toList()
        assertEquals(20, rows.size)
        for ((accepted, unit, same, other) in rows) {
            val more = if (unit == "") "" else """, "answerKind": "number", "unit": "$unit""""
            assertEquals(AnswerResult.CORRECT, resultOf(accepted, same, more), "$same for $accepted")
            assertEquals(AnswerResult.INCORRECT, resultOf(accepted, other, more), "$other for $accepted")
        }
        val hyphens = Regex("""\| `([^`]+)` for `([^`]+)` is `([a-z]+)` \|""").findAll(text).toList()
        assertEquals(4, hyphens.size)
        for ((written, accepted, result) in hyphens.map { it.destructured }) {
            assertEquals(result, resultOf(accepted, written).written, "$written for $accepted")
        }
        assertEquals(AnswerResult.CORRECT, resultOf("sin x - cos x", "sin x cos x"))
        assertEquals(AnswerResult.INCORRECT, resultOf("sin x − cos x", "sin x cos x"))
        assertEquals(AnswerResult.CORRECT, resultOf("Straße", "STRASSE", """, "answerKind": "exact""""))
    }

    @Test
    fun whatIsNotATypingError() {
        val words = Regex("`([^`]+)`").findAll(section("Typing errors")).map { it.groupValues[1] }.toList()
        assertEquals(
            listOf(
                "casa", "cosa", "three", "tree", "legal", "ilegal", "gata", "gato", "gatas", "XVII", "XVIII", "XVIIe",
                "XVIIIe", "junio", "julio", "confusables",
            ),
            words,
        )
        val pairs = listOf(
            "casa" to "cosa", "three" to "tree", "XVIII" to "XVII", "legal" to "ilegal",
            "gata" to "gato", "gata" to "gatas", "XVIIIe" to "XVIIe",
        )
        for ((one, other) in pairs) assertEquals(AnswerResult.INCORRECT, resultOf(one, other), "$one and $other")
        assertEquals(AnswerResult.PARTIAL, resultOf("julio", "junio"))
        val listed = """, "confusables": [{ "value": "junio", "meaning": "m" }]"""
        assertEquals(AnswerResult.INCORRECT, resultOf("julio", "junio", listed))
    }

    @Test
    fun theNumbers() {
        val text = section("Numbers")
        val same = listOf(
            "07" to "7", "12 000" to "12000", "1,234,567" to "1234567", "3,14" to "3.14", "12-5-1978" to "12/05/1978",
        )
        for ((one, other) in same) {
            assertEquals(true, "`$one`" in text, "The document does not have $one")
            for (kind in listOf("word", "number")) {
                assertEquals(AnswerResult.CORRECT, resultOf(other, one, """, "answerKind": "$kind""""), "$one, $kind")
            }
            assertEquals(AnswerResult.INCORRECT, resultOf(other, one, """, "answerKind": "exact""""), "$one, exact")
        }
        for (other in listOf("1000", "1")) assertEquals(AnswerResult.INCORRECT, resultOf(other, "1.000"))
        assertEquals(AnswerResult.CORRECT, resultOf("1.000", "1.000"))
    }

    /** An accepted answer that somebody lists as wrong too is an error, so grading never has to choose. */
    @Test
    fun aCourseDoesNotContradictItself() {
        val text = """{ "format": 1, "id": "c", "name": "C", "items": [{ "id": "x" }], "exercises": [{
            "id": "x", "item": "x", "type": "short-answer", "level": "recall", "prompt": "?", "answers": ["la mer"],
            "validButNotAsked": ["La  mer"]
        }] }"""
        assertEquals(1, validate(readCourse(text), forPublication = false).map(Problem::message).size)
    }
}
