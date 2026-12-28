/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/. */

package retentiva.plan

import retentiva.course.Action
import retentiva.course.ActivityOverride
import retentiva.progress.ActivityChange
import retentiva.progress.Fact
import retentiva.progress.History
import retentiva.progress.LogHistory

/** What the learner has decided about the whole study. */
internal class StudyChoices(
    /** Seven numbers, from Monday to Sunday. */
    val minutes: List<Int>,
    val limitsNewMaterial: Boolean = true,
) {
    fun minutesOn(day: Int): Int = minutes[dayOfWeek(day)]
}

/** What the learner has decided about a course. */
internal class CourseChoices(
    val examDate: Int? = null,
    /** Whether each section is being studied, if the learner said it. The whole course is that of `null`. */
    val studied: Map<String?, Boolean> = emptyMap(),
    val leastPriority: Int = 1,
    val sectionOrder: List<String> = emptyList(),
    val planChanges: Map<String, ActivityOverride> = emptyMap(),
)

private fun LogHistory.settings(): List<Fact.Setting> = validEntries.mapNotNull { it.event.fact as? Fact.Setting }

/** The last change of a setting that is of no section, also if it was to leave it without a value. */
private fun List<Fact.Setting>.last(name: String): Fact.Setting? = lastOrNull { it.name == name && it.section == null }

internal fun studyChoices(history: History, numbers: PlanNumbers): StudyChoices {
    val settings = history.whole.settings()
    return StudyChoices(
        settings.last(Fact.Setting.DAILY_MINUTES)?.dailyMinutes ?: List(DAYS_OF_A_WEEK) { numbers.minutes },
        settings.last(Fact.Setting.LIMIT_NEW_MATERIAL)?.limitNewMaterial ?: true,
    )
}

internal fun courseChoices(history: History, course: String): CourseChoices {
    val settings = history.log(course).settings()
    val studied = HashMap<String?, Boolean>()
    for (one in settings) if (one.name == Fact.Setting.STUDIED) {
        val value = one.studied
        if (value == null) studied.remove(one.section) else studied[one.section] = value
    }
    return CourseChoices(
        settings.last(Fact.Setting.EXAM_DATE)?.examDate,
        studied,
        settings.last(Fact.Setting.LEAST_PRIORITY)?.leastPriority ?: 1,
        settings.last(Fact.Setting.SECTION_ORDER)?.sectionOrder.orEmpty(),
        settings.last(Fact.Setting.PLAN_CHANGES)?.planChanges.orEmpty().mapValues { it.value.asOverride() },
    )
}

private fun ActivityChange.asOverride() = ActivityOverride(
    action?.let { name -> Action.entries.first { it.name.lowercase() == name } }, from, count, minutes, perWeek, fixed,
)
