/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/. */

package retentiva.plan

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import retentiva.progress.AnswerResult
import retentiva.progress.Fact
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Lowering the target after a break, and going back to the one of before. */
class TargetOfferTest {
    private val items = (0 until 60).joinToString(",") { """{"id":"i$it","section":"${"abc"[it % 3]}"}""" }

    private fun course(rules: String = "{}", section: String = "{}", inside: String = "{}") = smallCourse(
        Json.parseToJsonElement(
            """{"items":[$items],"rules":$rules,
            "sections":[{"id":"a","rules":$section},{"id":"b","parent":"a","rules":$inside},{"id":"c"}]}""",
        ) as JsonObject,
    )

    /** Somebody who learned everything, reviewed it and left. One of each two items was reviewed once more. */
    private fun abandoned(study: SmallStudy): SmallStudy {
        study.record(null, Fact.Setting.dailyMinutes(List(7) { 5 }), 1)
        for (day in listOf(1, 6, 20, 25)) for (n in 0 until 60) {
            if (day != 1 && (n % 2 == 0) == (day == 20)) continue
            study.record("course", Fact.Answer("i$n", "i$n-1", day, AnswerResult.CORRECT, milliseconds = 1), day)
        }
        return study
    }

    private fun SmallStudy.accept(changes: List<SettingOf>, day: Int) = changes.map { record(it.course, it.fact, day) }
    private fun SmallStudy.targets() = listOf(null, "a", "b", "c").map { calendars.single().targetRetentionOf(it) }
    private fun written(changes: List<SettingOf>) = changes.map { (_, fact) ->
        "${fact.section ?: "course"} ${if (fact.targetAfterCatchingUp != null) "after " else ""}${fact.value ?: "none"}"
    }

    @Test
    fun aLowerTargetIsOfferedAndThenTheOneOfBefore() {
        val study = abandoned(SmallStudy(listOf(course())))
        assertNull(study.planner.offerToLower(26))
        val day = 200
        val offer = assertNotNull(study.planner.offerToLower(day))
        assertEquals(0.8, offer.target)
        assertEquals(listOf("course 0.8", "course after \"default\""), written(offer.changes))
        assertTrue(offer.reviewsThen < offer.reviewsNow, "${offer.reviewsThen} and ${offer.reviewsNow}")
        assertEquals(emptyList(), study.planner.offerToRestore(day))
        study.accept(offer.changes, day)
        // What was said is what happens.
        assertEquals(offer.reviewsThen, study.calendars.single().dueOn(day).size)
        assertEquals(List(4) { 0.8 }, study.targets())
        assertNull(study.planner.offerToLower(day))
        // It is not offered while there are reviews waiting.
        assertEquals(emptyList(), study.planner.offerToRestore(day))
        for (item in study.calendars.single().dueOn(day + 1).map { it.item }) {
            val answer = Fact.Answer(item, "$item-1", day + 1, AnswerResult.CORRECT, milliseconds = 1)
            study.record("course", answer, day + 1)
        }
        val back = study.planner.offerToRestore(day + 1)
        assertEquals(listOf("course none"), written(back))
        val dates = study.calendars.single().states().map { it.item to it.due }.toSet()
        study.accept(back, day + 1)
        assertEquals(List(4) { 0.85 }, study.targets())
        assertEquals(dates, study.calendars.single().states().map { it.item to it.due }.toSet(), "No date moves")
        assertEquals(emptyList(), study.planner.offerToRestore(day + 1))
    }

    /** Where a higher target brings the reviews forward, all of them would be overdue again. */
    @Test
    fun theTargetOfBeforeIsNotOfferedIfItWouldMoveTheDates() {
        val rules = """{"onTargetIncrease":"reschedule"}"""
        for (course in listOf(course(rules = rules), course(section = rules))) {
            val study = abandoned(SmallStudy(listOf(course)))
            study.accept(assertNotNull(study.planner.offerToLower(200)).changes, 200)
            study.record(null, Fact.Setting.dailyMinutes(List(7) { 1000 }), 200)
            assertEquals(0, study.planner.plan(200).waiting.reviews)
            assertEquals(emptyList(), study.planner.offerToRestore(200))
        }
    }

    /** On a day off everything waits, and that says nothing: the next day with minutes does. */
    @Test
    fun aDayOffIsNotAReasonToLowerTheTarget() {
        fun offerOn(day: Int, minutes: Int, onThatDay: Int = 0): TargetOffer? {
            val study = abandoned(SmallStudy(listOf(course())))
            val all = List(7) { if (it == dayOfWeek(day)) onThatDay else minutes }
            study.record(null, Fact.Setting.dailyMinutes(all), 30)
            assertTrue(study.planner.plan(day).waiting.reviews > 0)
            return study.planner.offerToLower(day)
        }
        assertNull(offerOn(200, 1000))
        assertNotNull(offerOn(200, 5))
        assertNull(offerOn(200, 0), "Nobody studies")
    }

    /** `b` is inside `a`, and the course asks for less in it. */
    @Test
    fun aSectionThatAsksForLessKeepsItsOwn() {
        val low = """{"targetRetention":0.7}"""
        val study = abandoned(SmallStudy(listOf(course(rules = """{"targetRetention":0.9}""", inside = low))))
        study.record("course", Fact.Setting.targetRetention(0.95, "c"), 26)
        assertEquals(listOf(0.9, 0.9, 0.7, 0.95), study.targets())
        val day = 120
        val offer = assertNotNull(study.planner.offerToLower(day))
        val expected = listOf(
            "b 0.7", "b after \"default\"", "course 0.8", "course after \"default\"", "c 0.8", "c after 0.95",
        )
        assertEquals(expected, written(offer.changes))
        // Whatever is recorded of it, no target ever goes up.
        for (change in offer.changes) {
            val before = study.targets()
            study.accept(listOf(change), day)
            assertTrue(study.targets().zip(before).all { (now, then) -> now <= then }, "$change")
        }
        assertEquals(listOf(0.8, 0.8, 0.7, 0.8), study.targets())
        for (item in study.calendars.single().dueOn(day).map { it.item }) {
            study.record("course", Fact.Answer(item, "$item-1", day, AnswerResult.CORRECT, milliseconds = 1), day)
        }
        study.accept(study.planner.offerToRestore(day), day)
        assertEquals(listOf(0.9, 0.9, 0.7, 0.95), study.targets())
    }

    @Test
    fun whatTheLearnerChoosesLaterStays() {
        val study = abandoned(SmallStudy(listOf(course())))
        study.accept(assertNotNull(study.planner.offerToLower(90)).changes, 90)
        // Even with a clock that is behind, on another device.
        val log = study.history.log("course")
        val event = log.eventFor(Fact.Setting.targetRetention(0.88), 5, "another")
        study.planner.update(study.history.add("course", listOf(event)).also { study.calendars.single().update(it) })
        assertEquals(List(4) { 0.88 }, study.targets())
        study.record(null, Fact.Setting.dailyMinutes(List(7) { 1000 }), 90)
        assertEquals(emptyList(), study.planner.offerToRestore(90))
    }
}
