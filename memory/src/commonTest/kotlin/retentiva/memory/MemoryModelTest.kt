/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/. */

package retentiva.memory

import kotlinx.serialization.json.JsonObject
import kotlin.math.abs
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class MemoryModelTest {
    private fun assertClose(expected: Double, actual: Double, what: String, allowed: Double = 1e-15) =
        assertTrue(abs(expected - actual) <= allowed * maxOf(1e-300, abs(expected)), "$what: $actual, not $expected")

    /** The ones of the platform are only right to nearly the last digit, and so are these. */
    @Test
    fun theArithmeticIsRight() {
        val random = Random(1)
        repeat(100_000) {
            val value = kotlin.math.exp(random.nextDouble(-60.0, 60.0))
            assertClose(kotlin.math.ln(value), ln(value), "ln($value)", 4e-16)
            val near = random.nextDouble(0.5, 2.0)
            assertClose(kotlin.math.ln(near), ln(near), "ln($near)", 1e-15)
            val exponent = random.nextDouble(-60.0, 60.0)
            assertClose(kotlin.math.exp(exponent), exp(exponent), "exp($exponent)", 4e-16)
            val base = random.nextDouble(0.0001, 40_000.0)
            val power = random.nextDouble(-7.0, 7.0)
            val expected = kotlin.math.exp(power * kotlin.math.ln(base))
            assertClose(expected, pow(base, power), "$base^$power", 1.5e-14)
        }
        for (n in -20..60) {
            var power = 1.0
            repeat(abs(n)) { if (n < 0) power /= 2 else power *= 2 }
            assertClose(n * 0.6931471805599453, ln(power), "ln(2^$n)")
        }
        assertEquals(0.0, ln(1.0))
        assertEquals(1.0, exp(0.0))
        assertClose(2.718281828459045, exp(1.0), "exp(1)", 4e-16)
        assertEquals(Double.POSITIVE_INFINITY, exp(1000.0))
        assertEquals(0.0, exp(-1000.0))
        assertClose(kotlin.math.exp(700.0), exp(700.0), "exp(700)", 1e-14)
        assertClose(kotlin.math.exp(-700.0), exp(-700.0), "exp(-700)", 1e-14)
        for (wrong in listOf(0.0, -1.0, Double.NaN, Double.POSITIVE_INFINITY)) {
            assertFailsWith<IllegalArgumentException> { ln(wrong) }
        }
    }

    /** To the last digit: the same bits on every platform. The number is the one that the JVM gave. */
    @Test
    fun theArithmeticIsTheSameEverywhere() {
        val random = Random(2)
        var digest = 0L
        fun add(value: Double) { digest = digest * 31 + value.toRawBits() }
        repeat(50_000) {
            add(ln(random.nextDouble(1e-9, 1e9)))
            add(exp(random.nextDouble(-50.0, 50.0)))
            add(pow(random.nextDouble(0.001, 40_000.0), random.nextDouble(-7.0, 7.0)))
        }
        assertEquals("-7c584a9bc7464557", digest.toString(16))
    }

    private val cases = readCases("memory.json") as JsonObject
    private val model = Fsrs6()

    /** The cases come from the published formulas, written again in another language. */
    @Test
    fun theMemoryIsThatOfThePublishedFormulas() {
        for (answers in cases["answers"].asList) {
            var memory: MemoryState? = null
            for (step in answers.asList) {
                val rating = Rating.entries[step.asList[0].asInt - 1]
                val days = step.asList[1].asInt
                val (stability, difficulty) = step.asList.subList(2, 4).map { it.asNumber }
                memory = memory?.let { model.next(it, days, rating) } ?: model.first(rating)
                assertTrue(abs(stability - memory.stability) < 1e-6 + stability * 1e-9, "$answers: ${memory.stability}")
                assertTrue(abs(difficulty - memory.difficulty) < 1e-6, "$answers: ${memory.difficulty}")
                for ((n, retention) in listOf(0.9, 0.85, 0.5).withIndex()) {
                    val expected = step.asList[4 + n].asInt
                    val interval = model.interval(memory.stability, retention, 36_500)
                    assertEquals(expected, interval, "$answers at $retention")
                }
            }
        }
    }

    @Test
    fun thePersonalFactorIsTheOneThatExplainsBestWhatWasRecalled() {
        for (case in cases["factors"].asList) {
            val samples = (case as JsonObject)["samples"].asList.map { sample ->
                Sample(sample.asList[0].asNumber, sample.asList[1].asInt == 1)
            }
            // The cases look at every factor with two decimals. The best one may fall between two of them.
            val expected = case.getValue("factor").asNumber
            val factor = personalFactor(samples, model)
            assertTrue(abs(expected - factor) < 0.0101, "$factor, not $expected")
        }
        assertEquals(1.0, personalFactor(emptyList()))
    }

    /** What is known of the factor, although it does not apply yet, and how much it can be trusted. */
    @Test
    fun theFewerAnswersTheLessIsKnownOfTheFactor() {
        val model = Fsrs6()
        // Somebody whose memories last twice as long, asked when the model expects 85%.
        val recalled = model.recallAfter(model.timesUntil(0.85) / 2)
        fun estimate(answers: Int) =
            estimateFactor(List(answers) { Sample(0.85, (it + 0.5) / answers < recalled) }, model)
        val nothing = estimateFactor(listOf(Sample(0.9999, true)), model)
        assertEquals(listOf(0.0, 0.0), listOf(nothing.logarithm, nothing.answers.toDouble()))
        assertClose(0.7, nothing.deviation, "Without answers", 1e-9)
        val (few, some, many) = listOf(estimate(30), estimate(200), estimate(20_000))
        assertTrue(nothing.deviation > few.deviation && few.deviation > some.deviation, "${few.deviation}")
        assertClose(ln(2.0), many.logarithm, "With many", 0.02)
        assertTrue(some.logarithm in 0.4..0.7 && abs(some.logarithm - ln(2.0)) < some.deviation, "${some.logarithm}")
        // Two hundred are as many as are ever looked at.
        assertClose(some.usualDeviation, some.deviation, "The usual one", 0.02)
        assertTrue(abs(few.usualDeviation - some.deviation) < 0.05, "Fewer already say how it will be")
        assertTrue(some.deviation in 0.2..0.35, "${some.deviation}")
        assertEquals(listOf(0.5, 3.0, 1.23), listOf(0.1, 9.0, 1.2345).map(FactorEstimate::within))
    }

    @Test
    fun anIntervalHasLimits() {
        assertEquals(1, model.interval(0.001, 0.9, 100))
        assertEquals(100, model.interval(36_500.0, 0.5, 100))
        assertEquals(Int.MAX_VALUE, model.interval(1e9, 0.5, Int.MAX_VALUE))
        assertEquals(1.0, model.recall(5.0, 0))
        assertEquals(1.0, model.recall(5.0, -3))
        assertClose(0.9, model.recall(5.0, 5), "The stability is the days until 90%")
        assertClose(0.9, model.recallAfter(1.0), "Once the stability has passed", 1e-14)
        for (recall in listOf(0.01, 0.5, 0.7, 0.99)) {
            assertClose(recall, model.recallAfter(model.timesUntil(recall)), "There and back", 1e-13)
        }
        assertClose(model.recall(7.0, 21), model.recallAfter(3.0), "Three times the stability", 1e-14)
    }

    @Test
    fun aMemoryOutOfItsLimitsIsBroughtBack() {
        val strange = model.next(MemoryState(1e9, 50.0), 3, Rating.GOOD)
        assertTrue(strange.stability <= 36_500 && strange.difficulty in 1.0..10.0)
        val tiny = model.next(MemoryState(0.0, 0.0), 1_000_000, Rating.AGAIN)
        assertTrue(tiny.stability >= 0.001 && tiny.difficulty in 1.0..10.0)
    }
}
