/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/. */

package retentiva.progress

import retentiva.textmap.EngineInternal
import retentiva.textmap.TextMap
import retentiva.textmap.textMap

/* What a snapshot keeps of a history. What it has of each calendar is in the module of the memory. */

@EngineInternal
fun History.writeTo(snapshot: SnapshotWriter) {
    val logs = summaries()
    snapshot.line(logs.size)
    for ((course, log) in logs) {
        val earlier = log.earlier
        val latest = earlier.latest
        snapshot.line(course, earlier.count, earlier.needsUpdate, latest.time)
        snapshot.write(latest.items)
        snapshot.write(latest.resets)
        snapshot.write(latest.readings)
        snapshot.write(latest.settings)
        snapshot.write(latest.priorAnswers)
        snapshot.line(*buildList { latest.models.forEach { name, _ -> add(name) } }.toTypedArray())
        snapshot.line(*earlier.voidedTimes.toTypedArray())
        snapshot.line(earlier.ranges.size)
        earlier.ranges.forEach { device, ranges ->
            snapshot.line(device, *ranges.flatMap {
                listOf(it.order.first, it.order.last, it.time.first, it.time.last)
            }.toTypedArray())
        }
        snapshot.line(earlier.given.size)
        earlier.given.forEach { device, own -> snapshot.line(device, own.areAll, *own.sorted.toTypedArray()) }
        snapshot.line(log.marks.size)
        for ((event, counts) in log.marks) snapshot.line(counts, writeEvent(event))
    }
}

private fun SnapshotWriter.write(orders: TextMap<Long>) {
    line(orders.size)
    orders.forEach { name, order -> line(order, name) }
}

@EngineInternal
fun historyFrom(study: String, snapshot: SnapshotReader): History {
    val logs = LinkedHashMap<String, LogSummary>()
    repeat(snapshot.next().whole(0)) {
        val head = snapshot.next()
        val latest = LatestKnown()
        latest.time = head.numberOrNull(3)?.toLong()
        for (orders in listOf(latest.items, latest.resets, latest.readings, latest.settings, latest.priorAnswers)) {
            repeat(snapshot.next().whole(0)) { snapshot.next().let { orders[it.text(1)] = it.long(0) } }
        }
        snapshot.next().run { for (n in 0 until size) textOrNull(n)?.let { latest.models[it] = Unit } }
        val voidedTimes = snapshot.next().run { (0 until size).mapNotNull { numberOrNull(it)?.toLong() } }
        val ranges = textMap<List<VoidTarget.Range>>()
        repeat(snapshot.next().whole(0)) {
            val line = snapshot.next()
            val device = line.textOrNull(0)
            ranges[device ?: ""] = (1 until line.size step 4).map {
                VoidTarget.Range(device, line.long(it)..line.long(it + 1), line.long(it + 2)..line.long(it + 3))
            }
        }
        val given = textMap<GivenOrders>()
        repeat(snapshot.next().whole(0)) {
            val line = snapshot.next()
            given[line.text(0)] = GivenOrders((2 until line.size).map(line::long), line.flag(1))
        }
        val marks = List(snapshot.next().whole(0)) {
            val line = snapshot.next()
            requireNotNull(readEvent(line.text(1)).event) { "An event is damaged" } to line.flag(0)
        }
        val earlier = EarlierEvents(head.whole(1), head.flag(2), latest, ranges, voidedTimes, given)
        logs[head.text(0)] = LogSummary(earlier, marks)
    }
    return History.from(study, logs)
}
