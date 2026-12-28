/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/. */

package retentiva.plan

import retentiva.course.AvailableFrom
import retentiva.course.Course
import retentiva.course.Exercise
import retentiva.course.Item
import retentiva.course.Reading
import retentiva.course.SectionTree
import retentiva.course.Task
import retentiva.textmap.TextMap
import retentiva.textmap.textMap

/** The reading that an exercise names on its own. */
private val Exercise.readingAsked: String?
    get() = when (val own = task) {
        is Task.QuestionSet -> own.reading
        is Task.External -> own.reading
        else -> null
    }

/** That something has no section, no reading or no exercise. */
internal const val NONE = -1

/**
 * A course as the planner looks at it: with a number for each thing, so that a day is planned without looking anything
 * up by its name. It does not change.
 */
internal class Material(val course: Course, canGrade: (String) -> Boolean) {
    val items: List<Item> = course.items
    val exercises: List<Exercise> = course.exercises
    val readings: List<Reading> = course.readings.orEmpty()
    private val sections = course.sections.orEmpty()

    private val itemsById = numbered(items) { it.id }
    private val exercisesById = numbered(exercises) { it.id }
    private val readingsById = numbered(readings) { it.id }
    private val sectionsById = numbered(sections) { it.id }

    fun item(id: String): Int = itemsById[id] ?: NONE
    fun exercise(id: String): Int = exercisesById[id] ?: NONE
    fun reading(id: String): Int = readingsById[id] ?: NONE
    fun section(id: String): Int = sectionsById[id] ?: NONE
    val sectionCount: Int get() = sections.size

    val itemOf = IntArray(exercises.size) { item(exercises[it].item) }
    val sectionOf = IntArray(items.size) { n -> items[n].section?.let(::section) ?: NONE }
    val readingOf = IntArray(items.size) { n -> items[n].reading?.let(::reading) ?: NONE }
    val sectionOfReading = IntArray(readings.size) { n -> readings[n].section?.let(::section) ?: NONE }
    val priorityOf = IntArray(items.size) { items[it].priority ?: USUAL_PRIORITY }

    /** The section that contains each one. A section that would contain itself is in none. */
    val parentOf = IntArray(sections.size) { n -> sections[n].parent?.let(::section) ?: NONE }.also(::breakCircles)

    /** Whether an exercise can be used, if its item is mastered when it has to be. */
    val isAsked = BooleanArray(exercises.size) { n ->
        val own = exercises[n]
        val item = itemOf[n]
        item != NONE && own.retired != true && items[item].retired != true && own.task !is Task.External &&
            canGrade(own.id)
    }

    /** Whether an exercise comes in the middle of the reading of its item, right after one of its passages. */
    private val comesInReading = BooleanArray(exercises.size) { n ->
        val reading = if (itemOf[n] == NONE) NONE else readingOf[itemOf[n]]
        val own = exercises[n]
        isAsked[n] && own.afterPassage != null && reading != NONE &&
            readings[reading].passages.any { it.id == own.afterPassage } &&
            (own.readingAsked ?: readings[reading].id) == readings[reading].id
    }
    val needsMastery = BooleanArray(exercises.size) { exercises[it].availableFrom == AvailableFrom.MASTERED }
    val levelOf = IntArray(exercises.size) { exercises[it].level.ordinal }

    /** The exercises of each item that are asked, in the order of the course. */
    val exercisesOf: Array<IntArray> = grouped(items.size, exercises.indices.filter { isAsked[it] }) { itemOf[it] }

    /** Those that can come in the middle of the reading of their item. Nearly always there are none. */
    val exercisesInReading: Array<IntArray> =
        grouped(items.size, exercises.indices.filter { comesInReading[it] }) { itemOf[it] }
    val itemsOfReading: Array<IntArray> = grouped(readings.size, items.indices) { readingOf[it] }

    /** Whether nothing in use comes from a reading: it is only read. */
    val isOnlyRead = BooleanArray(readings.size) { n -> itemsOfReading[n].all { items[it].retired == true } }

