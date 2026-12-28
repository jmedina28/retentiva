/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/. */

package retentiva.memory

import retentiva.course.Level
import retentiva.progress.NEVER
import retentiva.textmap.EngineInternal

/**
 * What the planner looks at in an item, many times each day. It is what the calendar has, and not a copy: it changes
 * with it. An app uses [ItemState].
 */
@EngineInternal
interface KnownItem {
    /** When it comes back, or [NEVER]. */
    val due: Int
    val isAnswered: Boolean
    val isMastered: Boolean
    val isFailing: Boolean
    val isExcluded: Boolean
    val lastDay: Int
    val firstSeen: Int
    val successes: Int

    /**
     * The days until its probability of recall falls to 90%, for this learner. In a fixed schedule, where no model says
     * it, the days of its step.
     */
    val lasts: Double

    /** The personal factor that is in it. */
    val factor: Double

    /** Whether something is known about it: it was at least shown. */
    val isKnown: Boolean

    /** The days that have gone by since its last answer. */
    fun daysSince(day: Int): Int
}

internal fun lastsOf(track: Track, rules: ScheduleRules): Double {
    val steps = rules.steps ?: return track.memory?.let { it.stability * (track.decision?.factor ?: 1.0) } ?: 0.0
    return steps[(track.step - 1).coerceIn(steps.indices)].toDouble()
}

/** How demanding the next question about an item should be. */
@EngineInternal
fun levelOf(item: KnownItem, model: MemoryModel): Level {
    if (!item.isAnswered) return Level.RECOGNIZE
    return levelFor(isAnswered = true, spanOf(item.lasts, 1.0, model), item.isFailing)
}

/** The probability that an item is recalled on a day. In a fixed schedule, as if it lasted as long as its step. */
@EngineInternal
fun recallOf(item: KnownItem, day: Int, model: MemoryModel): Double = model.recall(item.lasts, item.daysSince(day))
