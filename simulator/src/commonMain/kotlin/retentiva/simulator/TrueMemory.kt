/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/. */

package retentiva.simulator

import retentiva.memory.Fsrs6
import retentiva.memory.MemoryState
import retentiva.memory.Rating
import retentiva.memory.exp
import retentiva.memory.pow

private val MODEL = Fsrs6()

/**
 * How somebody really forgets. The engine never sees it: only whether each thing was recalled.
 *
 * There are several because nobody knows which one is right. A rule is good if it does not lose with any of them. All
 * of them are assumptions.
 */
enum class TrueMemory {
    /** As the model of the engine says, with some items easier than others. */
    AS_THE_MODEL,

    /** The same, but each success adds less than a third of what the model says. */
    WEAKER,

    /** The same, but each success adds double. */
    STRONGER,

    /**
     * With another curve. Each success doubles, at most, the time that it takes to forget half: more in an easy item,
     * less in a hard one, and always less the sooner it is reviewed.
     */
    ANOTHER_SHAPE,

    /** As the model says, but some days everything is recalled better than on others. */
    GOOD_AND_BAD_DAYS;

    /** What is left after the first answer. In [ANOTHER_SHAPE], the stability is the days until half is forgotten. */
    internal fun first(rating: Rating): MemoryState {
        if (this != ANOTHER_SHAPE) return MODEL.first(rating)
        val stability = when (rating) {
            Rating.AGAIN -> 1.5
            Rating.HARD -> 4.0
            else -> 7.0
        }
        return MemoryState(stability, difficulty = 5.0)
    }

    /** The probability of recall on an ordinary day, some days after the last answer. */
    internal fun recall(memory: MemoryState, days: Int): Double =
        if (this == ANOTHER_SHAPE) pow(2.0, -days / memory.stability) else MODEL.recall(memory.stability, days)

    /** The same, for a person on a certain day of study. */
    internal fun recallOn(day: Int, person: Int, memory: MemoryState, days: Int): Double =
        recall(memory.copy(stability = memory.stability * factorOf(person, day)), days)

    /** How good a day is for a person. */
    internal fun factorOf(person: Int, day: Int): Double =
        if (this == GOOD_AND_BAD_DAYS) exp(normalLuck(person, NO_ITEM, day) / 2) else 1.0

    /** What an answer leaves. It does not depend on whether the day was good. */
    internal fun next(before: MemoryState, days: Int, rating: Rating, ease: Double): MemoryState {
        val stability = before.stability
        if (this == ANOTHER_SHAPE) {
            if (rating == Rating.AGAIN) return before.copy(stability = maxOf(1.5, stability / 2))
            return before.copy(stability = stability * (1 + ease * minOf(1.0, 2.0 * days / stability)))
        }
        val next = MODEL.next(before, days, rating)
        if (rating == Rating.AGAIN) return next
        return next.copy(stability = stability + (next.stability - stability) * ease * strength())
    }

    /** What a success adds, compared with what the model says. */
    private fun strength(): Double = when (this) {
        WEAKER -> 0.3
        STRONGER -> 2.0
        else -> 1.0
    }
}
