/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/. */

package retentiva.memory

/* What an app can put in place of a part of the engine. */

internal class WithOtherItems(private val course: Syllabus, private val findItem: (String) -> ItemOfAnApp?) : Syllabus {
    override val version: String? get() = course.version
    override fun itemsIn(section: String?): List<String> = course.itemsIn(section)
    override fun find(item: String): SyllabusItem? = course.find(item) ?: findItem(item)?.let {
        SyllabusItem(it.section, it.validSince, it.isShownFirst ?: false, it.isRetired ?: false)
    }

    override fun hasSection(section: String): Boolean = course.hasSection(section)
    override fun itemsOf(reading: String): List<String> = course.itemsOf(reading)
    override fun parentOf(section: String): String? = course.parentOf(section)
    override fun rulesOf(section: String?): ScheduleRules = course.rulesOf(section)
}

internal class PluggedModel(private val own: ModelOfAnApp) : MemoryModel {
    override val name: String get() = own.name
    private val Rating.text get() = name.lowercase()
    private fun stateOf(memory: PlainMemory) = MemoryState(memory.stability, memory.difficulty)

    override fun first(rating: Rating) = stateOf(own.first(rating.text))

    override fun next(before: MemoryState, days: Int, rating: Rating): MemoryState {
        val memory = js("{}")
        memory.stability = before.stability
        memory.difficulty = before.difficulty
        return stateOf(own.next(memory.unsafeCast<PlainMemory>(), days, rating.text))
    }

    override fun recall(stability: Double, days: Int) = own.recall(stability, days)
    override fun interval(stability: Double, retention: Double, longest: Int) =
        own.interval(stability, retention, longest)

    override fun recallAfter(times: Double) = own.recallAfter(times)
    override fun timesUntil(recall: Double) = own.timesUntil(recall)
}
