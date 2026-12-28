/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/. */

package retentiva.plan

import retentiva.course.Level
import retentiva.memory.KnownItem
import retentiva.memory.MemoryModel
import retentiva.memory.levelOf
import retentiva.memory.recallOf
import kotlin.math.abs
import kotlin.math.floor

/** A day so long ago that nothing was done on it. */
internal const val LONG_AGO = Int.MIN_VALUE / 2

/** Before anything that was ever recorded. */
internal const val NEVER_ASKED = Double.NEGATIVE_INFINITY

private const val MILLION = 1_000_000

/** How long each thing of a course is expected to take, in milliseconds. */
internal class ExpectedTimes(
    /** To be asked each exercise, with its correction, if it is recalled. */
    val ifRecalled: DoubleArray,
    /** The same if it is not, with what it takes to repeat it. */
    val ifFailed: DoubleArray,
    val toRead: LongArray,
    val toIntroduce: LongArray,
    /** The first question about something new. */
    val first: LongArray,
    /** To answer each exercise once, without its correction, if it is recalled and if it is not. */
    val answering: DoubleArray,
    val failing: DoubleArray,
    /** To read the correction, if it was recalled and if it was not. */
    val correction: LongArray,
) {
    /** The shortest question. */
    val least: Long = rounded(ifRecalled.minOrNull() ?: 0.0)

    fun toAsk(exercise: Int, recall: Double): Long =
        rounded(recall * ifRecalled[exercise] + (1 - recall) * ifFailed[exercise])

    /** Only to answer it, once. */
    fun toAnswer(exercise: Int, isRecalled: Boolean): Long = rounded((if (isRecalled) answering else failing)[exercise])
}

internal fun rounded(milliseconds: Double): Long = floor(milliseconds + 0.5).toLong()

/** The first answer of a day to an item that was due. */
internal class ReviewDone(val item: Int, val isRecalled: Boolean, val target: Double)

