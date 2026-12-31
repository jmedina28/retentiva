/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/. */

package retentiva.progress

import retentiva.textmap.TextMap
import retentiva.textmap.textMap

/** The imports that were undone, each one with the last void that says so. */
internal class UndoneImports(private val voids: TextMap<Entry> = textMap()) {
    fun add(import: String, void: Entry) {
        if (voids[import] == null) voids[import] = void
    }

    /**
     * Whether something that one of these imports brought is undone. One void never undoes another that sorts after it,
     * and then [by] is that other one.
     */
    fun anyOf(imports: List<String>, by: Entry? = null): Boolean = imports.any { import ->
        val void = voids[import]
        void != null && (by == null || ByPlace.compare(void, by) > 0)
    }

    fun isSameAs(other: UndoneImports): Boolean {
        if (voids.size != other.voids.size) return false
        var isSame = true
        voids.forEach { import, void -> isSame = isSame && other.voids[import]?.let { ByPlace.compare(it, void) } == 0 }
        return isSame
    }

    val size: Int get() = voids.size
}

/** Which events of a log count, once everything that was undone is taken out. */
internal class Validity private constructor(
    private val named: TextMap<Unit>,
    /** The times of the events that some void names, sorted. Asking here first is much faster. */
    val namedTimes: List<Long>,
    private val holdingRanges: List<RangeVoid>,
    /** All of them, also the ones that were undone in turn. */
    val ranges: RangeVoids,
    private val undoneElsewhere: UndoneImports,
    /** The imports that this log undoes, if it is that of the whole study. */
    val undoneHere: UndoneImports,
    private val isOfTheStudy: Boolean,
) {
    private val undone get() = if (isOfTheStudy) undoneHere else undoneElsewhere

    private fun isNamed(entry: Entry): Boolean =
        namedTimes.binarySearch(entry.event.time) >= 0 && isIn(named, entry.event.reference)

    /** Whether the event counts, knowing already if it is in a range. Its copies are the same event. */
    private fun counts(copies: List<Entry>, isInRange: Boolean): Boolean =
        !isInRange && copies.any { !undone.anyOf(it.event.origin) } && !isNamed(copies.first())

    /** The same for an event that is not a void, on its own. */
    fun counts(copies: List<Entry>): Boolean {
        val first = copies.first()
        val event = first.event
        val isInRange = holdingRanges.any {
            it.range.device == event.device && event.order in it.range.order && event.time in it.range.time &&
                ByOwnOrder.compare(it.void, first) > 0
        }
        return counts(copies, isInRange)
    }

    companion object {
        /** Without a checksum, a void names whatever has that name. */
        private fun isIn(named: TextMap<Unit>, event: EventReference): Boolean {
            val key = keyOf(event)
            return named[key] != null || event.checksum?.let { named[key + it] } != null
        }

        /**
         * [groups] are the events, each one with its copies, in the logical order. Gives the ones that count, each one
         * once.
         */
        fun of(
            groups: List<List<Entry>>,
            undoneElsewhere: UndoneImports,
            isOfTheStudy: Boolean,
        ): Pair<Validity, List<Entry>> {
            val voids = groups.filter { it.first().event.fact is Fact.Void }
            val ranges = voids.mapNotNull { copies ->
                val void = copies.first()
                ((void.event.fact as Fact.Void).target as? VoidTarget.Range)?.let { RangeVoid(void, it) }
            }
            val all = RangeVoids(ranges)
            val rangeOf = HashMap<Entry, RangeVoid>().also { map -> for (one in ranges) map[one.void] = one }
            val named = textMap<Unit>()
            val times = mutableListOf<Long>()
            val undoneHere = UndoneImports()
            val undone = if (isOfTheStudy) undoneHere else undoneElsewhere
            val holding = mutableListOf<RangeVoid>()
            val holdingVoids = HashSet<Entry>()
            val sweep = all.sweep()
            // A void can be undone by one that sorts after it, so they are looked at from the last to the first.
            for (copies in voids.asReversed()) {
                val void = copies.first()
                val isUndone = ranges.isNotEmpty() && sweep.covers(void) ||
                    copies.all { undone.anyOf(it.event.origin, by = it) } ||
                    named.size > 0 && isIn(named, void.event.reference)
                if (isUndone) continue
                holdingVoids += void
                when (val target = (void.event.fact as Fact.Void).target) {
                    is VoidTarget.OneEvent -> {
                        named[keyOf(target.event) + target.event.checksum.orEmpty()] = Unit
                        times += target.event.time
                    }
                    is VoidTarget.Range -> rangeOf.getValue(void).let { holding += it; sweep.start(it) }
                    is VoidTarget.WholeImport -> if (isOfTheStudy) undoneHere.add(target.id, void)
                }
            }
            val validity = Validity(
                named, times.distinct().sorted(), holding, all, undoneElsewhere, undoneHere, isOfTheStudy,
            )
            val inRange = if (holding.isEmpty()) emptySet() else insideOf(groups, all, holding)
            val counting = groups.filter { copies ->
                val first = copies.first()
                if (first.event.fact is Fact.Void) first in holdingVoids
                else first.event.fact !is Fact.Unknown && validity.counts(copies, first in inRange)
            }.map { it.first() }
            return validity to withoutAmendmentsOfOthers(withoutRepeatedConversions(counting))
        }

        /**
         * Without a device, another answer can take the place of the one that was amended, once its import is undone.
         * An amendment that has what its answer said does not hold for one that says something else.
         */
        private fun withoutAmendmentsOfOthers(entries: List<Entry>): List<Entry> {
            fun amendedIn(entry: Entry) = (entry.event.fact as? Fact.Amendment)
                ?.takeIf { it.answer.device == null && it.answer.checksum != null }
            fun keyOf(item: String, time: Long, order: Long) = "$time $order $item"
            // Nearly no answer is amended, and what the others say does not have to be looked at.
            val said = textMap<String>()
            for (entry in entries) amendedIn(entry)?.let { said[keyOf(it.item, it.answer.time, it.answer.order)] = "" }
            if (said.size == 0) return entries
            for (entry in entries) {
                val event = entry.event
                val answer = (event.fact as? Fact.Answer)?.takeIf { event.device == null } ?: continue
                val key = keyOf(answer.item, event.time, event.order)
                if (said[key] != null) said[key] = event.checksum!!
            }
            return entries.filter { entry ->
                val amendment = amendedIn(entry) ?: return@filter true
                val found = said[keyOf(amendment.item, amendment.answer.time, amendment.answer.order)]
                // Its answer may not have arrived yet.
                found == "" || found == amendment.answer.checksum
            }
        }

        /** What is inside a range that holds. */
        private fun insideOf(
            groups: List<List<Entry>>,
            all: RangeVoids,
            holding: List<RangeVoid>,
        ): Set<Entry> {
            val byVoid = HashMap<Entry, RangeVoid>().also { map -> for (one in holding) map[one.void] = one }
            val sweep = all.sweep()
            val inside = HashSet<Entry>()
            for (entry in groups.map { it.first() }.sortedWith(ByOwnOrder).asReversed()) {
                if (sweep.covers(entry)) inside += entry
                byVoid[entry]?.let(sweep::start)
            }
            return inside
        }

        /**
         * Two devices can convert the same file in slightly different ways. Without a device, only the last of the
         * events with the same name counts. They are always together, because the order and the time are in the name.
         */
        private fun withoutRepeatedConversions(entries: List<Entry>): List<Entry> {
            // Those have rules of their own, and two resets of the same moment can be of different items.
            fun hasItsRule(fact: Fact) = fact is Fact.Baseline || fact is Fact.Reset
            fun canRepeat(one: Entry) = one.event.device == null && !hasItsRule(one.event.fact)
            val kept = ArrayList<Entry>(entries.size)
            var n = 0
            while (n < entries.size) {
                val from = n++
                if (!canRepeat(entries[from])) { kept += entries[from]; continue }
                while (n < entries.size && isTogether(entries[from], entries[n]) && canRepeat(entries[n])) n++
                if (n == from + 1) { kept += entries[from]; continue }
                val last = textMap<Entry>()
                for (m in from until n) last[keyOf(entries[m].event.reference)] = entries[m]
                for (m in from until n) if (last[keyOf(entries[m].event.reference)] === entries[m]) kept += entries[m]
            }
            return kept
        }

        private fun isTogether(one: Entry, other: Entry) =
            one.place == other.place && one.event.time == other.event.time &&
                one.event.fact.kind == other.event.fact.kind
    }
}
