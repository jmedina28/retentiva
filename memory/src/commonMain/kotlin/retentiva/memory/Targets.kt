/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/. */

package retentiva.memory

import retentiva.course.OnTargetIncrease
import retentiva.progress.Entry
import retentiva.progress.Fact
import retentiva.progress.TextMap
import retentiva.progress.getOrPut
import retentiva.progress.textMap

/*
 * With which target retention each date is decided. The learner can change it at any moment, for the whole course or
 * for a section, and there can be sections inside others.
 */

/** A change of the target retention. */
internal class TargetChange(
    val order: Double,
    val section: String?,
    val value: Double?,
    /** The latest change that its device knew, or 0 if it knew none. */
    val known: Double,
    val counts: Boolean,
)

internal fun targetChangeOf(entry: Entry, counts: Boolean): TargetChange? {
    val setting = entry.event.fact as? Fact.Setting ?: return null
    if (setting.name != Fact.Setting.TARGET_RETENTION) return null
    val known = setting.knownChange?.toDouble() ?: 0.0
    return TargetChange(entry.place, setting.section, setting.targetRetention, known, counts)
}

/**
 * The order up to which a device knew something that can be undone, if it said that it knew one. If that one was
 * undone, it is the one that it knew in turn, and so on. If it has not arrived, it is taken as it is.
 */
private class KnownOrders(private val undone: Map<Double, Double>) {
    /** Where the undone ones lead. Thousands of answers can name the last one of a long chain. */
    private val leads = HashMap<Double, Double>()

    fun upTo(named: Double): Double {
        val path = mutableListOf<Double>()
        var order = named
        while (true) {
            val known = leads[order]
            if (known != null) { order = known; break }
            path += order
            // Never upwards, so that a chain always ends.
            val before = undone[order] ?: break
            order = if (before < order) before else Double.NEGATIVE_INFINITY
        }
        for (one in path) leads[one] = order
        return order
    }
}

/** Every change of the target retention in a course, in the logical order. */
internal class Targets(val changes: List<TargetChange>, private val syllabus: Syllabus) {
    private val isAnyUndone = changes.any { !it.counts }

    /** Those that were undone, unless another one with the same order counts, and what each one knew. */
    private val known = KnownOrders(buildMap {
        for (change in changes) if (!change.counts) put(change.order, maxOf(change.known, get(change.order) ?: 0.0))
        for (change in changes) if (change.counts) remove(change.order)
    })
    private val bySection = textMap<Timeline>()

    /** Many sections have the same rules and the same changes, those of the course, and then share their timeline. */
    private val byChanges = textMap<Timeline>()

    /** The order up to which a device knew the changes, if it said that it knew [named]. */
    fun knownUpTo(named: Double): Double = known.upTo(named)

    fun of(section: String?): Timeline = bySection.getOrPut(section ?: "") {
        val rules = syllabus.rulesOf(section)
        val depths = depthsOf(section)
        val names = buildList { depths.forEach { name, depth -> add(depth to name) } }.sortedBy { it.first }
        // Without half a name being taken for another one: each one goes with its length.
        val key = names.joinToString("", "${rules.targetRetention} ${rules.onTargetIncrease} ") { (_, name) ->
            "${name.length} $name"
        }
        byChanges.getOrPut(key) {
            val counting = targetsWith(depths, rules, onlyCounting = true)
            Timeline(counting, if (isAnyUndone) targetsWith(depths, rules, onlyCounting = false) else null, rules)
        }
    }

    /** The sections with some change that contain another, from the nearest one, which is 0. */
    private fun depthsOf(section: String?): TextMap<Int> {
        val changed = textMap<Unit>()
        for (one in changes) one.section?.let { changed[it] = Unit }
        val depths = textMap<Int>()
        var next = section
        var steps = 0
        while (next != null && steps++ < MOST_NESTED) {
            if (changed[next] != null && depths[next] == null) depths[next] = depths.size
            next = syllabus.parentOf(next)
        }
        return depths
    }

    private fun targetsWith(depths: TextMap<Int>, rules: ScheduleRules, onlyCounting: Boolean): TargetsInForce {
        val values = NearestValue(depths.size + 1)
        val orders = DoubleArray(changes.size)
        val inForce = DoubleArray(changes.size)
        var size = 0
        for (change in changes) {
            if (onlyCounting && !change.counts) continue
            val depth = if (change.section == null) depths.size else depths[change.section] ?: continue
            values[depth] = change.value
            orders[size] = change.order
            inForce[size++] = values.nearest() ?: rules.targetRetention
        }
        return TargetsInForce(rules.targetRetention, orders.copyOf(size), inForce.copyOf(size))
    }

    private companion object {
        const val MOST_NESTED = 100_000
    }
}

