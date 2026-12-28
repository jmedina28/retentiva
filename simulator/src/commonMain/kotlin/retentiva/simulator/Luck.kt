/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/. */

package retentiva.simulator

import retentiva.memory.exp
import retentiva.memory.ln
import retentiva.memory.pow

/*
 * The luck of each learner. It comes from the person, the item and how many times it has been reviewed, and not from
 * the order in which things are asked. So two ways of studying are tried with the same luck, and what changes is due to
 * them.
 */

/** In place of the item, for the luck of a whole day. */
internal const val NO_ITEM = -1

/** What a number is drawn for. */
internal enum class Draw(val number: Int) {
    RESULT(0),

    /** The two numbers of a normal deviate. */
    DISTANCE(1), DIRECTION(2),
    HARD(4),
    MISTAKE(5),
}

/** From 0 to 1, without reaching it: always the same number for the same question. */
internal fun luck(person: Int, item: Int, times: Int, draw: Draw = Draw.RESULT): Double {
    val seed = (person + 1) * 2_654_435_761L.toInt() xor (item + 1) * 1_597_334_677 xor
        (times + 1) * 3_812_015_801L.toInt() xor (draw.number + 1) * 958_282_549
    // The first number of the generator called mulberry32.
    val state = seed + 0x6D2B79F5
    val once = (state xor (state ushr 15)) * (state or 1)
    val twice = (once + (once xor (once ushr 7)) * (once or 61)) xor once
    return (twice xor (twice ushr 14)).toUInt().toDouble() / 4_294_967_296.0
}

/** The logarithm of zero does not exist. */
private const val LEAST_LUCK = 1e-12

/** A number of a standard normal: around 0, and two of each three times from -1 to 1. */
internal fun normalLuck(person: Int, item: Int, times: Int): Double {
    val distance = root(-2 * ln(maxOf(luck(person, item, times, Draw.DISTANCE), LEAST_LUCK)))
    return distance * cosineOfTurns(luck(person, item, times, Draw.DIRECTION))
}

/** How much longer or shorter an item lasts for a person: for one of each three, over 1.5 times or under 0.67. */
internal fun easeOf(person: Int, item: Int): Double = exp(0.4 * normalLuck(person, item, 0))

internal fun root(value: Double): Double = if (value == 0.0) 0.0 else pow(value, 0.5)

private const val HALF_PI = 1.5707963267948966
private const val LAST_FACTOR = 22

/** The cosine of an angle, in turns from 0 to 1, with sums and products only, so that it is the same everywhere. */
internal fun cosineOfTurns(turns: Double): Double {
    // The angle is brought to the first quarter, from 0 to 1. Nothing is rounded.
    val fromHalf = if (turns < 0.5) 0.5 - turns else turns - 0.5
    val isInTheMiddle = fromHalf > 0.25
    val angle = HALF_PI * 4 * (if (isInTheMiddle) 0.5 - fromHalf else fromHalf)
    // cos(x) = 1 - x²/2 (1 - x²/12 (1 - x²/30 (...)))
    var sum = 1.0
    for (n in LAST_FACTOR downTo 2 step 2) sum = 1 - angle * angle / (n * (n - 1)) * sum
    return if (isInTheMiddle) sum else -sum
}
