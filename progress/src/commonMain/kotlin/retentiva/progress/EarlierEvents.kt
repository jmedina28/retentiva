/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/. */

package retentiva.progress

import retentiva.textmap.TextMap
import retentiva.textmap.textMap

/**
 * What was asked cannot be known without the whole history, and this one comes from a snapshot. The app reads what it
 * has saved, makes a new [History] and new calendars with everything, and asks again. Nothing has changed.
 */
class WholeHistoryNeededException : IllegalStateException(
    "This needs the whole history, and only a snapshot was opened. Read the saved events and start again from them",
)

/** The orders that a device has given, or only the last ones. */
internal class GivenOrders(val sorted: List<Long>, val areAll: Boolean) {
    /** Whether the device has given this one. */
    operator fun contains(order: Long): Boolean {
        if (sorted.binarySearch(order) >= 0) return true
        if (!areAll && order < sorted.first()) throw WholeHistoryNeededException()
        return false
    }

    fun with(more: List<Long>): GivenOrders {
        val all = (sorted + more).distinct().sorted()
        return if (all.size <= KEPT) GivenOrders(all, areAll) else GivenOrders(all.takeLast(KEPT), areAll = false)
    }

    companion object {
        /** Two events of a device with the same order are recorded nearly at once, so only the last ones are kept. */
        const val KEPT = 1000
        val NONE = GivenOrders(emptyList(), areAll = true)
    }
}

/**
 * What has to be known of the events of a log to go on from them without having them. Only what happens next can be
 * added: what sorts after everything that is known about the same thing, and cannot change anything earlier.
 */
internal class EarlierEvents(
    /** How many there are, besides those that the log does have. */
    val count: Int,
    val needsUpdate: Boolean,
    val latest: LatestKnown,
    /** Every range that was ever undone, by device. The events that name no device are under an empty name. */
    val ranges: TextMap<List<VoidTarget.Range>>,
    /** The times of the events that some void or amendment names, sorted. */
    val voidedTimes: List<Long>,
    val given: TextMap<GivenOrders>,
) {
    /** Whether an event only adds something at the end. */
    fun isNext(event: Event, latest: LatestKnown): Boolean {
        val device = event.device ?: return false
        if (event.origin.isNotEmpty() || voidedTimes.binarySearch(event.time) >= 0) return false
        if (ranges[device].orEmpty().any { event.order in it.order && event.time in it.time }) return false
        // Either it is already known, or another device believes that it is this one.
        if (given[device]?.contains(event.order) == true) return false
        return when (val fact = event.fact) {
            is Fact.Answer -> {
                val prior = latest.priorAnswers[fact.item]
                isLast(event, latest) && (prior == null || prior < event.time)
            }
            is Fact.Introduction, is Fact.Exclusion, is Fact.Advance -> isLast(event, latest)
            is Fact.Setting, is Fact.Reading, is Fact.Activity, is Fact.Import, is Fact.Summary -> true
            // These change what other events mean.
            is Fact.Amendment, is Fact.Void, is Fact.Withdrawal, is Fact.Reset, is Fact.Baseline,
            is Fact.PriorAnswer, is Fact.Unknown,
            -> false
        }
    }

    private fun isLast(event: Event, latest: LatestKnown): Boolean {
        val before = latest.before(event.fact)
        return before == null || before < event.order
    }

    companion object {
        /** Of a log without events. */
        fun none() = EarlierEvents(0, false, LatestKnown(), textMap(), emptyList(), textMap())
    }
}

/** What a snapshot keeps as it is, because there is little of it and other events depend on it. */
internal val Fact.isKeptWhole: Boolean get() = this is Fact.Setting || this is Fact.Reset || this is Fact.Withdrawal
