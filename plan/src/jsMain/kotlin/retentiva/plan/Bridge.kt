/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/. */

// The types of the other modules are exported too, in the same library.
@file:Suppress("NON_EXPORTABLE_TYPE")
@file:JsExport

package retentiva.plan

import retentiva.textmap.EngineInternal

/*
 * What a JavaScript program sees of the plan of a day. It is asked to the desk of the study, in the session module.
 */

/** Something to do on a day. */
class PlainPlanEntry internal constructor(
    /** `review`, `unit` or `activity`. */
    val kind: String,
    val course: String,
    /** `FIXED`, `ROOM`, `REVIEWS`, `ACTIVITIES`, `NEW` or `LEFTOVER`. */
    val part: String,
    /** The activity of the study plan that asks for it. */
    val activity: String?,
    val milliseconds: Double,
    /** The item of a review, those of a unit, or none. */
    val items: Array<String>,
    val exercise: String?,
    val reading: String?,
    /** Whether a unit has already been shown, and only has to be asked. */
    val isShown: Boolean,
)

/** What does not go in the plan of a day. */
class PlainWaiting internal constructor(
    val reviews: Int,
    val milliseconds: Double,
    /** `NO_TIME`, `DO_NOT_FIT`, `ROOM_FOR_SOMETHING_LONG` or `null`. */
    val whyReviews: String?,
    /** `NO_TIME`, `REVIEWS_WAIT`, `TOO_MANY_FAILURES`, `TOO_LONG`, `NOT_ITS_TURN` or `null`. */
    val whyNew: String?,
)

/** What a learner is given to do on a day. */
class PlainPlan @JsExport.Ignore @EngineInternal constructor(
    @JsExport.Ignore @property:EngineInternal val plan: DayPlan
) {
    val day: Int get() = plan.day
    val millisecondsOfTheDay: Double get() = plan.millisecondsOfTheDay.toDouble()
    val millisecondsStudied: Double get() = plan.millisecondsStudied.toDouble()
    val millisecondsLeft: Double get() = plan.millisecondsLeft.toDouble()

    /** How long everything is expected to take. */
    val milliseconds: Double get() = plan.milliseconds.toDouble()
    val isEmpty: Boolean get() = plan.isEmpty
    val entries: Array<PlainPlanEntry> get() = plan.entries.map(::plain).toTypedArray()
    val waiting: PlainWaiting
        get() = plan.waiting.run {
            PlainWaiting(reviews, milliseconds.toDouble(), whyReviews?.name, whyNew?.name)
        }
}

private fun plain(entry: PlanEntry): PlainPlanEntry {
    val items = when (entry) {
        is PlannedReview -> listOf(entry.item)
        is PlannedUnit -> entry.items
        is PlannedActivity -> emptyList()
    }
    return PlainPlanEntry(
        when (entry) {
            is PlannedReview -> "review"
            is PlannedUnit -> "unit"
            is PlannedActivity -> "activity"
        },
        entry.course, entry.part.name, entry.activity, entry.milliseconds.toDouble(), items.toTypedArray(),
        (entry as? PlannedReview)?.exercise ?: (entry as? PlannedActivity)?.exercise, (entry as? PlannedUnit)?.reading,
        (entry as? PlannedUnit)?.isShown ?: false,
    )
}

/** The numbers of the planner that an app wants to change. See `PlanNumbers` in Kotlin. Any of them can be left out. */
external interface NumbersOfAnApp {
    val minutes: Int?
    val shortfall: Double?
    val lastReviews: Int?
    val fewestReviews: Int?
    val excess: Double?
    val daysToWait: Int?
    val daysToWaitForALongerDay: Int?
    val longReview: Double?
    val minutesOfLongReview: Int?
    val daysBetweenLongReviews: Int?
    val daysOfTurns: Int?
    val daysToAskWhatWasShown: Int?
    val questionsOfPractice: Int?
    val minutesOfExternal: Int?
    val earlyApply: Int?
    val recallOfNew: Double?
    val timesExpected: Int?
    val targetAfterBreak: Double?
}
