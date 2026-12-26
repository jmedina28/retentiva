/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/. */

package retentiva.memory

import retentiva.course.AfterLastStep
import retentiva.course.OnTargetIncrease
import retentiva.course.OptionalPractice
import retentiva.course.SameDayRepeat
import retentiva.course.Struggling
import retentiva.course.readCourse
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class SyllabusTest {
    private fun syllabusOf(rest: String): Syllabus {
        val exercise = """{"id": "p-1", "item": "p", "type": "self-assessed", "level": "recall", "prompt": "?",
            "answer": "!"}"""
        val course = """{"format": 1, "id": "c", "name": "C", $rest, "exercises": [$exercise]}"""
        return readCourse(course).course!!.syllabus()
    }

    private val every = """"targetRetention": 0.9, "schedule": [2, 5], "afterLastStep": "stop", "maxIntervalDays": 90,
        "retryPartialNextDay": true, "balanceWorkload": false, "personalize": false,
        "onTargetIncrease": "reschedule", "sameDayRepeat": "ignore", "optionalPractice": "failures-only",
        "struggling": {"failures": 4, "days": 6}"""
    private val everyRule = ScheduleRules(
        0.9, listOf(2, 5), AfterLastStep.STOP, 90, retryPartialNextDay = true, balanceWorkload = false,
        personalize = false, OnTargetIncrease.RESCHEDULE, SameDayRepeat.IGNORE, OptionalPractice.FAILURES_ONLY,
        Struggling(4, 6),
    )

    @Test
    fun aCourseWithoutRulesHasThoseOfTheDocument() {
        val syllabus = syllabusOf(""""items": [{"id": "p"}]""")
        assertEquals(ScheduleRules(), syllabus.rulesOf(null))
        assertEquals(
            ScheduleRules(
                0.85, null, AfterLastStep.REPEAT, 36_500, retryPartialNextDay = false, balanceWorkload = true,
                personalize = true, OnTargetIncrease.KEEP_DATES, SameDayRepeat.FAILURES_ONLY,
                OptionalPractice.COUNT, null,
            ),
            ScheduleRules(),
        )
        assertEquals(SyllabusItem(), syllabus.find("p"))
        assertNull(syllabus.find("q"))
        assertEquals(ScheduleRules(), syllabus.rulesOf("a section that does not exist"))
    }

    /** Each section only says what it changes. The rest comes from the one that contains it, or from the course. */
    @Test
    fun aSectionTakesTheRulesOfTheOnesThatContainIt() {
        val syllabus = syllabusOf(
            """"rules": {$every}, "sections": [
            {"id": "inner", "name": "I", "parent": "outer", "rules": {"maxIntervalDays": 30}},
            {"id": "outer", "name": "O", "rules": {"targetRetention": 0.8123456789, "maxIntervalDays": 60}},
            {"id": "adaptive", "name": "A", "parent": "outer", "rules": {"schedule": "adaptive"}},
            {"id": "plain", "name": "P"}], "items": [{"id": "p", "section": "inner"}]""",
        )
        assertEquals(everyRule, syllabus.rulesOf(null))
        assertEquals(everyRule, syllabus.rulesOf("plain"))
        // With the decimals that the history can keep.
        val outer = everyRule.copy(targetRetention = 0.812346, maxIntervalDays = 60)
        assertEquals(outer, syllabus.rulesOf("outer"))
        assertEquals(outer.copy(maxIntervalDays = 30), syllabus.rulesOf("inner"))
        assertEquals(outer.copy(steps = null), syllabus.rulesOf("adaptive"))
        assertEquals(listOf("outer", null), listOf("inner", "outer").map(syllabus::parentOf))
        val inside = listOf("inner", "outer", "plain").map(syllabus::itemsIn)
        assertEquals(listOf(listOf("p"), listOf("p"), emptyList()), inside)
        assertEquals(listOf("p"), syllabus.itemsIn(null))
        assertEquals("inner", syllabus.find("p")!!.section)
    }

    @Test
    fun aRevisionReachesTheItemsThatComeFromTheRevisedText() {
        fun validSince(kind: String): List<String?> {
            val syllabus = syllabusOf(
                """"version": "2027-01-15", "readings": [{"id": "r", "title": "R",
                "passages": [{"id": "c1", "text": "One."}, {"id": "c2", "text": "Two."}]}],
                "changes": [{"id": "x", "kind": "$kind", "since": "2027-01-10", "reading": "r",
                "passages": [{"id": "c1", "before": "Another."}]}],
                "items": [{"id": "without", "reading": "r"}, {"id": "empty", "reading": "r", "passages": []},
                {"id": "first", "reading": "r", "passages": ["c1"]},
                {"id": "second", "reading": "r", "passages": ["c2"]}]""",
            )
            return listOf("without", "empty", "first", "second").map { syllabus.find(it)!!.validSince }
        }
        assertEquals(listOf("2027-01-10", "2027-01-10", "2027-01-10", null), validSince("revision"))
        assertEquals(listOf(null, null, null, null), validSince("correction"))
    }

    @Test
    fun anItemSaysWhetherItIsAskedAndShown() {
        val syllabus = syllabusOf(
            """"sections": [{"id": "s", "name": "S", "rules": {"introduceFirst": false}}],
            "readings": [{"id": "r", "title": "R", "passages": [{"id": "1", "text": "One."}]}],
            "items": [{"id": "p", "introduction": {"text": "P"}, "retired": true}, {"id": "q", "reading": "r"},
            {"id": "s", "section": "s", "introduction": {"text": "S"}}]""",
        )
        assertEquals(SyllabusItem(isShownFirst = true, isRetired = true), syllabus.find("p"))
        assertEquals(SyllabusItem(), syllabus.find("q"))
        assertEquals(SyllabusItem(section = "s"), syllabus.find("s"))
        assertEquals(listOf("q"), syllabus.itemsOf("r"))
        assertEquals(emptyList(), syllabus.itemsOf("another"))
    }
}
