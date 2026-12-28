/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/. */

package retentiva.simulator

import retentiva.course.Course
import retentiva.course.Rules
import retentiva.course.Schedule
import java.util.Locale
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class ProgramTest {
    private fun report(vararg arguments: String) = buildList { report(arguments.toList(), ::add) }

    @Test
    fun rulesAreWrittenInOneLine() {
        assertEquals(Rules(), rulesFrom(""))
        assertEquals(ONLY_THE_MODEL.rules, rulesFrom("targetRetention:0.9,personalize:false,balanceWorkload:false"))
        assertEquals(Rules(schedule = Schedule.Steps(listOf(1, 2, 40))), rulesFrom("schedule:1-2-40"))
    }

    @Test
    fun aWayCanHaveThePlanOfTheEngine() {
        val course = Course(format = 1, id = "c", name = "C", items = emptyList(), exercises = emptyList())
        val (usual, engine) = listOf("targetRetention:0.9", "engine,targetRetention:0.9,introduced").map(::wayFrom)
        assertEquals(usual.rules, engine.rules)
        assertEquals(listOf(false, true), listOf(usual, engine).map { it.areIntroduced })
        assertTrue(usual.plan(course) is DueAndFits && engine.plan(course) is EnginePlan)
    }

    @Test
    fun whatIsNotUnderstoodIsSaid() {
        val wrong = listOf(
            "first=targetRetention:90", "first=targetRetention:1", "first=targetRetention:0.4", "first=personalize:no",
            "first=schedule:2-1", "first=schedule:0-1", "first=schedule:1-1", "first=schedule:", "second=grader:any",
            "memory=NONE", "situation=none", "people=1", "people=some", "person=3",
        )
        for (one in wrong) {
            val printed = mutableListOf<String>()
            assertFailsWith<IllegalArgumentException>(one) {
                report(listOf("memory=WEAKER", "situation=short", "people=2", one), printed::add)
            }
            assertEquals(emptyList(), printed, "It is said before anybody studies: $one")
        }
    }

    @Test
    fun theTableHasTwoLinesForEachCase() {
        val lines = report("memory=WEAKER", "situation=short", "people=2", "second=targetRetention:0.8")
        assertEquals(listOf("first:  the model at 90%", "second: targetRetention:0.8"), lines.take(2))
        val cases = lines.dropWhile { !it.startsWith("memory") }.drop(1)
        assertEquals(3, cases.size)
        assertTrue(cases[0].startsWith("WEAKER             short      first"), cases[0])
        assertTrue(cases[1].trimStart().startsWith("second"), cases[1])
        val counts = !cases[1].endsWith("does not count")
        assertEquals("\n${if (counts) 1 else 0} of the 1 cases count.", cases[2])
        // Both ways have the same measures, and only the second an advantage.
        val people = List(2) { Person(it, TrueMemory.WEAKER, Habits(minutes = 10.0)) }
        val way = Way("another", rulesFrom("targetRetention:0.8"))
        val comparison = compare(ONLY_THE_MODEL, way, people, days = 200, items = 600)
        val advantage = with(comparison.advantage) { "%+.1f +-%.1f".format(Locale.ROOT, mean, error) }
        assertTrue(advantage in cases[1] && advantage !in cases[0], cases[1])
        assertEquals(comparison.counts, counts)
    }
}
