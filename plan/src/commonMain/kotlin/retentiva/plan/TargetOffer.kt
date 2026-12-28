/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/. */

package retentiva.plan

import retentiva.memory.ReviewCalendar
import retentiva.progress.EarlierTarget
import retentiva.progress.Fact

/** A setting to record in the log of a course. */
data class SettingOf(val course: String, val fact: Fact.Setting)

/** What the engine offers when too much is overdue: a lower target until the learner catches up. */
class TargetOffer internal constructor(
    val target: Double,
    /** How many reviews are due now, and how many would be with that target. */
    val reviewsNow: Int,
    val reviewsThen: Int,
    /** What has to be recorded if the learner accepts, one by one and in this order. */
    val changes: List<SettingOf>,
)

/** The target retention that the learner has set for each section, and what was set before lowering it. */
internal class OwnTargets(private val calendar: ReviewCalendar, private val material: Material) {
    /** Those of the whole course are under an empty name, that no section has. */
    private val targets = HashMap<String?, Double?>()
    private val marks = HashMap<String?, EarlierTarget?>()

    init {
        for (entry in calendar.history.log(calendar.course).validEntries) {
            val fact = entry.event.fact as? Fact.Setting ?: continue
            if (fact.name == Fact.Setting.TARGET_RETENTION) {
                targets[fact.section] = fact.targetRetention
                // Somebody has chosen another one since then.
                marks.remove(fact.section)
            }
            if (fact.name == Fact.Setting.TARGET_AFTER_CATCHING_UP) marks[fact.section] = fact.targetAfterCatchingUp
        }
    }

    /** The sections after the whole course, each one after the one that contains it. */
    private val sections: List<String?> =
        listOf(null) + material.sectionsInOrder.map { material.course.sections!![it].id }

    private fun parentOf(section: String): String? =
        material.parentOf[material.section(section)].let { if (it == NONE) null else material.course.sections!![it].id }

    /**
     * What has to be recorded so that no section asks for more than [target]. One that already asks for less keeps its
     * own, even if the one that contains it changes.
     */
    fun loweredTo(target: Double): List<Fact.Setting> {
        val after = HashMap<String?, Double?>()
        val kept = ArrayList<String>()
        val lowered = ArrayList<String?>()
        for (section in sections) {
            val now = calendar.targetRetentionOf(section)
            val wanted = minOf(now, target)
            val inherited = targets[section] ?: if (section == null) null else after[parentOf(section)]
            val isWanted = (inherited ?: calendar.rulesOf(section).targetRetention) == wanted
            after[section] = if (isWanted) inherited else wanted
            if (isWanted) continue
            if (wanted == now) kept += section!! else lowered += section
        }
        // First those that keep theirs, so that no target goes up in the meantime.
        return (kept + lowered).flatMap { section ->
            listOf(
                Fact.Setting.targetRetention(after[section], section),
                Fact.Setting.targetAfterCatchingUp(EarlierTarget(targets[section]), section),
            )
        }
    }

    /** What has to be recorded to go back to the targets of before, or nothing if there is none. */
    fun restored(): List<Fact.Setting> =
        sections.mapNotNull { section -> marks[section]?.let { Fact.Setting.targetRetention(it.target, section) } }
}
