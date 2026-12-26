/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/. */

package retentiva.memory

import retentiva.course.AfterLastStep
import retentiva.course.ChangeKind
import retentiva.course.Course
import retentiva.course.OnTargetIncrease
import retentiva.course.OptionalPractice
import retentiva.course.Rules
import retentiva.course.SameDayRepeat
import retentiva.course.Schedule
import retentiva.course.Struggling
import retentiva.progress.rounded
import retentiva.textmap.TextMap
import retentiva.textmap.getOrPut
import retentiva.textmap.textMap

/** The rules of a section that decide when its items come back. `docs/course-format.md` explains each one. */
data class ScheduleRules(
    /** The one that the course proposes. The learner has the last word. */
    val targetRetention: Double = 0.85,
    /** The steps of a fixed schedule, in days, or `null` if the memory model decides. */
    val steps: List<Int>? = null,
    val afterLastStep: AfterLastStep = AfterLastStep.REPEAT,
    val maxIntervalDays: Int = 36_500,
    val retryPartialNextDay: Boolean = false,
    val balanceWorkload: Boolean = true,
    val personalize: Boolean = true,
    val onTargetIncrease: OnTargetIncrease = OnTargetIncrease.KEEP_DATES,
    val sameDayRepeat: SameDayRepeat = SameDayRepeat.FAILURES_ONLY,
    val optionalPractice: OptionalPractice = OptionalPractice.COUNT,
    val struggling: Struggling? = null,
)

/** What has to be known of an item to decide when it comes back. */
data class SyllabusItem(
    /** `null` if it is in none. */
    val section: String? = null,
    /**
     * What was recorded with an earlier version of the course no longer counts, because the text was revised. It cannot
     * be later than the version of the [Syllabus]: then nothing would ever count.
     */
    val validSince: String? = null,
    /** Its introduction is shown before its first question, so its first answer comes after having just seen it. */
    val isShownFirst: Boolean = false,
    /** It is no longer asked. */
    val isRetired: Boolean = false,
)

/**
 * What has to be known of a course to decide when its items come back. [syllabus] takes it from a [Course], and an app
 * can write its own for items that are not in any.
 *
 * It cannot change while a calendar uses it. With another version of the course, a new calendar is needed.
 */
interface Syllabus {
    /** The version of the course, which goes with everything that is recorded, or `null` if it has none. */
    val version: String? get() = null

    /**
     * `null` if the course does not have the item. A calendar prepares nothing new about it, but what is already
     * recorded, or comes from another device, is kept and waits.
     */
    fun find(item: String): SyllabusItem?

    /** Whether the course has a section. By default, any: a syllabus that does not say which ones there are. */
    fun hasSection(section: String): Boolean = true

    /** The items that come from a reading. */
    fun itemsOf(reading: String): List<String> = emptyList()

    /** The items of a section and of those inside it or, with `null`, of the course. */
    fun itemsIn(section: String?): List<String> = emptyList()

    /** The section that contains another. */
    fun parentOf(section: String): String?

    /** The rules of a section, with those that it takes from the ones that contain it. With `null`, of the course. */
    fun rulesOf(section: String?): ScheduleRules
}

/** What has to be known of this course to decide when its items come back. */
fun Course.syllabus(): Syllabus = CourseSyllabus(this)

private class CourseSyllabus(private val course: Course) : Syllabus {
    override val version: String? get() = course.version

    /** The rules of a section, and whether its items are shown before they are asked. */
    private class Resolved(val rules: ScheduleRules, val showsFirst: Boolean) {
        fun with(own: Rules?) =
            if (own == null) this else Resolved(rules.with(own), own.introduceFirst ?: showsFirst)
    }

    private val items = textMap<SyllabusItem>()
    private val byReading = textMap<MutableList<String>>()
    private val parents = textMap<String>()
    private val sections = textMap<Resolved>()
    private val ofTheCourse = Resolved(ScheduleRules(), showsFirst = true).with(course.rules)

