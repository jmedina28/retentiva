/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/. */

package retentiva.plan

import retentiva.course.Exercise
import retentiva.course.Item
import retentiva.course.Reading
import retentiva.textmap.EngineInternal

/** What a session asks about a course, with the names that it has in the file. It is what is known now. */
@EngineInternal
class CourseView internal constructor(private val state: RecordedState, private val numbers: PlanNumbers) {
    private val material = state.material

    fun item(id: String): Item? = material.item(id).let { if (it == NONE) null else material.items[it] }
    fun exercise(id: String): Exercise? = material.exercise(id).let { if (it == NONE) null else material.exercises[it] }
    fun reading(id: String): Reading? = material.reading(id).let { if (it == NONE) null else material.readings[it] }

    /** The exercise with which an item is asked, or `null` if it cannot be. */
    fun choose(item: String, asked: List<String> = emptyList()): Exercise? {
        val n = material.item(item)
        if (n == NONE) return null
        val out = HashSet<Int>()
        for (exercise in asked) out += material.exercise(exercise)
        val chosen = state.choose(n, numbers.earlyApply, out)
        return if (chosen == NONE) null else material.exercises[chosen]
    }

    fun canBeUsed(exercise: String): Boolean = material.exercise(exercise).let { it != NONE && state.canBeUsed(it) }

    /** The exercises of an item that can be used, in the order of the course. */
    fun usableOf(item: String): List<Exercise> = material.item(item).let { n ->
        if (n == NONE) emptyList() else material.exercisesOf[n].filter(state::canBeUsed).map { material.exercises[it] }
    }

    /** Those that can be used in the middle of the reading of an item. The first one is asked there. */
    fun inReading(item: String): List<Exercise> = material.item(item).let { n ->
        if (n == NONE) emptyList() else state.inReading(n).map { material.exercises[it] }
    }

    /** Whether the learner set it aside. */
    fun isExcluded(item: String): Boolean = known(item)?.isExcluded == true
    fun isAnswered(item: String): Boolean = known(item)?.isAnswered == true
    fun isAnsweredOn(item: String, day: Int): Boolean = known(item)?.let { it.isAnswered && it.lastDay == day } == true
    private fun known(item: String) = material.item(item).let { if (it == NONE) null else state.known(it) }

    /** Whether there is something to show before asking a new item, and it was not shown today or the day before. */
    fun hasToBeShown(item: String, day: Int): Boolean {
        val n = material.item(item)
        return n != NONE && material.hasToBeShown(n) && !state.isAnswered(n) && !state.wasJustShown(n, day)
    }

    fun wasReadOn(reading: String, day: Int): Boolean =
        material.reading(reading).let { it != NONE && state.dayRead[it] == day }

    fun wasDoneOn(activity: String, day: Int): Boolean =
        state.activities.any { it.name == activity && it.day == day }

    /** Whether it was done or skipped, so that it is not proposed again. */
    fun isOverOn(activity: String, day: Int): Boolean =
        wasDoneOn(activity, day) || activity to day in state.skipped

    /** Two items with the same one are related. */
    fun kinOf(item: String): String? = material.item(item).let { if (it == NONE) null else material.kinOf[it] }

    /** The items that are in these sections or inside them, in the order of the course. */
    fun itemsWithin(sections: List<String>?): List<String> {
        val isInside = material.itemsWithin(sections)
        return material.items.indices.filter { isInside[it] }.map { material.items[it].id }
    }

    /** How long the first question about something new is expected to take, with an exercise that is not in [asked]. */
    fun timeOfFirstQuestion(item: String, asked: List<String>): Long = timeOf(item, asked) { state.times.first[it] }

    /** How long it is expected to take to ask again what was failed, with an exercise that is not one of [asked]. */
    fun timeOfRepetition(item: String, asked: List<String>): Long =
        timeOf(item, asked) { state.times.toAsk(it, recall = 1.0) }

    private inline fun timeOf(item: String, asked: List<String>, time: (Int) -> Long): Long =
        choose(item, asked)?.let { time(material.exercise(it.id)) } ?: 0

    /** How long something counts, in milliseconds, with the time of reading its correction. */
    fun timeOfAnswer(exercise: String, milliseconds: Long?, isRecalled: Boolean, hasCorrection: Boolean): Long {
        val n = material.exercise(exercise)
        val expected = if (n == NONE) null else state.times.toAnswer(n, isRecalled)
        val correction = if (hasCorrection) state.times.correction[if (isRecalled) 0 else 1] else 0
        return counted(milliseconds, expected, numbers) + correction
    }

    fun timeOfReading(reading: String, milliseconds: Long?): Long =
        counted(milliseconds,
            material.reading(reading).let { if (it == NONE) null else state.times.toRead[it] },
            numbers)

    fun timeOfIntroduction(item: String, milliseconds: Long?): Long =
        counted(milliseconds,
            material.item(item).let { if (it == NONE) null else state.times.toIntroduce[it] },
            numbers)
}
