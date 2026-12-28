/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/. */

package retentiva.session

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import retentiva.course.Exercise
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

class ShufflingTest {
    private fun exercise(fields: String): Exercise = courseOf(
        """{"format":1,"id":"c","name":"C","readings":[{"id":"r","title":"R","passages":[]}],"items":[{"id":"a"}],
        "exercises":[{"id":"x","item":"a","level":"recall","prompt":"?",$fields}]}""",
    ).exercises.single()

    /** The numbers of the document, so that whoever writes another program can check its own. */
    @Test
    fun theNumbersAreThoseOfTheCases() {
        val text = readProjectFile("session/src/commonTest/cases/shuffling.json")
        val cases = Json.parseToJsonElement(text) as JsonObject
        for ((text, number) in cases.getValue("numbers") as JsonObject) {
            assertEquals((number as JsonPrimitive).content, drawn(text).toString(), text)
        }
        for (one in cases.getValue("exercises") as JsonArray) {
            val case = one as JsonObject
            val fields = case.getValue("exercise").toString().removeSurrounding("{", "}")
            fun texts(name: String) = (case[name] as? JsonArray).orEmpty().map { (it as JsonPrimitive).content }
            val shown = shownOf(exercise(fields), 1_800_000_000_000, 0)
            val all = shown.options + shown.words + shown.gapOptions.flatten() + shown.rights + shown.entries +
                shown.steps
            assertEquals(texts("shown"), all, fields)
        }
    }

    /** Every order comes out nearly as often as any other, and the right option is anywhere. */
    @Test
    fun anyOrderIsAsLikelyAsAnyOther() {
        val choice = exercise(""""type":"choice","options":["a","b","c","d"],"correct":0""")
        val times = 24_000
        val orders = (0 until times).groupingBy {
            shownOf(choice, 1_800_000_000_000 + it * 997L, it % 3).options.joinToString("")
        }.eachCount()
        assertEquals(24, orders.size)
        val expected = times / 24.0
        // With 23 degrees of freedom, only one time in a thousand is it over 49.7.
        val chi = orders.values.sumOf { (it - expected) * (it - expected) / expected }
        assertTrue(chi < 49.7, "$chi: $orders")
    }

    @Test
    fun itChangesFromOneTimeToTheNextUnlessTheCourseSaysSo() {
        val options = """"options":["a","b","c","d","e","f","g","h"],"correct":0"""
        val choice = exercise(""""type":"choice",$options""")
        assertNotEquals(shownOf(choice, 1, 0).options, shownOf(choice, 1, 1).options)
        assertNotEquals(shownOf(choice, 1, 0).options, shownOf(choice, 2, 0).options)
        assertEquals(shownOf(choice, 1, 0).options, shownOf(choice, 1, 0).options)
        val kept = exercise(""""type":"choice","keepOrder":true,$options""")
        assertEquals(('a'..'h').map { "$it" }, shownOf(kept, 1, 0).options)
    }

    @Test
    fun theStepsAreNeverInTheRightOrder() {
        val order = exercise(""""type":"order","steps":["a","b"]""")
        for (start in 0..20L) assertEquals(listOf("b", "a"), shownOf(order, start, 0).steps)
    }

    @Test
    fun aWordThatFillsTwoGapsIsOfferedOnce() {
        val gaps = exercise(
            """"type":"gap-fill","text":"[[1]] [[2]] [[3]]","gaps":[["a","A"],["b"],["a"]],"distractors":["c"]""",
        )
        assertEquals(setOf("a", "b", "c"), shownOf(gaps, 1, 0).words.toSet())
        assertEquals(3, shownOf(gaps, 1, 0).words.size)
    }

    @Test
    fun eachQuestionOfASetIsShuffledOnItsOwn() {
        val questions = (1..6).joinToString(",") {
            """{"id":"q$it","type":"choice","prompt":"?","options":["a","b","c","d","e"],"correct":0}"""
        }
        val set = exercise(""""type":"question-set","reading":"r","passMark":1,"questions":[$questions]""")
        val shown = shownOf(set, 1, 0).questions
        assertEquals((1..6).map { "q$it" }, shown.keys.toList())
        assertTrue(shown.values.map { it.options }.toSet().size > 3)
    }
}
