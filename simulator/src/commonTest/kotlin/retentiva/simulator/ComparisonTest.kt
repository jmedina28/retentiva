/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/. */

package retentiva.simulator

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ComparisonTest {
    /** Only what is remembered matters in most of these. */
    private fun outcomes(vararg remembered: Double) =
        remembered.map { Outcome(it, 0.0, 0.0, 0.0, null, 0.0, 0.0, 0.0, 0.0) }

    @Test
    fun anAverageHasAnError() {
        val average = averageOf(listOf(1.0, 2.0, 3.0))
        assertEquals(2.0, average.mean)
        // The root of (1 + 0 + 1) / 3 / 2.
        assertEquals(0.5773502691896257, average.error, 1e-15)
        assertEquals(Average(4.0, 0.0), averageOf(listOf(4.0, 4.0)))
        assertEquals(Average(4.0, Double.POSITIVE_INFINITY), averageOf(listOf(4.0)))
    }

    /** Each person is compared with themselves: 10% more and 30% more, and not 220 with 200. */
    @Test
    fun theAdvantageIsThatOfEachPerson() {
        val comparison = Comparison(
            first = outcomes(100.0, 10.0), second = outcomes(110.0, 13.0),
            firstMistaken = outcomes(90.0, 9.0), secondMistaken = outcomes(55.0, 6.5),
        )
        assertEquals(20.0, comparison.advantage.mean, 1e-12)
        assertEquals(10.0, comparison.advantage.error, 1e-12)
        assertEquals(-10.0, comparison.mistakeInFirst.mean, 1e-12)
        assertEquals(-50.0, comparison.mistakeInSecond.mean, 1e-12)
        assertEquals(Average(0.0, 0.0), advantageOf(outcomes(0.0, 0.0), outcomes(0.0, 0.0)))
    }

    @Test
    fun aCaseCountsIfTheWrongRuleLosesInBothWays() {
        val people = outcomes(100.0, 100.0, 100.0, 100.0)
        fun counts(first: List<Outcome>, second: List<Outcome>) = Comparison(people, people, first, second).counts
        val clearly = outcomes(97.0, 98.0, 97.0, 98.0)
        val hardly = outcomes(99.2, 99.2, 99.2, 99.2)
        // It loses 1.5%, with an error of 0.87.
        val byChance = outcomes(97.0, 100.0, 97.0, 100.0)
        // It loses 2.5%, with an error of 0.87.
        val notByChance = outcomes(96.0, 99.0, 96.0, 99.0)
        assertTrue(counts(clearly, clearly))
        assertTrue(counts(clearly, notByChance))
        assertFalse(counts(clearly, hardly))
        assertFalse(counts(hardly, clearly))
        assertFalse(counts(clearly, byChance))
        assertFalse(counts(byChance, clearly))
        assertFalse(counts(clearly, people))
        assertFalse(counts(clearly, outcomes(103.0, 103.0, 103.0, 103.0)))
        assertTrue(counts(clearly, outcomes(98.5, 98.5, 98.5, 98.5)))
    }

    /** With a single person nobody knows what is due to chance. */
    @Test
    fun onePersonIsNotEnough() {
        val one = outcomes(100.0)
        assertFalse(Comparison(one, one, outcomes(50.0), outcomes(50.0)).counts)
    }

    @Test
    fun theOtherMeasuresAreAveraged() {
        val one = Outcome(1.0, 2.0, 3.0, 4.0, 5.0, 6.0, 7.0, 8.0, 9.0)
        val other = Outcome(3.0, 6.0, 9.0, 12.0, 15.0, 18.0, 21.0, 24.0, 27.0)
        assertEquals(Outcome(2.0, 4.0, 6.0, 8.0, 10.0, 12.0, 14.0, 16.0, 18.0), averagesOf(listOf(one, other)))
        // Who had nothing to review does not count as somebody who failed everything.
        assertEquals(5.0, averagesOf(listOf(one, other.copy(recalled = null))).recalled)
        assertNull(averagesOf(listOf(one.copy(recalled = null))).recalled)
        assertFailsWith<IllegalArgumentException> { averagesOf(emptyList()) }
    }

    /** The four studies of each person end in their place. */
    @Test
    fun theSamePeopleDoBoth() {
        val people = List(3) { Person(it + 5, TrueMemory.WEAKER, Habits(minutes = 10.0)) }
        val comparison = compare(ONLY_THE_MODEL, FIXED_STEPS, people, days = 40, items = 200)
        fun each(way: Way) = people.map { study(it, way, 40, 200).outcome }
        assertEquals(each(ONLY_THE_MODEL), comparison.first)
        assertEquals(each(FIXED_STEPS), comparison.second)
        assertEquals(each(ONLY_THE_MODEL.copy(isMistaken = true)), comparison.firstMistaken)
        assertEquals(each(FIXED_STEPS.copy(isMistaken = true)), comparison.secondMistaken)
        assertFailsWith<IllegalArgumentException> { compare(ONLY_THE_MODEL, FIXED_STEPS, emptyList(), 40, 200) }
    }

    @Test
    fun aWayIsAsGoodAsItself() {
        val people = List(2) { Person(it, TrueMemory.GOOD_AND_BAD_DAYS) }
        val comparison = compare(ONLY_THE_MODEL, ONLY_THE_MODEL.copy(name = "again"), people, days = 20, items = 100)
        assertEquals(Average(0.0, 0.0), comparison.advantage)
        assertEquals(comparison.mistakeInFirst, comparison.mistakeInSecond)
    }
}
