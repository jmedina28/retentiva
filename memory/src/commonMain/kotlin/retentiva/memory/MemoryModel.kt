/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/. */

package retentiva.memory

import kotlin.math.floor

/** How well something was recalled, as the memory model receives it. */
enum class Rating { AGAIN, HARD, GOOD, EASY }

/** What a model knows about an item. */
data class MemoryState(
    /** The days it takes for the probability of recall to fall to 90%. */
    val stability: Double,
    /** How much it resists gaining stability. */
    val difficulty: Double,
)

/**
 * A model of memory. Another one can take the place of [Fsrs6], and everything is computed again from the history.
 *
 * It has to give the same numbers on every device, to the last digit. What Java, Android and the browsers compute with
 * `exp`, `log` or `pow` is not the same on all of them.
 */
interface MemoryModel {
    /** Its name and its version. It is stored with each date that it decides. */
    val name: String

    /** The memory after the first answer. */
    fun first(rating: Rating): MemoryState

    /** The memory after an answer given [days] days after the one before. */
    fun next(before: MemoryState, days: Int, rating: Rating): MemoryState

    /** The probability of recall [days] days after the last answer. */
    fun recall(stability: Double, days: Int): Double

    /** The days until the probability of recall falls to [retention]: a whole number, from 1 to [longest]. */
    fun interval(stability: Double, retention: Double, longest: Int): Int

    /** The probability of recall once [times] times the stability have passed: 0.9 with 1. */
    fun recallAfter(times: Double): Double

    /** The opposite: how many times the stability have passed when the probability of recall is [recall]. */
    fun timesUntil(recall: Double): Double
}

/**
 * FSRS-6, with its published default parameters. The formulas are those of
 * https://github.com/open-spaced-repetition/awesome-fsrs/wiki/The-Algorithm
 */
class Fsrs6 : MemoryModel {
    override val name: String get() = NAME

    private val w = doubleArrayOf(
        0.212, 1.2931, 2.3065, 8.2956, 6.4133, 0.8334, 3.0194, 0.001, 1.8722, 0.1666, 0.796, 1.4835, 0.0614, 0.2629,
        1.6483, 0.6014, 1.8729, 0.5425, 0.0912, 0.0658, 0.1542,
    )
    private val decay = -w[20]
    private val factor = pow(0.9, 1 / decay) - 1

    private val firstStates = Rating.entries.map {
        MemoryState(w[it.ordinal].coerceIn(LEAST_STABLE, MOST_STABLE), firstDifficulty(it).coerceIn(1.0, 10.0))
    }
    private val growth = exp(w[8])
    private val sameDayLimit = exp(w[17] * w[18])

    override fun first(rating: Rating): MemoryState = firstStates[rating.ordinal]

    override fun next(before: MemoryState, days: Int, rating: Rating): MemoryState {
        val s = before.stability.coerceIn(LEAST_STABLE, MOST_STABLE)
        val d = before.difficulty.coerceIn(1.0, 10.0)
        val stability = when {
            days <= 0 -> afterTheSameDay(s, rating)
            rating == Rating.AGAIN -> afterForgetting(s, d, days)
            else -> afterRecalling(s, d, days, rating)
        }
        return MemoryState(stability, nextDifficulty(d, rating))
    }

    override fun recall(stability: Double, days: Int): Double =
        pow(1 + factor * maxOf(0, days) / stability, decay)

    override fun interval(stability: Double, retention: Double, longest: Int): Int {
        val days = floor(stability / factor * (pow(retention, 1 / decay) - 1) + 0.5)
        return if (days >= longest) longest else maxOf(1, days.toInt())
    }

    override fun recallAfter(times: Double): Double = pow(1 + factor * times, decay)

    override fun timesUntil(recall: Double): Double = (pow(recall, 1 / decay) - 1) / factor

    /** The grade of the published formulas, from 1 to 4. */
    private val Rating.grade get() = ordinal + 1

    private fun firstDifficulty(rating: Rating) = w[4] - exp((rating.grade - 1) * w[5]) + 1

    private fun nextDifficulty(d: Double, rating: Rating): Double {
        val change = -w[6] * (rating.grade - 3)
        val damped = d + change * (10 - d) / 9
        return (w[7] * firstDifficulty(Rating.EASY) + (1 - w[7]) * damped).coerceIn(1.0, 10.0)
    }

    private fun afterRecalling(s: Double, d: Double, days: Int, rating: Rating): Double {
        val grows = growth * (11 - d) * pow(s, -w[9]) * (exp((1 - recall(s, days)) * w[10]) - 1) *
            (if (rating == Rating.HARD) w[15] else 1.0) * (if (rating == Rating.EASY) w[16] else 1.0)
        return (s * (1 + grows)).coerceIn(LEAST_STABLE, MOST_STABLE)
    }

    private fun afterForgetting(s: Double, d: Double, days: Int): Double {
        val left = w[11] * pow(d, -w[12]) * (pow(s + 1, w[13]) - 1) * exp((1 - recall(s, days)) * w[14])
        return minOf(maxOf(s / sameDayLimit, LEAST_STABLE), left.coerceIn(LEAST_STABLE, MOST_STABLE))
    }

    private fun afterTheSameDay(s: Double, rating: Rating): Double {
        val change = pow(s, -w[19]) * exp(w[17] * (rating.grade - 3 + w[18]))
        return (s * if (rating == Rating.AGAIN) change else maxOf(change, 1.0)).coerceIn(LEAST_STABLE, MOST_STABLE)
    }

    companion object {
        const val NAME: String = "fsrs-6"
        private const val LEAST_STABLE = 0.001
        private const val MOST_STABLE = 36_500.0
    }
}
