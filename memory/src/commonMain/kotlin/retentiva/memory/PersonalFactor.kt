/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/. */

package retentiva.memory

import retentiva.textmap.EngineInternal
import kotlin.math.floor
import kotlin.math.sqrt

/** What the model expected of an answer, without the personal factor, and whether it was recalled. */
class Sample(val predictedRecall: Double, val isRecalled: Boolean)

/** How many of the last answers of a section are looked at. */
internal const val RECENT_ANSWERS = 200
private const val FEWEST_ANSWERS = 50
private const val LEAST_FACTOR = 0.5
private const val MOST_FACTOR = 3.0

/** How far from the average somebody is expected to be before seeing their answers. */
private const val EXPECTED_DEVIATION = 0.7

/** The golden ratio, less one. With it, each step uses one of the two numbers of the step before. */
private const val GOLDEN = 0.6180339887498949

/** If the best factor is between two of them, it stops here. */
private const val NARROWEST = 1e-8
private const val SURE = 1e-6

/** No learner is farther than this from the average: seven times as long, or as short. */
private const val FARTHEST = 2.0

/** To see how much something changes. */
private const val STEP = 0.01

/** What an answer to something that is due usually says of the factor, and how many answers that is worth. */
private const val SAID_BY_AN_ANSWER = 0.045
private const val ASSUMED_ANSWERS = 20

/**
 * How long memories last for a learner in a section, compared with the average: the factor that best explains what was
 * recalled and what was not. With few answers it is 1. It has two decimals.
 */
fun personalFactor(samples: List<Sample>, model: MemoryModel = Fsrs6()): Double {
    val usable = usableOf(samples)
    if (usable.size < FEWEST_ANSWERS) return 1.0
    return withTwoDecimals(mostLikely(usable, model, ln(LEAST_FACTOR), ln(MOST_FACTOR)))
}

/**
 * What the answers of a section say of how long memories last there for a learner, although they are few or the factor
 * is not used: the logarithm of the most likely factor, and how far from it the real one can be.
 */
@EngineInternal
class FactorEstimate internal constructor(
    val logarithm: Double,
    /** One of each three times, the real one is farther than this. */
    val deviation: Double,
    /** How far it is usually from the real one when there are as many answers as are ever looked at. */
    val usualDeviation: Double,
    /** How many answers can be used. The factor applies from [NEEDED] on. */
    val answers: Int,
) {
    companion object {
        const val NEEDED: Int = FEWEST_ANSWERS

        /** After these answers, nothing is left of the ones before. */
        const val WINDOW: Int = RECENT_ANSWERS

        /** As the engine keeps it: between its limits and with two decimals. */
        fun within(factor: Double): Double = withTwoDecimals(ln(factor.coerceIn(LEAST_FACTOR, MOST_FACTOR)))
    }
}

internal fun estimateFactor(samples: List<Sample>, model: MemoryModel): FactorEstimate {
    val usable = usableOf(samples)
    val best = if (usable.isEmpty()) 0.0 else mostLikely(usable, model, -FARTHEST, FARTHEST)
    // How much the answers would change if the factor did.
    var sum = 0.0
    for (one in usable) {
        val time = model.timesUntil(one.predictedRecall)
        fun recallWith(logarithm: Double) = model.recallAfter(time / exp(logarithm)).coerceIn(SURE, 1 - SURE)
        val recall = recallWith(best)
        val change = (recallWith(best + STEP) - recallWith(best - STEP)) / (2 * STEP)
        sum += change * change / (recall * (1 - recall))
    }
    val before = 1 / (EXPECTED_DEVIATION * EXPECTED_DEVIATION)
    val ofEach = (sum + ASSUMED_ANSWERS * SAID_BY_AN_ANSWER) / (usable.size + ASSUMED_ANSWERS)
    return FactorEstimate(
        best, sqrt(1 / (before + sum)), sqrt(1 / (before + RECENT_ANSWERS * ofEach)), usable.size,
    )
}

/** What was nearly certain says nothing. */
private fun usableOf(samples: List<Sample>) =
    samples.filter { it.predictedRecall > 0.001 && it.predictedRecall < 0.999 }

/** The logarithm of the factor that best explains some answers, between two of them. */
private fun mostLikely(usable: List<Sample>, model: MemoryModel, from: Double, to: Double): Double {
    val times = DoubleArray(usable.size) { model.timesUntil(usable[it].predictedRecall) }
    fun likelihood(logarithm: Double): Double {
        val factor = exp(logarithm)
        var sum = -(logarithm * logarithm) / (2 * EXPECTED_DEVIATION * EXPECTED_DEVIATION)
        for (n in times.indices) {
            val recall = model.recallAfter(times[n] / factor).coerceIn(SURE, 1 - SURE)
            sum += ln(if (usable[n].isRecalled) recall else 1 - recall)
        }
        return sum
    }
    // There is a single maximum, so each step leaves out the part where it cannot be.
    var low = from
    var high = to
    var left = high - GOLDEN * (high - low)
    var right = low + GOLDEN * (high - low)
    var atLeft = likelihood(left)
    var atRight = likelihood(right)
    // When both ends give the same two decimals, going on would not change them.
    while (withTwoDecimals(low) != withTwoDecimals(high) && high - low > NARROWEST) {
        if (atLeft > atRight) {
            high = right
            right = left
            atRight = atLeft
            left = high - GOLDEN * (high - low)
            atLeft = likelihood(left)
        } else {
            low = left
            left = right
            atLeft = atRight
            right = low + GOLDEN * (high - low)
            atRight = likelihood(right)
        }
    }
    return (low + high) / 2
}

private fun withTwoDecimals(logarithm: Double): Double = floor(exp(logarithm) * 100 + 0.5) / 100