/**
 * The value of each section, from the nearest one to the course, of which the first that has any prevails. There can be
 * thousands of them, one inside another, so it is a tree, where each node counts the values below it.
 */
private class NearestValue(size: Int) {
    private val values = arrayOfNulls<Double>(size)
    private val leaves = generateSequence(1) { it * 2 }.first { it >= size }
    private val counts = IntArray(2 * leaves)

    operator fun set(depth: Int, value: Double?) {
        val change = (if (value == null) 0 else 1) - (if (values[depth] == null) 0 else 1)
        values[depth] = value
        var node = leaves + depth
        while (change != 0 && node > 0) {
            counts[node] += change
            node /= 2
        }
    }

    fun nearest(): Double? {
        if (counts[1] == 0) return null
        var node = 1
        while (node < leaves) {
            node *= 2
            if (counts[node] == 0) node++
        }
        return values[node - leaves]
    }
}

/** The target retention that was in force at each moment of the logical order. */
internal class TargetsInForce(
    private val proposed: Double,
    private val orders: DoubleArray,
    private val values: DoubleArray,
) {
    val size: Int get() = values.size
    val last: Double get() = if (values.isEmpty()) proposed else values[size - 1]
    fun valueAt(n: Int): Double = values[n]

    /** How many changes there are up to an order, which is included. */
    fun countUpTo(order: Double): Int {
        var from = 0
        var to = size
        while (from < to) {
            val middle = (from + to) / 2
            if (orders[middle] <= order) from = middle + 1 else to = middle
        }
        return from
    }

    /** The one that was in force once the changes up to an order were known. */
    fun at(order: Double): Double = countUpTo(order).let { if (it == 0) proposed else values[it - 1] }
}

/** The target retention of a section through time. */
internal class Timeline(
    private val counting: TargetsInForce,
    /** As if nothing had been undone, or `null` if nothing was. */
    private val withUndone: TargetsInForce?,
    rules: ScheduleRules,
) {
    private val onIncrease = rules.onTargetIncrease

    /** The lowest one from each change on. */
    private val lowest = DoubleArray(counting.size).also { all ->
        for (n in all.indices.reversed()) {
            all[n] = if (n == all.lastIndex) counting.valueAt(n) else minOf(counting.valueAt(n), all[n + 1])
        }
    }

    /** The one that is in force now. */
    val now: Double get() = counting.last

    fun at(order: Double): Double = counting.at(order)

    /** Whether a device that knew the changes up to [known] took its target from one that was undone. */
    fun isFromUndone(used: Double, known: Double): Boolean =
        withUndone != null && used == withUndone.at(known) && used != counting.at(known)

    /**
     * The target with which a date is decided, if the device knew the changes up to [known] and decided it with [used].
     *
     * Lowering it applies to everything at once. Raising it does not move what already has a date, unless the course
     * says so: it would bring the reviews of several weeks to a single day.
     */
    fun targetFor(known: Double, used: Double?): Double {
        val after = counting.countUpTo(known)
        val then = at(known)
        if (onIncrease == OnTargetIncrease.RESCHEDULE) return if (after < counting.size) now else then
        val lowestLater = if (after < lowest.size) lowest[after] else then
        return minOf(then, used ?: then, lowestLater)
    }
}

/** When each item was started over. */
internal class ResetMark(
    val entry: Entry,
    val counts: Boolean,
) {
    val order: Double = entry.place
    val fact: Fact.Reset get() = entry.event.fact as Fact.Reset
}

/** Every reset of a course, in the logical order. */
internal class Resets(val marks: List<ResetMark>) {
    private val latest = textMap<ResetMark>()

    /** Those that were undone, unless another one with the same order counts, and what each one knew. */
    private val known = KnownOrders(buildMap {
        for (mark in marks) if (!mark.counts) {
            val before = mark.fact.knownReset?.toDouble() ?: Double.NEGATIVE_INFINITY
            put(mark.order, maxOf(before, get(mark.order) ?: Double.NEGATIVE_INFINITY))
        }
        for (mark in marks) if (mark.counts) remove(mark.order)
    })

    init {
        for (mark in marks) if (mark.counts) for (item in mark.fact.items) latest[item] = mark
    }

    fun latestOf(item: String): ResetMark? = latest[item]

    /** The order up to which a device knew the resets, if it said that it knew [named]. */
    fun knownUpTo(named: Long?): Double = if (named == null) Double.NEGATIVE_INFINITY else known.upTo(named.toDouble())
}

/** The exercises that were faulty. None of their answers counts. */
internal fun withdrawnExercises(entries: List<Entry>): TextMap<Unit> = textMap<Unit>().also { all ->
    for (entry in entries) (entry.event.fact as? Fact.Withdrawal)?.let { all[it.exercise] = Unit }
}
