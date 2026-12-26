/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/. */

package retentiva.memory

import retentiva.course.Level
import retentiva.progress.NEVER

/** What is known now of an item. */
data class ItemState(
    val item: String,
    /** When it comes back, or [NEVER]. An item that was only shown is due on that same day. */
    val due: Int,
    /** Whether it has been answered. If not, it was only shown. */
    val isAnswered: Boolean,
    /** Its memory reached sixteen days through a correct answer, and it has not been failed since. */
    val isMastered: Boolean,
    /** It was failed, and no correct answer has changed its memory since. One of the same day does not. */
    val isFailing: Boolean,
    /** The learner set it aside. */
    val isExcluded: Boolean,
    /** The course no longer asks it. */
    val isRetired: Boolean,
    /**
     * The whole days until the probability of recall falls to 90%, whatever the target retention. In a fixed schedule,
     * the days of its step.
     */
    val memorySpan: Int,
    /** How demanding its next question should be. */
    val level: Level,
    /** What the memory model knows, or `null` in a fixed schedule. */
    val memory: MemoryState?,
    /** In a fixed schedule, the step on which it is, from 1 on. */
    val step: Int?,
    val lastDay: Int,
    val firstSeen: Int,
    /** How many answers were correct or easy, and how many were incorrect. A partial one is in neither. */
    val successes: Int,
    val failures: Int,
)

/** The longest memory span of each level. */
private const val LONGEST_COMPLETE = 10
private const val LONGEST_RECALL = 40

/** The level that corresponds to an item. A failure lowers it by one. */
internal fun levelFor(isAnswered: Boolean, span: Int, isFailing: Boolean): Level {
    if (!isAnswered) return Level.RECOGNIZE
    val level = when {
        span <= LONGEST_COMPLETE -> Level.COMPLETE
        span <= LONGEST_RECALL -> Level.RECALL
        else -> Level.APPLY
    }
    return if (isFailing) Level.entries[level.ordinal - 1] else level
}