    init {
        val own = textMap<Rules>()
        for (section in course.sections.orEmpty()) {
            section.parent?.let { parents[section.id] = it }
            section.rules?.let { own[section.id] = it }
        }
        for (section in course.sections.orEmpty()) resolve(section.id, own)
        val revised = revisions(course)
        for (item in course.items) {
            item.reading?.let { reading -> byReading.getOrPut(reading) { mutableListOf() } += item.id }
            val inItsReading = item.reading?.let { revised[it] }.orEmpty()
            val since = inItsReading
                .filter { item.comesFromTheWholeReading || it.first in item.passages.orEmpty() }
                .map { it.second }
            val introducesItself = item.introduction != null && item.reading == null
            val shows = (item.section?.let { sections[it] } ?: ofTheCourse).showsFirst
            items[item.id] =
                SyllabusItem(item.section, since.maxOrNull(), introducesItself && shows, item.retired == true)
        }
    }

    /** Each section once, however many others contain it. A course without errors has no circles. */
    private fun resolve(section: String, own: TextMap<Rules>) {
        val pending = mutableListOf<String>()
        var next: String? = section
        while (next != null && sections[next] == null) {
            pending += next
            // Until it is known, the one of the course. It also ends any circle.
            sections[next] = ofTheCourse
            next = parents[next]
        }
        var resolved = next?.let { sections[it] } ?: ofTheCourse
        for (one in pending.asReversed()) resolved = resolved.with(own[one]).also { sections[one] = it }
    }

    /**
     * By reading, the passages that were revised and the first version of the course with the new text. A revision that
     * is not out yet, or that nobody can date because the course does not say its version, has not happened.
     */
    private fun revisions(course: Course): TextMap<MutableList<Pair<String, String>>> {
        val revised = textMap<MutableList<Pair<String, String>>>()
        for (change in course.changes.orEmpty()) {
            val isOut = course.version != null && change.since <= course.version!!
            if (change.kind != ChangeKind.REVISION || !isOut) continue
            val passages = revised.getOrPut(change.reading) { mutableListOf() }
            for (passage in change.passages) passages += passage.id to change.since
        }
        return revised
    }

    override fun find(item: String): SyllabusItem? = items[item]
    override fun hasSection(section: String): Boolean = sections[section] != null
    override fun itemsOf(reading: String): List<String> = byReading[reading].orEmpty()

    override fun itemsIn(section: String?): List<String> {
        if (section == null) return course.items.map { it.id }
        // Whether each section is inside, asking only once for each one.
        val inside = textMap<Boolean>().also { it[section] = true }
        fun isInside(own: String?): Boolean {
            val path = mutableListOf<String>()
            var next = own
            while (next != null && inside[next] == null) {
                path += next
                inside[next] = false
                next = parents[next]
            }
            val isInside = next != null && inside[next] == true
            for (one in path) inside[one] = isInside
            return isInside
        }
        return course.items.filter { isInside(it.section) }.map { it.id }
    }
    override fun parentOf(section: String): String? = parents[section]
    override fun rulesOf(section: String?): ScheduleRules = (section?.let { sections[it] } ?: ofTheCourse).rules
}

private fun ScheduleRules.with(own: Rules) = ScheduleRules(
    targetRetention = own.targetRetention?.let(::rounded) ?: targetRetention,
    steps = if (own.schedule == null) steps else (own.schedule as? Schedule.Steps)?.days,
    afterLastStep = own.afterLastStep ?: afterLastStep,
    maxIntervalDays = own.maxIntervalDays ?: maxIntervalDays,
    retryPartialNextDay = own.retryPartialNextDay ?: retryPartialNextDay,
    balanceWorkload = own.balanceWorkload ?: balanceWorkload,
    personalize = own.personalize ?: personalize,
    onTargetIncrease = own.onTargetIncrease ?: onTargetIncrease,
    sameDayRepeat = own.sameDayRepeat ?: sameDayRepeat,
    optionalPractice = own.optionalPractice ?: optionalPractice,
    struggling = own.struggling ?: struggling,
)
