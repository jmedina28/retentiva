/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/. */

package retentiva.plan

import retentiva.textmap.EngineInternal

/** In which part of the day something goes. */
enum class PlanPart {
    /** An activity that has its time, whatever else there is. */
    FIXED,

    /** Something new that takes long, for which room was made. */
    ROOM,
    REVIEWS,

    /** An activity that is not fixed. */
    ACTIVITIES,
    NEW,

    /** What is remembered worst, with the time that is left. */
    LEFTOVER,
}

/** Something to do on a day. */
sealed interface PlanEntry {
    val course: String
    val part: PlanPart

    /** The activity of the study plan that asks for it, if any does. */
    val activity: String?

    /** How long it is expected to take. */
    val milliseconds: Long
}

/** An item that is already known, and is asked. */
data class PlannedReview(
    override val course: String,
    override val part: PlanPart,
    override val activity: String?,
    override val milliseconds: Long,
    val item: String,
    val exercise: String,
) : PlanEntry

/** Something new: a reading with the items that come from it, or an item on its own. */
data class PlannedUnit(
    override val course: String,
    override val part: PlanPart,
    override val activity: String?,
    override val milliseconds: Long,
    /** `null` if it is an item that comes from no reading. */
    val reading: String?,
    /** The items that are asked for the first time. A reading may have none. */
    val items: List<String>,
    /** Whether it has to be shown. If not, it was, today or the day before, or there is nothing to show. */
    val isShown: Boolean,
) : PlanEntry

/** Something that the engine does not grade. */
data class PlannedActivity(
    override val course: String,
    override val part: PlanPart,
    override val activity: String,
    override val milliseconds: Long,
    /** The `external` exercise that it proposes. */
    val exercise: String?,
) : PlanEntry

/** Why some reviews wait. */
enum class ReviewsWait { NO_TIME, DO_NOT_FIT, ROOM_FOR_SOMETHING_LONG }

/** Why there is something new that does not go in. */
enum class NewWaits { NO_TIME, REVIEWS_WAIT, TOO_MANY_FAILURES, TOO_LONG, NOT_ITS_TURN }

/** What does not go in the plan of a day. */
data class Waiting(
    val reviews: Int,
    /** How long they would take. */
    val milliseconds: Long,
    /** `null` if none waits. */
    val whyReviews: ReviewsWait?,
    /** `null` if something new goes in, or if there is nothing new left. */
    val whyNew: NewWaits?,
)

/** What a learner is given to do on a day. `docs/plan-and-session.md` says how it is made. */
class DayPlan internal constructor(
    val day: Int,
    /** The time of the whole day, what was already studied and what is left. */
    val millisecondsOfTheDay: Long,
    val millisecondsStudied: Long,
    val millisecondsLeft: Long,
    /** In the order in which they are done, although the session moves some of them. */
    val entries: List<PlanEntry>,
    val waiting: Waiting,
    /** What is remembered worst among what does not go in. The session puts it between other questions. */
    @property:EngineInternal val others: List<PlannedReview>,
) {
    fun of(part: PlanPart): List<PlanEntry> = entries.filter { it.part == part }

    /** How long everything is expected to take. */
    val milliseconds: Long get() = entries.sumOf { it.milliseconds }
    val isEmpty: Boolean get() = entries.isEmpty()
}
