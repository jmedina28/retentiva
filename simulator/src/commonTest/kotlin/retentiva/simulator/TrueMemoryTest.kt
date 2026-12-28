/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/. */

package retentiva.simulator

import retentiva.memory.MemoryState
import retentiva.memory.Rating
import kotlin.test.Test
import kotlin.test.assertEquals

class TrueMemoryTest {
    @Test
    fun eachMemoryForgetsAndLearnsInItsWay() = runCases("memories.json") { case ->
        val memory = TrueMemory.valueOf(case["memory"].asText!!)
        val rating = case["rating"].asText?.let(Rating::valueOf)
        val days = case["days"]?.asInt
        // The difficulty is the usual one, 5, in all of them.
        val before = case["before"]?.let { MemoryState(it.asNumber, difficulty = 5.0) }
        case["recall"]?.let { assertEquals(it.asNumber, memory.recall(before!!, days!!), 1e-12) }
        case["after"]?.let {
            val after = memory.next(before!!, days!!, rating!!, case.getValue("ease").asNumber)
            assertEquals(it.asNumber, after.stability, 1e-12)
        }
        case["stability"]?.let {
            val first = memory.first(rating!!)
            assertEquals(it.asNumber, first.stability, 1e-12)
            assertEquals(case.getValue("difficulty").asNumber, first.difficulty, 1e-12)
        }
    }

    @Test
    fun someDaysAreBetterThanOthers() {
        val memory = TrueMemory.GOOD_AND_BAD_DAYS
        assertEquals(1.2722302145359667, memory.factorOf(0, 0), 1e-14)
        assertEquals(0.749522932617998, memory.factorOf(0, 1), 1e-14)
        assertEquals(0.6012085994489271, memory.factorOf(3, 7), 1e-14)
        assertEquals(1.3755790564541943, memory.factorOf(19, 299), 1e-14)
        // With the factor of that day, it lasts for 20 days, and after 40 the model says 0.846.
        val state = MemoryState(20 / 1.2722302145359667, difficulty = 5.0)
        assertEquals(0.8458846451494336, memory.recallOn(0, 0, state, 40), 1e-12)
    }

    @Test
    fun everyDayIsTheSameForTheOthers() {
        val state = MemoryState(20.0, difficulty = 5.0)
        for (memory in TrueMemory.entries - TrueMemory.GOOD_AND_BAD_DAYS) for (day in 0..50) {
            assertEquals(memory.recall(state, 9), memory.recallOn(day, 3, state, 9), "$memory")
        }
    }

    /** Only what is recalled depends on the day, and not what is learned. */
    @Test
    fun aGoodDayTeachesTheSame() {
        for (rating in Rating.entries) {
            var one = TrueMemory.AS_THE_MODEL.first(rating)
            var other = TrueMemory.GOOD_AND_BAD_DAYS.first(rating)
            assertEquals(one, other)
            for (days in listOf(1, 3, 0, 12, 40)) for (next in Rating.entries) {
                one = TrueMemory.AS_THE_MODEL.next(one, days, next, 1.3)
                other = TrueMemory.GOOD_AND_BAD_DAYS.next(other, days, next, 1.3)
                assertEquals(one, other)
            }
        }
    }
}
