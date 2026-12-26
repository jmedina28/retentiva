/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/. */

package retentiva.progress

import retentiva.textmap.TextMap
import retentiva.textmap.getOrPut
import retentiva.textmap.textMap

/** A void of what a device recorded during a period. */
internal class RangeVoid(val void: Entry, val range: VoidTarget.Range) {
    val first: Double = range.order.first.toDouble()

    val last: Double = range.order.last.toDouble()
}

/** Every range of a log, by device. */
internal class RangeVoids(ranges: List<RangeVoid>) {
    private val byDevice = textMap<MutableList<RangeVoid>>()

    init {
        for (one in ranges) byDevice.getOrPut(one.range.device.asKey) { mutableListOf() } += one
    }

    fun of(device: String?): List<RangeVoid> = byDevice[device.asKey].orEmpty()

    fun all(): TextMap<List<VoidTarget.Range>> = textMap<List<VoidTarget.Range>>().also { all ->
        byDevice.forEach { device, own -> all[device] = own.map { it.range } }
    }

    fun sweep() = Sweep(byDevice)

    /**
     * Says what is inside a range, going from the last event to the first in the order that each one has written.
     *
     * Looking at every range for every event would take minutes with a file made on purpose. Going backwards, each
     * range is started and ended once.
     */
    class Sweep(ranges: TextMap<MutableList<RangeVoid>>) {
        private val devices = textMap<DeviceSweep>()

        init {
            ranges.forEach { device, own -> devices[device] = DeviceSweep(own) }
        }

        /** The void of this range has just been passed, and it holds. */
        fun start(range: RangeVoid) = devices[range.range.device.asKey]!!.allow(range)

        fun covers(entry: Entry): Boolean =
            devices[entry.event.device.asKey]?.covers(entry.order, entry.event.time) ?: false
    }
}

/** An empty text is never a device. */
private val String?.asKey: String get() = this ?: ""

private class DeviceSweep(ranges: List<RangeVoid>) {
    private class Slot(val range: RangeVoid) {
        var isAllowed = false
        var isActive = false
    }

    private val byLast = ranges.map(::Slot).sortedByDescending { it.range.last }
    private val byFirst = byLast.sortedByDescending { it.range.first }
    private val slots = HashMap<RangeVoid, Slot>().also { all -> for (slot in byLast) all[slot.range] = slot }
    private val starts = CountedTimes(ranges.map { it.range.time.first })
    private val ends = CountedTimes(ranges.map { it.range.time.last })
    private var reached = 0
    private var ended = 0
    private var order = Double.POSITIVE_INFINITY

    fun allow(range: RangeVoid) {
        val slot = slots.getValue(range)
        slot.isAllowed = true
        // Its end is here or later. If it is earlier, it starts when it is reached.
        if (range.last >= order) activate(slot)
    }

    fun covers(order: Double, time: Long): Boolean {
        this.order = order
        while (reached < byLast.size && byLast[reached].range.last >= order) activate(byLast[reached++])
        while (ended < byFirst.size && byFirst[ended].range.first > order) finish(byFirst[ended++])
        return starts.upTo(time) - ends.before(time) > 0
    }

    private fun activate(slot: Slot) {
        if (!slot.isAllowed || slot.isActive || slot.range.first > order) return
        slot.isActive = true
        count(slot, 1)
    }

    private fun finish(slot: Slot) {
        if (!slot.isActive) return
        slot.isActive = false
        slot.isAllowed = false
        count(slot, -1)
    }

    private fun count(slot: Slot, amount: Int) {
        starts.add(slot.range.range.time.first, amount)
        ends.add(slot.range.range.time.last, amount)
    }
}

/** How many times there are up to one of them. It is a Fenwick tree: adding and asking take a few steps. */
private class CountedTimes(times: List<Long>) {
    private val sorted = times.distinct().sorted()
    private val tree = IntArray(sorted.size + 1)

    fun add(time: Long, amount: Int) {
        var n = sorted.binarySearch(time) + 1
        while (n < tree.size) {
            tree[n] += amount
            n += n and -n
        }
    }

    fun upTo(time: Long): Int = sum(sorted.binarySearch(time).let { if (it >= 0) it + 1 else -it - 1 })
    fun before(time: Long): Int = sum(sorted.binarySearch(time).let { if (it >= 0) it else -it - 1 })

    private fun sum(count: Int): Int {
        var n = count
        var sum = 0
        while (n > 0) {
            sum += tree[n]
            n -= n and -n
        }
        return sum
    }
}