    /** Whether the introduction of an item is shown before its first question. */
    val isIntroduced: BooleanArray

    /** Two items with the same one are not asked one after the other, unless it is `null`. */
    val kinOf = Array(items.size) { n ->
        items[n].group?.let { "g$it" } ?: items[n].reading?.takeIf { readingOf[n] != NONE }?.let { "r$it" }
    }

    private val insideOf: Array<IntArray> = grouped(sections.size, sections.indices) { parentOf[it] }

    /** Sections one after another, each one followed by those inside it, as they are in the course. */
    val sectionsInOrder: IntArray

    init {
        val rule = SectionTree(course).Rule { it.introduceFirst }
        isIntroduced = BooleanArray(items.size) { n ->
            items[n].introduction != null && readingOf[n] == NONE && rule[items[n].section] != false
        }
        sectionsInOrder = inOrder(sections.indices.filter { parentOf[it] == NONE }, isLeftOut = { false })
    }

    /** Whether an item has to be shown before it is asked for the first time. */
    fun hasToBeShown(item: Int): Boolean = readingOf[item] != NONE || isIntroduced[item]

    /** Some sections, each one followed by those inside it. */
    fun inOrder(from: List<Int>, isLeftOut: (Int) -> Boolean): IntArray {
        val order = ArrayList<Int>()
        // It goes from the last to the first, because the next one is taken from the end.
        val pending = ArrayList(from.asReversed())
        while (pending.isNotEmpty()) {
            val section = pending.removeAt(pending.lastIndex)
            order += section
            val inside = insideOf[section]
            for (n in inside.indices.reversed()) if (!isLeftOut(inside[n])) pending += inside[n]
        }
        return order.toIntArray()
    }

    /** Which sections are these ones or are inside them. */
    fun within(names: List<String>): BooleanArray {
        val chosen = BooleanArray(sections.size)
        for (name in names) section(name).let { if (it != NONE) chosen[it] = true }
        for (section in sectionsInOrder)
            if (parentOf[section] != NONE && chosen[parentOf[section]]) chosen[section] = true
        return chosen
    }

    /** Which items are in these sections, also those that only appear in them. Without sections, all of them. */
    fun itemsWithin(names: List<String>?): BooleanArray {
        if (names == null) return BooleanArray(items.size) { true }
        val chosen = within(names)
        return BooleanArray(items.size) { n ->
            sectionOf[n] != NONE && chosen[sectionOf[n]] ||
                items[n].alsoIn.orEmpty().any { name -> section(name).let { it != NONE && chosen[it] } }
        }
    }

    private companion object {
        const val USUAL_PRIORITY = 2

        fun <T> numbered(all: List<T>, id: (T) -> String): TextMap<Int> =
            textMap<Int>().also { places -> all.forEachIndexed { n, one -> places[id(one)] = n } }

        /** The numbers of each group, in the same order. Those without a group are left out. */
        fun grouped(groups: Int, all: Iterable<Int>, groupOf: (Int) -> Int): Array<IntArray> {
            val sizes = IntArray(groups)
            for (n in all) if (groupOf(n) != NONE) sizes[groupOf(n)]++
            val filled = IntArray(groups)
            val grouped = Array(groups) { IntArray(sizes[it]) }
            for (n in all) groupOf(n).let { if (it != NONE) grouped[it][filled[it]++] = n }
            return grouped
        }

        /** A course without errors has no circles, but nothing should run for ever with one. */
        fun breakCircles(parents: IntArray) {
            val isKnown = BooleanArray(parents.size)
            for (first in parents.indices) {
                val path = ArrayList<Int>()
                val inPath = HashSet<Int>()
                var next = first
                while (next != NONE && !isKnown[next]) {
                    if (!inPath.add(next)) {
                        parents[path.last()] = NONE
                        break
                    }
                    path += next
                    next = parents[next]
                }
                for (one in path) isKnown[one] = true
            }
        }
    }
}
