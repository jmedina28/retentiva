/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/. */

package retentiva.plan

/**
 * The numbers of the planner. `docs/plan-and-session.md` says what each one does, and all of them are design choices.
 * Every device of a learner has to use the same ones, or their plans will differ.
 */
data class PlanNumbers(
    /** The minutes of a day, if the learner never chose them. */
    val minutes: Int = 20,
    /** How far below the target recall has to be to leave only the first new thing of the day. */
    val shortfall: Double = 0.2,
    /** The reviews that are looked at to know how the learner is doing. */
    val lastReviews: Int = 50,
    /** With fewer, new material has no limit. */
    val fewestReviews: Int = 10,
    /** The part of the minutes of the day by which something new can exceed what is left. */
    val excess: Double = 0.05,
    /** Without new material for these days, room is made for something long. */
    val daysToWait: Int = 3,
    /** The same, if another day of the week has minutes enough for it. */
    val daysToWaitForALongerDay: Int = 7,
    /** The part of the minutes of the day from which a review is long, if it also takes [minutesOfLongReview]. */
    val longReview: Double = 0.25,
    val minutesOfLongReview: Int = 2,
    /** The days between two long reviews that go before the others. */
    val daysBetweenLongReviews: Int = 3,
    /** The days that are looked at to know which course has had the least new material. */
    val daysOfTurns: Int = 7,
    /** For how many days what was shown can be asked without showing it again, if there was no study in between. */
    val daysToAskWhatWasShown: Int = 7,
    /** The questions of a `practice` that does not say how many. */
    val questionsOfPractice: Int = 10,
    /** The minutes of something `external` that does not say how many. */
    val minutesOfExternal: Int = 15,
    /** An item asks for an `apply` exercise before its time each time that it has this many more right answers. */
    val earlyApply: Int = 4,
    /** How often the first question about something new is expected to be answered right. */
    val recallOfNew: Double = 0.75,
    /** How many times what was expected something can count. */
    val timesExpected: Int = 3,
    /** The last target that is offered after a break. */
    val targetAfterBreak: Double = 0.8,
) {
    init {
        require(minutes in 0..MINUTES_OF_A_DAY) { "The minutes of a day go from 0 to $MINUTES_OF_A_DAY" }
        require(shortfall > 0 && longReview > 0 && excess >= 0) { "The shares have to be above 0" }
        require(lastReviews >= 1 && fewestReviews >= 0) { "At least one review has to be looked at" }
        require(daysToWait >= 0 && daysToWaitForALongerDay >= 0 && daysBetweenLongReviews >= 0) {
            "The days cannot be negative"
        }
        require(minutesOfLongReview >= 0) { "The minutes cannot be negative" }
        require(daysToAskWhatWasShown >= 1) { "What was shown can at least be asked on the next day" }
        require(daysOfTurns >= 1 && questionsOfPractice >= 1 && minutesOfExternal >= 1) { "They start at 1" }
        require(earlyApply >= 0) { "The right answers cannot be negative. With 0, no exercise comes early" }
        require(recallOfNew in 0.0..1.0 && timesExpected >= 1) { "A share goes from 0 to 1, and the times start at 1" }
    }
}

internal const val MINUTES_OF_A_DAY = 24 * 60
internal const val MILLISECONDS_OF_A_MINUTE = 60_000L
