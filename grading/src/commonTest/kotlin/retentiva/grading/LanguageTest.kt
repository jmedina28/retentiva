/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/. */

package retentiva.grading

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import retentiva.course.AnswerKind
import retentiva.progress.AnswerResult
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class LanguageTest {
    /** A few words of English and French. */
    private object SomeWords : Language {
        private fun plain(text: String) = text.lowercase().replace("colour", "color").replace("can't", "cannot")

        override fun areEquivalent(written: String, accepted: String, asked: Asked) = plain(written) == plain(accepted)

        override fun isAnotherWord(slip: Slip, asked: Asked) = when {
            SlipKind.TYPO in slip.kinds -> slip.written.lowercase() == "poison"
            SlipKind.HYPHEN in slip.kinds -> slip.written == "its" || slip.written == "peut être"
            else -> slip.written == "a"
        }

        override val gradesTexts get() = true

        override fun gradeText(written: String, asked: Asked) = when {
            written == asked.answers[0] || "pleuvoir" in written -> TextGrading(AnswerResult.CORRECT)
            asked.answerKind == AnswerKind.DICTATION -> TextGrading(
                AnswerResult.PARTIAL, listOf(AnswerResult.CORRECT, AnswerResult.INCORRECT), "One word is wrong",
            )
            else -> TextGrading(AnswerResult.INCORRECT, listOf(AnswerResult.INCORRECT), solution = asked.answers.last())
        }
    }

    private val inFrench = """{ "rules": { "grader": "fr" } }"""

    private fun graderAsking(vararg answers: String, more: String = "", language: Language? = SomeWords) = Grader(
        courseAsking(*answers, more = more, course = inFrench), listOfNotNull(language?.let { "fr" to it }).toMap(),
    )

    private fun assertGraded(expected: String, grader: Grader, text: String) =
        assertEquals(expected, grader.write(text).run { "${result.written} ${verdict.reason}" }, text)

    @Test
    fun anEquivalentFormIsRight() {
        assertGraded("correct EQUIVALENT", graderAsking("the colour red"), "the color red")
        assertGraded("incorrect DIFFERENT", graderAsking("the colour red", language = null), "the color red green")
        // Not if what is asked for is an exact text.
        assertGraded("incorrect DIFFERENT", graderAsking("colour", more = """, "answerKind": "exact""""), "color")
    }

    /** Whoever teaches how it is written in one country can say so. */
    @Test
    fun whatTheAuthorListsGoesFirst() {
        val another = graderAsking("colour", more = """, "validButNotAsked": ["color"]""")
        assertGraded("not-asked NOT_ASKED", another, "color")
        val confusables = """, "confusables": [{ "value": "color", "meaning": "American" }]"""
        val confused = graderAsking("colour", more = confusables)
        assertGraded("incorrect CONFUSABLE", confused, "color")
        assertEquals(0, confused.write("color").verdict.confusable)
        val other = graderAsking("it may not", more = """, "validButNotAsked": ["it cannot"]""")
        assertGraded("not-asked NOT_ASKED", other, "it can't")
    }

    @Test
    fun whatLooksLikeASlipCanBeAnotherWord() {
        assertGraded("incorrect ANOTHER_WORD", graderAsking("poisson"), "poison")
        assertGraded("partial TYPO", graderAsking("poisson"), "poissson")
        assertGraded("incorrect ANOTHER_WORD", graderAsking("il va à Paris"), "il va a Paris")
        assertGraded("partial ACCENTS", graderAsking("il va à Paris"), "il va á Paris")
        assertGraded("incorrect ANOTHER_WORD", graderAsking("it's late"), "its late")
        assertGraded("incorrect ANOTHER_WORD", graderAsking("peut-être"), "peut être")
        assertGraded("partial HYPHEN", graderAsking("peut-être"), "peutêtre")
        // Another accepted answer can still be the one.
        assertGraded("partial TYPO", graderAsking("poisson", "poipson"), "poipsson")
    }

    @Test
    fun aSlipSaysWhereItIs() {
        val seen = mutableListOf<String>()
        val curious = object : Language {
            override fun isAnotherWord(slip: Slip, asked: Asked): Boolean {
                seen += "${slip.kinds} ${slip.written} ${slip.expected} (${slip.writtenText}) (${slip.expectedText})"
                seen += "${asked.exercise} ${asked.question} ${asked.gap} ${asked.answerKind} ${asked.answers}"
                return false
            }
        }
        graderAsking("Ma grand-mère arrive", language = curious).write("ma GRAND mere arive")
        assertEquals(
            listOf(
                "[HYPHEN, ACCENTS] GRAND mere grand-mère (ma GRAND mere arive) (Ma grand-mère arrive)",
                "x null null WORD [Ma grand-mère arrive]",
                "[TYPO] arive arrive (ma GRAND mere arive) (Ma grand-mère arrive)",
                "x null null WORD [Ma grand-mère arrive]",
            ),
            seen.map { it.replace("[ACCENTS, HYPHEN]", "[HYPHEN, ACCENTS]") },
        )
        seen.clear()
        val gaps = json("""{ "type": "gap-fill", "text": "[[1]] [[2]]", "gaps": [["un"], ["école", "lycée"]] }""")
        val grader = Grader(courseWith(gaps as JsonObject, json(inFrench) as JsonObject), mapOf("fr" to curious))
        grader.grade("x", Attempt(json("""["un", "ecole"]""")))
        assertEquals("x null 2 WORD [école, lycée]", seen[1])
    }

    @Test
    fun aSentenceIsGradedByTheLanguage() {
        val isSentence = """, "answerKind": "sentence""""
        val sentence = graderAsking("Il pleut.", "Il est en train de pleuvoir.", more = isSentence)
        assertGraded("correct LANGUAGE", sentence, "Il pleut.")
        assertGraded("incorrect LANGUAGE", sentence, "Il neige")
        assertGraded("incorrect BLANK", sentence, "  ")
        val verdict = sentence.write("Il neige").verdict
        assertEquals(JsonPrimitive("Il est en train de pleuvoir."), verdict.solution)
        // Only a dictation has parts.
        assertEquals(null, verdict.partResults)
        assertTrue(sentence.write("Il neige").canAppeal)
        // What is right has nothing to show, although no answer is the same.
        assertGraded("correct LANGUAGE", sentence, "Il se met à pleuvoir.")
        assertEquals(emptyList(), sentence.write("Il se met à pleuvoir.").verdict.differences)

        val dictation = graderAsking("Il pleut", more = """, "answerKind": "dictation"""")
        val grading = dictation.write("Il pleu")
        assertEquals(mapOf("1" to AnswerResult.CORRECT, "2" to AnswerResult.INCORRECT), grading.verdict.partResults)
        assertEquals(grading.verdict.partResults, grading.answerOn(1).parts)
        assertEquals("One word is wrong", grading.verdict.explanation)
        assertEquals(JsonPrimitive("Il pleut"), grading.verdict.solution)
        assertEquals(listOf("SAME", "CHANGED"), grading.verdict.differences.map { it.kind.name })
        // What is heard is what has to be written.
        assertFalse(grading.canAppeal)
    }

    /** Only the learner knows it. */
    @Test
    fun aPlugInCannotSayThatItWasEasy() {
        assertFailsWith<IllegalArgumentException> { TextGrading(AnswerResult.EASY) }
        assertFailsWith<IllegalArgumentException> { TextGrading(AnswerResult.PARTIAL, listOf(AnswerResult.EASY)) }
    }

    @Test
    fun withoutThePlugInSentencesCannotBeUsed() {
        val course = """{
            "rules": { "grader": "fr" },
            "sections": [
                { "id": "s", "name": "S", "rules": { "grader": "en" } }, { "id": "t", "name": "T", "parent": "s" }
            ],
            "items": [{ "id": "x" }, { "id": "y", "section": "t" }],
            "readings": [{ "id": "r", "title": "R", "passages": [] }],
            "exercises": [
                { "id": "y", "item": "y", "type": "short-answer", "level": "recall", "prompt": "?", "answers": ["a b"],
                  "answerKind": "sentence" },
                { "id": "z", "item": "x", "type": "external", "level": "recall", "prompt": "?", "kind": "essay" },
                { "id": "set", "item": "y", "type": "question-set", "level": "apply", "prompt": "?", "reading": "r",
                  "passMark": 1, "questions": [
                    { "id": "q", "type": "short-answer", "prompt": "?", "answers": ["c"], "answerKind": "dictation" }
                  ] }
            ]
        }"""
        val known = courseAsking("à", course = course)
        val without = Grader(known, mapOf("fr" to SomeWords))
        assertEquals(listOf("en"), without.missingLanguages)
        assertEquals(listOf(true, false, false, false), listOf("x", "y", "z", "set").map(without::canGrade))
        assertFailsWith<IllegalArgumentException> { without.grade("y", Attempt(JsonPrimitive("a b"))) }
        // A plug-in that does not grade sentences is not enough.
        val half = Grader(known, mapOf("fr" to SomeWords, "en" to object : Language {}))
        assertEquals(emptyList(), half.missingLanguages)
        assertFalse(half.canGrade("y"))
        val whole = Grader(known, mapOf("fr" to object : Language {}, "en" to SomeWords))
        assertEquals(listOf(true, true, false, true), listOf("x", "y", "z", "set").map(whole::canGrade))
        assertEquals(AnswerResult.CORRECT, whole.grade("y", Attempt(JsonPrimitive("a b"))).result)
        // Each section has its own.
        assertGraded("partial ACCENTS", whole, "a")
        assertGraded("incorrect ANOTHER_WORD", without, "a")
    }

    @Test
    fun aLanguageSaysHowDecimalsAreWritten() {
        val comma = object : Language { override val decimalSign get() = ',' }
        val number = """, "answerKind": "number""""
        assertGraded("correct ACCEPTED", graderAsking("1500", more = number, language = comma), "1.500")
        assertGraded("incorrect DIFFERENT", graderAsking("1500", more = number, language = comma), "1,500")
        // But the answers themselves go before it.
        assertGraded("correct ACCEPTED", graderAsking("1500.0", more = number, language = comma), "1,500")
    }

    @Test
    fun aGapCanNameItsQuestion() {
        val set = json("""{ "type": "question-set", "reading": "r", "passMark": 1, "questions": [
            { "id": "q", "type": "gap-fill", "prompt": "?", "text": "[[1]]", "gaps": [["colour"]] }
        ] }""") as JsonObject
        val seen = mutableListOf<Asked>()
        val language = object : Language {
            override fun areEquivalent(written: String, accepted: String, asked: Asked) = seen.add(asked)
        }
        val reading = """"readings": [{ "id": "r", "title": "R", "passages": [] }]"""
        val more = json("""{ "rules": { "grader": "fr" }, $reading }""")
        val grader = Grader(courseWith(set, more as JsonObject), mapOf("fr" to language))
        val response = JsonObject(mapOf("q" to JsonArray(listOf(JsonPrimitive("hue")))))
        assertEquals(AnswerResult.CORRECT, grader.grade("x", Attempt(response)).result)
        assertEquals(listOf("x", "q", 1), seen.first().run { listOf(exercise, question, gap) })
    }
}
