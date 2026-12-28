/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/. */

package retentiva.memory

import retentiva.textmap.EngineInternal
import kotlin.math.floor

/*
 * Exponentials and logarithms that give the same number everywhere, to the last digit.
 *
 * Java, each browser and each version of Android compute them in their own way, and the last digit changes. That is
 * enough for one day to be rounded to the next one, and then two devices with the same history would not agree. Here
 * there are only sums, products and divisions, which are the same on all of them.
 */

/** The logarithm of 2, in two parts. The first has few digits, so that multiplying it by a whole number is exact. */
private const val LN2_HIGH = 0.693147180369123816490
private const val LN2_LOW = 1.90821492927058770002e-10
private const val LN2 = 0.6931471805599453
private const val HALF_ROOT_OF_2 = 0.7071067811865476

/** Beyond these, the result does not fit in a number. */
private const val LARGEST_EXPONENT = 709.0
private const val SMALLEST_EXPONENT = -708.0

private const val TERMS_OF_LN = 23
private const val TERMS_OF_EXP = 14

/** The powers of two that are used to reach any other in a few products. */
private val POWERS = doubleArrayOf(
    2.0, 4.0, 16.0, 256.0, 65536.0, 4294967296.0, 1.8446744073709552E19, 3.402823669209385E38,
)

/** Multiplies by 2 as many times as said, or divides if it is negative. Nothing is rounded. */
private fun timesPowerOf2(value: Double, power: Int): Double {
    var result = value
    var left = if (power < 0) -power else power
    for (n in POWERS.lastIndex downTo 0) {
        val step = 1 shl n
        while (left >= step) {
            result = if (power < 0) result / POWERS[n] else result * POWERS[n]
            left -= step
        }
    }
    return result
}

/** The natural logarithm of a number greater than zero. */
@EngineInternal
fun ln(value: Double): Double {
    require(value > 0 && value < Double.POSITIVE_INFINITY) { "There is no logarithm of $value" }
    // First, a number from 0.707 to 1.414 and how many times it was multiplied by 2.
    var power = 0
    var near = value
    for (n in POWERS.lastIndex downTo 0) {
        while (near >= POWERS[n]) { near /= POWERS[n]; power += 1 shl n }
        while (near * POWERS[n] <= 1) { near *= POWERS[n]; power -= 1 shl n }
    }
    if (near < HALF_ROOT_OF_2) { near *= 2; power-- } else if (near > 2 * HALF_ROOT_OF_2) { near /= 2; power++ }
    // ln(x) = 2 (s + s³/3 + s⁵/5 + ...), with s = (x - 1) / (x + 1). From the smallest term to the largest.
    val s = (near - 1) / (near + 1)
    val square = s * s
    var sum = 0.0
    var n = TERMS_OF_LN
    while (n >= 3) {
        sum = (sum + 1.0 / n) * square
        n -= 2
    }
    return power * LN2_HIGH + (2 * s + (2 * s * sum + power * LN2_LOW))
}

/** The number e raised to another. */
@EngineInternal
fun exp(value: Double): Double {
    if (value > LARGEST_EXPONENT) return Double.POSITIVE_INFINITY
    if (value < SMALLEST_EXPONENT) return 0.0
    val power = floor(value / LN2 + 0.5).toInt()
    val rest = value - power * LN2_HIGH - power * LN2_LOW
    // e^x = 1 + x (1 + x/2 (1 + x/3 (...))). The rest is never more than 0.35, so a few terms are enough.
    var sum = 1.0
    for (n in TERMS_OF_EXP downTo 2) sum = 1 + rest * sum / n
    return timesPowerOf2(1 + rest * sum, power)
}

/** A number greater than zero raised to another. */
@EngineInternal
fun pow(base: Double, exponent: Double): Double = exp(exponent * ln(base))
