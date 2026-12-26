/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/. */

package retentiva.progress

private const val MILLISECONDS_OF_A_MINUTE = 60_000L
private const val MILLISECONDS_OF_AN_HOUR = 3_600_000L

/**
 * The study day of a time, counted from the first of January of 1970. It is the day of the place where the learner is,
 * and ends at the hour that the app chooses: with [endsAt] at 4, what is studied at two in the morning is still of the
 * day before.
 *
 * [minutesFromUtc] is how much later than in UTC it is there at that moment: 60 in Paris in winter, and 120 in summer.
 */
fun studyDay(time: Long, minutesFromUtc: Int, endsAt: Int = 0): Int {
    val local = time + minutesFromUtc * MILLISECONDS_OF_A_MINUTE - endsAt * MILLISECONDS_OF_AN_HOUR
    return local.floorDiv(MILLISECONDS_OF_A_DAY).toInt()
}
