/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/. */

package retentiva.plan

import retentiva.course.Course
import retentiva.course.Exercise
import retentiva.course.Item
import retentiva.course.Reading

/** How long things take a learner, in seconds. [Pace] measures it, and an app can give its own. */
interface TimeEstimates {
    /** To be asked an exercise once, with the time of reading its correction. */
    fun toAsk(exercise: Exercise, isRecalled: Boolean): Double

    /** To read a correction. */
    fun toCorrect(isRecalled: Boolean): Double

    /** How many times more an item comes out on the day that it is failed. */
    val moreTimesAfterFailure: Double

    fun toRead(reading: Reading): Double

    /** To look at the introduction of an item. */
    fun toIntroduce(item: Item): Double

    /** To be asked an exercise, with what it takes to repeat it if it is not recalled. */
    fun toReview(exercise: Exercise, recall: Double): Double {
        val ifRecalled = toAsk(exercise, isRecalled = true)
        val ifFailed = toAsk(exercise, isRecalled = false) + moreTimesAfterFailure * ifRecalled
        return recall * ifRecalled + (1 - recall) * ifFailed
    }

    /** The first question about something new, which is expected to be right with that probability. */
    fun toAskFirst(exercise: Exercise, recall: Double): Double = toReview(exercise, recall)
}

private const val MILLISECONDS = 1000

/** What a learner is expected to take with each thing of a course, computed once. */
internal fun expectedTimes(estimates: TimeEstimates, course: Course, numbers: PlanNumbers): ExpectedTimes {
    val exercises = course.exercises
    val recalled = DoubleArray(exercises.size) { estimates.toAsk(exercises[it], isRecalled = true) * MILLISECONDS }
    val failed = DoubleArray(exercises.size) { estimates.toAsk(exercises[it], isRecalled = false) * MILLISECONDS }
    val corrections = DoubleArray(2) { estimates.toCorrect(isRecalled = it == 0) * MILLISECONDS }
    val readings = course.readings.orEmpty()
    return ExpectedTimes(
        ifRecalled = recalled,
        ifFailed = DoubleArray(exercises.size) { failed[it] + estimates.moreTimesAfterFailure * recalled[it] },
        first = LongArray(exercises.size) {
            rounded(estimates.toAskFirst(exercises[it], numbers.recallOfNew) * MILLISECONDS)
        },
        answering = DoubleArray(exercises.size) { recalled[it] - corrections[0] },
        failing = DoubleArray(exercises.size) { failed[it] - corrections[1] },
        toRead = LongArray(readings.size) { rounded(estimates.toRead(readings[it]) * MILLISECONDS) },
        toIntroduce = LongArray(course.items.size) { rounded(estimates.toIntroduce(course.items[it]) * MILLISECONDS) },
        correction = LongArray(2) { rounded(corrections[it]) },
    )
}
