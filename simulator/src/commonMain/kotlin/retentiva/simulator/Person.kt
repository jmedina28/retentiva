/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/. */

package retentiva.simulator

import kotlin.math.floor

/** The seconds that each thing costs. They are assumptions: nobody has measured them. */
data class Costs(
    /** To ask something. */
    val asking: Double = 20.0,
    /**
     * What a failure adds: only the correction, with the time to read it. A plan that asks the same thing again on the
     * same day pays for that apart.
     */
    val failing: Double = 35.0,
    /** To read something new, before it is asked. */
    val reading: Double = 20.0,
) {
    init {
        // If asking were free, a day would never end.
        require(milliseconds(asking) > 0) { "Asking something has to take some time" }
        require(failing >= 0 && reading >= 0) { "Nothing can take less than no time" }
    }

    /** For somebody who is quicker or slower. */
    internal fun at(pace: Double) = Costs(asking * pace, failing * pace, reading * pace)
}

internal fun milliseconds(seconds: Double): Long = floor(seconds * 1000 + 0.5).toLong()

/** How somebody studies. All of it is assumed. */
data class Habits(
    /** How much is studied each day. */
    val minutes: Double = 30.0,
    /** Which part of the days nothing is studied, from 0 to 1. The first day is never missed. */
    val missedDays: Double = 1.0 / 7,
    /** How many days in a row nothing is studied, from the middle on. */
    val breakDays: Int = 0,
    /** Which part of the minutes is left from the middle on. */
    val minutesKept: Double = 1.0,
    val costs: Costs = Costs(),
    /** How many times slower than those costs, or quicker if it is less than 1. */
    val pace: Double = 1.0,
) {
    init {
        require(minutes in 0.0..MINUTES_OF_A_DAY) { "A day has from 0 to 1,440 minutes" }
        require(missedDays in 0.0..1.0 && minutesKept in 0.0..1.0) { "A part goes from 0 to 1" }
        require(breakDays >= 0) { "A break cannot last less than no days" }
        require(pace > 0) { "Nobody is infinitely quick" }
    }

    private companion object {
        const val MINUTES_OF_A_DAY = 1440.0
    }
}

/** Somebody invented. The luck comes from the [number], so the same one always has the same. */
data class Person(val number: Int, val memory: TrueMemory, val habits: Habits = Habits()) {
    /** Whether they study on a day, counted from 0, of a course that lasts [days]. */
    internal fun studiesOn(day: Int, days: Int): Boolean {
        val isOnBreak = isSecondHalf(day, days) && day < days / 2.0 + habits.breakDays
        val isMissed = day > 0 && luck(number, NO_ITEM, day) < habits.missedDays
        return !isOnBreak && !isMissed
    }

    internal fun secondsOn(day: Int, days: Int): Double =
        habits.minutes * 60 * (if (isSecondHalf(day, days)) habits.minutesKept else 1.0)

    private fun isSecondHalf(day: Int, days: Int) = day >= days / 2.0
}
