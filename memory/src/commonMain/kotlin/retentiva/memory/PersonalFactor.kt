/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/. */

package retentiva.memory

import kotlin.math.floor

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

/**
 * How long memories last for a learner in a section, compared with the average: the factor that best explains what was
 * recalled and what was not. With few answers it is 1. It has two decimals.
 */
fun personalFactor(samples: List<Sample>, model: MemoryModel = Fsrs6()): Double {
    // What was nearly certain says nothing.
    val usable = samples.filter { it.predictedRecall > 0.001 && it.predictedRecall < 0.999 }
    if (usable.size < FEWEST_ANSWERS) return 1.0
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
    var low = ln(LEAST_FACTOR)
    var high = ln(MOST_FACTOR)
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
    return withTwoDecimals((low + high) / 2)
}

private fun withTwoDecimals(logarithm: Double): Double = floor(exp(logarithm) * 100 + 0.5) / 100