/** What a learner knows and has done in a course, in a history or in a rehearsal of the days to come. */
internal abstract class CourseState(
    val material: Material,
    val model: MemoryModel,
    var times: ExpectedTimes,
    private val numbers: PlanNumbers,
) {
    /** Whether something was done on a day, in any course of the study. */
    var isStudyDay: (Int) -> Boolean = { false }

    /** What is known of an item, or `null` if there is nothing. */
    abstract fun known(item: Int): KnownItem?

    /** Whether the dates of an item follow a list of steps, and not the memory model. */
    abstract fun isInFixedSchedule(item: Int): Boolean

    /** The place of the last answer to each exercise. */
    val lastAsked = DoubleArray(material.exercises.size) { NEVER_ASKED }

    /** The study day of that answer. */
    val dayAsked = IntArray(material.exercises.size) { LONG_AGO }

    /** The exercise of the last answer to each item. */
    val lastExercise = IntArray(material.items.size) { NONE }

    /** The last day on which each item was introduced, and on which each reading was finished. */
    val dayShown = IntArray(material.items.size) { LONG_AGO }
    val dayRead = IntArray(material.readings.size) { LONG_AGO }

    /** The day of the first answer to each item that counted, and whether it was in a daily session. */
    val dayLearned = IntArray(material.items.size) { LONG_AGO }
    val isLearnedHere = BooleanArray(material.items.size)

    /** Whether each reading was ever finished, although its text changed later. */
    val wasEverRead = BooleanArray(material.readings.size)
    val isWithdrawn = BooleanArray(material.exercises.size)
    val activities = ArrayList<ActivityDone>()

    /** Those that the learner did not want to do, each one with its day. */
    val skipped = HashSet<Pair<String, Int>>()

    /** The last reviews, to know whether the learner is failing more than the target allows. */
    val reviews = ArrayList<ReviewDone>()

    protected fun forgetAll() {
        lastAsked.fill(NEVER_ASKED)
        dayAsked.fill(LONG_AGO)
        lastExercise.fill(NONE)
        dayShown.fill(LONG_AGO)
        dayRead.fill(LONG_AGO)
        dayLearned.fill(LONG_AGO)
        isLearnedHere.fill(false)
        wasEverRead.fill(false)
        isWithdrawn.fill(false)
        activities.clear()
        skipped.clear()
        reviews.clear()
    }

    protected fun learn(item: Int, day: Int, isHere: Boolean) {
        if (dayLearned[item] != LONG_AGO) return
        dayLearned[item] = day
        isLearnedHere[item] = isHere
    }

    /** Whether some question of a reading was answered in a session, and the reading was left before its end. */
    fun isHalfRead(reading: Int): Boolean =
        !wasEverRead[reading] && material.itemsOfReading[reading].any { isLearnedHere[it] }

    fun isAnswered(item: Int): Boolean = known(item)?.isAnswered == true

    fun canBeUsed(exercise: Int): Boolean = material.isAsked[exercise] && !isWithdrawn[exercise] &&
        (!material.needsMastery[exercise] || known(material.itemOf[exercise])?.isMastered == true)

    fun canBeAsked(item: Int): Boolean = material.exercisesOf[item].any(::canBeUsed)

    /** In millionths, so that every program puts the items in the same order. */
    fun recall(item: KnownItem, day: Int): Int = floor(recallOf(item, day, model) * MILLION + 0.5).toInt()

    /**
     * Whether what was shown [on] a day does not have to be shown again today: if it was today, or the last time that
     * there was any study. Who does not study every day would otherwise read the same thing again and again.
     */
    fun isLately(on: Int, today: Int): Boolean =
        on in today - numbers.daysToAskWhatWasShown..today && (on + 1 until today).none(isStudyDay)

    /** Whether a new item was shown so lately that it does not have to be shown again. */
    fun wasJustShown(item: Int, day: Int): Boolean {
        val reading = material.readingOf[item]
        return isLately(if (reading != NONE) dayRead[reading] else dayShown[item], day)
    }

    private fun levelFor(item: Int, earlyApply: Int): Int {
        val known = known(item) ?: return Level.RECOGNIZE.ordinal
        val level = levelOf(known, model)
        val isEarly = level == Level.RECALL && !known.isFailing && earlyApply > 0 && known.successes > 0 &&
            known.successes % earlyApply == 0 &&
            material.exercisesOf[item].any { material.levelOf[it] == Level.APPLY.ordinal && canBeUsed(it) }
        return if (isEarly) Level.APPLY.ordinal else level.ordinal
    }

    /** Those that can come in the middle of the reading of an item, right after a passage. The first one does. */
    fun inReading(item: Int): List<Int> = material.exercisesInReading[item].filter(::canBeUsed)

    /** The first question about a new item, which can be in the middle of its reading if [isBeingRead]. */
    fun chooseFirst(item: Int, isBeingRead: Boolean, earlyApply: Int): Int =
        (if (isBeingRead) inReading(item).firstOrNull() else null) ?: choose(item, earlyApply)

    /**
     * The exercise with which an item is asked, or [NONE] if there is none. Those of [asked] have already come out in
     * the session.
     */
    fun choose(item: Int, earlyApply: Int, asked: Set<Int> = emptySet()): Int {
        val own = material.exercisesOf[item]
        val level = levelFor(item, earlyApply)
        val last = lastExercise[item]
        val isAnyOther = asked.isNotEmpty() && own.any { it !in asked && canBeUsed(it) }
        fun isLeft(exercise: Int) = canBeUsed(exercise) && !(isAnyOther && exercise in asked)
        fun distance(exercise: Int) = abs(material.levelOf[exercise] - level)
        val isLastLeftOut = last != NONE && own.any { it != last && isLeft(it) && distance(it) <= 1 }
        var best = NONE
        for (exercise in own) {
            if (!isLeft(exercise) || isLastLeftOut && exercise == last) continue
            val isBetter = best == NONE || distance(exercise) < distance(best) ||
                distance(exercise) == distance(best) && lastAsked[exercise] < lastAsked[best]
            if (isBetter) best = exercise
        }
        return best
    }
}
