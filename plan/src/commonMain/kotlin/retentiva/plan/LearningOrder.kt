/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/. */

package retentiva.plan

/** The new things of a course: readings with the items that come from them, and items on their own. */
internal class NewUnit(
    /** The reading, or [NONE]. */
    val reading: Int,
    /** Every item that comes from it, or the only one. */
    val items: IntArray,
    val section: Int,
    val priority: Int,
)

/** The units of a course in the order in which they are learned. It depends on what the learner has chosen. */
internal class LearningOrder(material: Material, choices: CourseChoices) {
    /** Whether the section of each item is being studied, and its priority is not too low. */
    val isStudied: BooleanArray

    /** The same for each reading, which matters if there is nothing of it to ask. */
    val isReadingStudied: BooleanArray
    val units: List<NewUnit>
    private val isSectionStudied: BooleanArray
    private val isRestStudied = choices.studied[null] ?: true

    /** Whether there is something in no section. */
    private val isAnythingElse: Boolean
    private val rank = IntArray(material.sectionCount) { Int.MAX_VALUE }

    init {
        val studied = BooleanArray(material.sectionCount)
        for (section in material.sectionsInOrder) {
            val parent = material.parentOf[section]
            studied[section] = choices.studied[material.course.sections!![section].id]
                ?: if (parent == NONE) isRestStudied else studied[parent]
        }
        isSectionStudied = studied
        fun isStudied(section: Int) = if (section == NONE) isRestStudied else studied[section]
        isStudied = BooleanArray(material.items.size) { n ->
            isStudied(material.sectionOf[n]) && material.priorityOf[n] >= choices.leastPriority
        }
        val named = choices.sectionOrder.map(material::section).filter { it != NONE }.distinct()
        val isNamed = BooleanArray(material.sectionCount).also { all -> for (one in named) all[one] = true }
        val roots = (0 until material.sectionCount).filter { material.parentOf[it] == NONE && !isNamed[it] }
        val first = material.inOrder(named) { isNamed[it] }
        // What is in no section goes before the first one that the learner has not put in order.
        val order = first.toList() + NONE + material.inOrder(roots) { isNamed[it] }.toList()
        order.forEachIndexed { n, section -> if (section != NONE) rank[section] = n }
        val placeOfNone = first.size
        fun placeOf(section: Int) = if (section == NONE) placeOfNone else rank[section]
        val priorities = IntArray(material.readings.size) { reading ->
            val own = material.readings[reading].priority
            val asked = material.itemsOfReading[reading].filter { material.exercisesOf[it].isNotEmpty() }
            when {
                own != null && own > 0 -> own
                asked.isNotEmpty() -> asked.maxOf { material.priorityOf[it] }
                else -> USUAL
            }
        }
        val all = buildList {
            for (reading in material.readings.indices) {
                val items = material.itemsOfReading[reading]
                add(NewUnit(reading, items, material.sectionOfReading[reading], priorities[reading]))
            }
            for (item in material.items.indices) if (material.readingOf[item] == NONE) {
                add(NewUnit(NONE, intArrayOf(item), material.sectionOf[item], material.priorityOf[item]))
            }
        }
        isReadingStudied = BooleanArray(material.readings.size) { n ->
            // One of priority 0 from which nothing in use comes is never studied.
            val isLeftOut = material.isOnlyRead[n] && material.readings[n].priority == 0
            !isLeftOut && isStudied(material.sectionOfReading[n]) && priorities[n] >= choices.leastPriority
        }
        isAnythingElse = material.sectionCount == 0 || material.sectionOfReading.any { it == NONE } ||
            material.items.indices.any { material.sectionOf[it] == NONE && material.items[it].retired != true }
        // The sort keeps the order of those that are equal: the readings of a section and then its items.
        units = all.sortedWith(compareBy({ it.priority < USUAL }, { placeOf(it.section) }))
    }

    /** Whether some of these sections is being studied. Without them, whether anything of the course is. */
    fun isAnyStudied(isChosen: BooleanArray?): Boolean =
        if (isChosen == null) isRestStudied && isAnythingElse || isSectionStudied.any { it }
        else isChosen.indices.any { isChosen[it] && isSectionStudied[it] }

    internal companion object {
        const val USUAL = 2
    }
}
