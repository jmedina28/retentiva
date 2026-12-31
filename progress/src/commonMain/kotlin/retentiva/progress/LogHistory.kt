/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/. */

package retentiva.progress

import retentiva.textmap.EngineInternal
import retentiva.textmap.getOrPut
import retentiva.textmap.textMap
import kotlin.math.abs

internal const val ALREADY_UNDONE = "It is already undone. To bring it back, undo what undid it"

/** What changed in a log when some events were added to it. */
class LogChange internal constructor(
    /** The events that were not known, or that were known only from an import. */
    val added: List<Event>,
    /** Those that now count and did not. */
    val started: List<Event>,
    /** Those that counted and no longer do. */
    val stopped: List<Event>,
) {
    internal companion object {
        val NONE = LogChange(emptyList(), emptyList(), emptyList())
    }
}

/**
 * The events of one log, merged: that of a course, or that of the whole study. It belongs to a [History].
 *
 * It only grows. Undoing something is adding a void, and it gives the same result whatever the order in which the
 * events arrive and however many times each one does.
 */
class LogHistory internal constructor(
    /** `null` in the log of the whole study. */
    val course: String?,
    private val undoneElsewhere: () -> UndoneImports,
    /** What is known of the events that a snapshot left out, or `null` if they are all here. */
    private val earlier: EarlierEvents? = null,
) {
    /** Every event with its copies, in the logical order. From a snapshot, only some of them. */
    private var groups: MutableList<List<Entry>> = mutableListOf()
    private var counting: MutableList<Entry> = mutableListOf()
    private var validity = Validity.of(emptyList(), undoneElsewhere(), course == null).first
    private var latest: LatestKnown? = earlier?.latest

    /** The orders that each device has been given here, although their events may not have been added yet. */
    private val promised = textMap<HashSet<Long>>()

    /** Whether every event is here. If not, it comes from a snapshot. */
    val isWhole: Boolean get() = earlier == null

    private fun requireWhole() {
        if (!isWhole) throw WholeHistoryNeededException()
    }

    /** All of them, to save or to send. An event that several imports brought is once for each one. */
    val events: List<Event>
        get() {
            requireWhole()
            return groups.flatMap { copies -> copies.map { it.event } }
        }

    /** Those that count, in the logical order. Without those that were undone and those that are not understood. */
    val valid: List<Event>
        get() {
            requireWhole()
            return counting.map { it.event }
        }

    /** The same. From a snapshot, only those that change what others mean, and those added later. */
    @EngineInternal
    val validEntries: List<Entry> get() = counting

    /** Every event, each one once, also those that were undone. From a snapshot, the same ones as above. */
    @EngineInternal
    val allEntries: List<Entry> get() = groups.map { it.first() }

    @EngineInternal
    fun entryOf(event: Event): Entry = Entry(event)

    val size: Int get() = (earlier?.count ?: 0) + groups.sumOf { it.size }

    /** Whether some event needs a newer version of the program. The dates may then be wrong. */
    val needsUpdate: Boolean
        get() = earlier?.needsUpdate == true || groups.any { it.first().event.needsUpdate }

    /** The names of the memory models with which the events that count were decided. */
    val models: List<String> get() = buildList { latest().models.forEach { name, _ -> add(name) } }.sorted()

    /** The latest time of what a device recorded, if it counts. */
    val latestTime: Long? get() = latest().time

    internal val undoneHere: UndoneImports get() = validity.undoneHere

    /** Whether these events can be added. From a snapshot, only what goes at the end can. */
    fun accepts(events: Collection<Event>): Boolean {
        if (earlier == null) return true
        // Those of one item are compared with the others that come with them when they are added.
        return different(events).filter { !isKnown(it) }.all { earlier.isNext(it.event, latest()) }
    }

    private fun isKnown(entry: Entry): Boolean {
        val n = groups.binarySearch { ByPlace.compare(it.first(), entry) }
        return n >= 0 && groups[n].first().event.origin.isEmpty()
    }

    internal fun add(events: Collection<Event>): LogChange {
        if (earlier != null) return addNext(events)
        val added = mutableListOf<Entry>()
        var isSimple = true
        if (events.size > FEW) {
            isSimple = false
            merge(events.map(::Entry).sortedWith(ByPlace.then(ByOrigin)), added)
        } else {
            for (event in events) {
                val entry = Entry(event)
                val n = groups.binarySearch { ByPlace.compare(it.first(), entry) }
                if (n < 0) {
                    groups.add(-n - 1, listOf(entry))
                    added += entry
                    isSimple = isSimple && isSimple(event)
                } else {
                    val copies = withCopy(groups[n], entry) ?: continue
                    groups[n] = copies
                    added += entry
                    isSimple = false
                }
            }
        }
        if (added.isEmpty()) return LogChange.NONE
        if (!isSimple) return recount(added)
        val standing = added.filter { validity.counts(listOf(it)) }
        for (entry in standing) latest?.see(entry.event)
        val started = standing.filter { it.event.fact !is Fact.Unknown }
        for (entry in started) counting.add(-counting.binarySearch(entry, ByPlace) - 1, entry)
        return LogChange(added.map { it.event }, started.map { it.event }, emptyList())
    }

    /** Adds what goes at the end of a log that comes from a snapshot. */
    private fun addNext(events: Collection<Event>): LogChange {
        val entries = different(events).filter { !isKnown(it) }
        for (entry in entries) {
            groups.add(-groups.binarySearch { ByPlace.compare(it.first(), entry) } - 1, listOf(entry))
            counting.add(-counting.binarySearch(entry, ByPlace) - 1, entry)
            latest().see(entry.event)
        }
        val added = entries.map { it.event }
        return LogChange(added, added, emptyList())
    }

    /** What cannot change whether any other event counts, and counts whatever the others say. */
    private fun isSimple(event: Event) =
        event.fact !is Fact.Void && event.device != null && (event.fact as? Fact.Amendment)?.answer?.checksum == null

    private fun merge(sorted: List<Entry>, added: MutableList<Entry>) {
        val merged = ArrayList<List<Entry>>(groups.size + sorted.size)
        var n = 0
        var from = 0
        while (from < sorted.size) {
            val entry = sorted[from]
            var to = from + 1
            while (to < sorted.size && ByPlace.compare(sorted[to], entry) == 0) to++
            while (n < groups.size && ByPlace.compare(groups[n].first(), entry) < 0) merged += groups[n++]
            val isKnown = n < groups.size && ByPlace.compare(groups[n].first(), entry) == 0
            merged += withCopies(if (isKnown) groups[n++] else emptyList(), sorted.subList(from, to), added)
            from = to
        }
        while (n < groups.size) merged += groups[n++]
        groups = merged
    }

    /** The copies of an event with some more, both sorted by their origin. */
    private fun withCopies(copies: List<Entry>, more: List<Entry>, added: MutableList<Entry>): List<Entry> {
        if (more.size == 1) {
            if (copies.isEmpty()) return listOf(more.single()).also { added += it }
            return withCopy(copies, more.single())?.also { added += more.single() } ?: copies
        }
        if (copies.firstOrNull()?.event?.origin?.isEmpty() == true) return copies
        val all = ArrayList<Entry>(copies.size + more.size)
        var n = 0
        for (entry in more) {
            while (n < copies.size && ByOrigin.compare(copies[n], entry) < 0) all += copies[n++]
            if (n < copies.size && ByOrigin.compare(copies[n], entry) == 0) continue
            if (all.isNotEmpty() && ByOrigin.compare(all.last(), entry) == 0) continue
            all += entry
            added += entry
            // The one without an import goes first, and then the others are not needed.
            if (entry.event.origin.isEmpty()) return more.take(1)
        }
        while (n < copies.size) all += copies[n++]
        return all
    }

    /** The copies of an event with one more, or `null` if it adds nothing. */
    private fun withCopy(copies: List<Entry>, entry: Entry): List<Entry>? {
        // What the learner did here does not need the copy that an import brings: undoing it would not remove it.
        if (copies.first().event.origin.isEmpty()) return null
        if (entry.event.origin.isEmpty()) return listOf(entry)
        val n = copies.binarySearch(entry, ByOrigin)
        return if (n >= 0) null else copies.take(-n - 1) + entry + copies.drop(-n - 1)
    }

    /** Looks again at which events count. */
    internal fun recount(): LogChange = recount(emptyList())

    private fun recount(added: List<Entry>): LogChange {
        val (now, entries) = Validity.of(groups, undoneElsewhere(), course == null)
        val before = counting
        validity = now
        counting = entries.toMutableList()
        latest = null
        val started = mutableListOf<Event>()
        val stopped = mutableListOf<Event>()
        var n = 0
        for (entry in entries) {
            while (n < before.size && ByPlace.compare(before[n], entry) < 0) stopped += before[n++].event
            if (n < before.size && ByPlace.compare(before[n], entry) == 0) n++ else started += entry.event
        }
        while (n < before.size) stopped += before[n++].event
        return LogChange(added.map { it.event }, started, stopped)
    }

    private fun latest(): LatestKnown = latest ?: LatestKnown().also { all ->
        for (entry in counting) all.see(entry.event)
        for (copies in groups) {
            val event = copies.first().event
            if (event.fact is Fact.Unknown && validity.counts(copies)) all.see(event)
        }
        latest = all
    }

    /** The order of the latest reset that is known of an item. */
    fun latestReset(item: String): Long? = latest().resets[item]

    /** The order of the latest change that is known of a setting, in any section. */
    fun latestChange(setting: String): Long? = latest().settings[setting]

    /** Those of these events that adding them would add, each one once. */
    internal fun missingFrom(events: Collection<Event>): List<Event> {
        requireWhole()
        return different(events).filter { entry ->
            val n = groups.binarySearch { ByPlace.compare(it.first(), entry) }
            n < 0 || withCopy(groups[n], entry) != null
        }.map { it.event }
    }

    /** In the logical order, each one once. A table would be slow with names chosen on purpose. */
    private fun different(events: Collection<Event>): List<Entry> {
        val sorted = events.map(::Entry).sortedWith(ByPlace.then(ByOrigin))
        return sorted.filterIndexed { n, entry ->
            n == 0 || ByPlace.compare(sorted[n - 1], entry) != 0 || ByOrigin.compare(sorted[n - 1], entry) != 0
        }
    }

    /** How many of these events are not known in any way, not even from an import. */
    internal fun countUnknown(events: Collection<Event>): Int {
        requireWhole()
        return events.map(::Entry).sortedWith(ByPlace).let { all ->
            all.indices.count { n ->
                val isRepeated = n > 0 && ByPlace.compare(all[n - 1], all[n]) == 0
                !isRepeated && groups.binarySearch { ByPlace.compare(it.first(), all[n]) } < 0
            }
        }
    }

    /** The highest order that an import brought. */
    internal fun highestFrom(import: String): Long? {
        requireWhole()
        var highest: Long? = null
        for (copies in groups) for (copy in copies) {
            if (import in copy.event.origin) highest = maxOf(highest ?: copy.event.order, copy.event.order)
        }
        return highest
    }

    /**
     * The event that has to be saved for something that has just happened: with its order, and with what this device
     * knew. It is not in the log until it is added. Add each one before asking for the next: if not, the second does
     * not know the first.
     *
     * [time] is what the clock of the device says, right or wrong. What cannot be right is an
     * [IllegalArgumentException]: a study day that is far from that time, undoing or amending what is not here, or
     * undoing an event that is already undone.
     *
     * From a snapshot, it throws [WholeHistoryNeededException] with what could not be added later.
     */
    fun eventFor(fact: Fact, time: Long, device: String, deviceType: String? = null): Event {
        require(!(fact is Fact.Void && fact.target is VoidTarget.WholeImport)) { "Use undoImport of the whole history" }
        require(isItsPlace(fact)) {
            val name = if (fact is Fact.Setting) "The setting ${fact.name}" else "An event of the kind ${fact.kind}"
            if (course == null) "$name goes in the log of a course, and this is that of the whole study"
            else "$name goes in the log of the whole study, and this is that of a course"
        }
        require(fact !is Fact.Setting || fact.section == null || fact.name !in OF_NO_SECTION) {
            "The setting ${(fact as Fact.Setting).name} is not of a section. Leave out its section"
        }
        if (isWhole) requireKnown(fact)
        return eventAfter(latest().before(fact), fact, time, device, deviceType)
    }

    /** It could be saved, but it would change nothing, and the learner would believe that it did. */
    private fun requireKnown(fact: Fact) {
        if (fact is Fact.Void) {
            val named = (fact.target as? VoidTarget.OneEvent)?.event ?: return
            require(named.kind != IMPORT) { "Use undoImport, which also undoes everything that the import brought" }
            val key = keyOf(named)
            val found = groups.filter {
                val event = it.first().event
                event.time == named.time && keyOf(event.reference) == key &&
                    (named.checksum == null || named.checksum == event.checksum)
            }
            require(found.isNotEmpty()) {
                "What is undone is not in this log. It may be in that of another course, or in that of the whole study"
            }
            // With two voids, undoing one of them would not bring it back.
            require(found.any(::isStanding)) { ALREADY_UNDONE }
        }
        if (fact is Fact.Amendment) {
            val named = allEntries.map { it.event }.filter {
                it.fact is Fact.Answer && it.time == fact.answer.time && it.order == fact.answer.order &&
                    it.device == fact.answer.device
            }
            require(named.isNotEmpty()) { "The answer that is amended is not in this log" }
            require(named.any { (it.fact as Fact.Answer).item == fact.item }) { "That answer is of another item" }
        }
    }

    /** Whether it has not been undone. What is not understood is never among those that count. */
    private fun isStanding(copies: List<Entry>): Boolean {
        val first = copies.first()
        return if (first.event.fact is Fact.Unknown) validity.counts(copies)
        else counting.binarySearch(first, ByPlace) >= 0
    }

    /** Some kinds only have an effect in the log of a course, and others only in that of the whole study. */
    private fun isItsPlace(fact: Fact) = when (fact) {
        is Fact.Setting -> when (fact.name) {
            Fact.Setting.DAILY_MINUTES, Fact.Setting.LIMIT_NEW_MATERIAL -> course == null
            in SettingShape.known -> course != null
            else -> true
        }
        is Fact.Import -> course == null
        is Fact.Activity, is Fact.Summary, is Fact.Void, is Fact.Unknown -> true
        else -> course != null
    }

    /** The study day of what is recorded when it happens. */
    private fun dayOf(fact: Fact): Int? = when (fact) {
        is Fact.Answer -> fact.day
        is Fact.Introduction -> fact.day
        is Fact.Reading -> fact.day
        is Fact.Activity -> fact.day
        is Fact.Import -> fact.day
        else -> null
    }

    internal fun eventAfter(before: Long?, fact: Fact, time: Long, device: String, deviceType: String?): Event {
        val day = dayOf(fact)
        require(day == null || abs(day - time.floorDiv(MILLISECONDS_OF_A_DAY)) <= FARTHEST_DAY) {
            "The day is not the study day of that time. See studyDay"
        }
        val informed = when (fact) {
            is Fact.Answer -> {
                val isDecided = fact.counts && !fact.isRepeat
                val change = if (isDecided) latestChange(Fact.Setting.TARGET_RETENTION) ?: 0 else null
                fact.copy(knownReset = latestReset(fact.item), knownTargetChange = change)
            }
            is Fact.Introduction -> fact.copy(knownReset = latestReset(fact.item))
            is Fact.Exclusion -> fact.copy(knownReset = latestReset(fact.item))
            is Fact.Advance -> fact.copy(knownReset = latestReset(fact.item))
            is Fact.Reset -> fact.copy(knownReset = fact.items.mapNotNull(::latestReset).maxOrNull())
            is Fact.Setting -> fact.copy(knownChange = latestChange(fact.name))
            is Fact.Amendment -> fact.copy(answer = fact.answer.copy(checksum = checksumOf(fact)))
            is Fact.Void -> fact.copy(target = withItsChecksum(fact.target))
            else -> fact
        }
        val after = maxOf(time, if (before == null) time else minOf(before, LARGEST_ORDER - 1) + 1)
        val event = Event(time, informed, freeOrder(after, time, device), device, deviceType)
        // As it will be read back: with the numbers rounded, and without half a character.
        val saved = readEvent(writeEvent(event)).event!!
        // Before anybody saves it.
        if (earlier != null && !earlier.isNext(saved, latest())) throw WholeHistoryNeededException()
        promised.getOrPut(device) { HashSet() } += saved.order
        return saved
    }

    /**
     * What the answer that is amended said, if it has no device: undoing its import and bringing in another one can
     * leave another answer in its place.
     */
    private fun checksumOf(fact: Fact.Amendment): String? =
        lastSeen { fact.answer.isOf(it) && (it.fact as? Fact.Answer)?.item == fact.item }?.checksum

    /** The same for what is undone, if whoever names it did not say it. */
    private fun withItsChecksum(target: VoidTarget): VoidTarget {
        val named = (target as? VoidTarget.OneEvent)?.event ?: return target
        if (named.device != null || named.checksum != null) return target
        val key = keyOf(named)
        val event = lastSeen { it.time == named.time && keyOf(it.reference) == key }
        return if (event?.checksum == null) target else VoidTarget.OneEvent(event.reference)
    }

    /** Of the events with the same name, the one that the learner saw: one that counts goes before any other. */
    private fun lastSeen(isNamed: (Event) -> Boolean): Event? =
        (counting.lastOrNull { isNamed(it.event) } ?: allEntries.lastOrNull { isNamed(it.event) })?.event

    /** The first order that this device has not given, out of any period of it that was ever undone. */
    private fun freeOrder(from: Long, time: Long, device: String): Long {
        var order = from
        val ranges = rangesOf(device).filter { time in it.time }.sortedBy { it.order.first }
        var n = 0
        while (order < LARGEST_ORDER) {
            // From the first one on, so that going through many takes a single pass.
            while (n < ranges.size && ranges[n].order.last < order) n++
            val range = ranges.getOrNull(n)?.order
            if (range != null && order in range) order = minOf(range.last, LARGEST_ORDER - 1) + 1
            else if (hasGiven(order, device)) order++
            else break
        }
        return order
    }

    /** Every period of a device that was ever undone. */
    private fun rangesOf(device: String): List<VoidTarget.Range> =
        if (earlier == null) validity.ranges.of(device).map { it.range } else earlier.ranges[device].orEmpty()

    private fun hasGiven(order: Long, device: String): Boolean {
        if (promised[device]?.contains(order) == true) return true
        if (earlier?.given?.get(device)?.contains(order) == true) return true
        val place = order.toDouble()
        var n = groups.binarySearch { if (it.first().place < place) -1 else 1 }.let { -it - 1 }
        while (n < groups.size && groups[n].first().place == place) {
            val event = groups[n++].first().event
            if (event.device == device && event.fact !is Fact.Baseline) return true
        }
        return false
    }

    /** What a snapshot has to keep of this log. */
    internal fun summary(): LogSummary {
        val marks = groups.map { it.first() }.filter { it.event.fact.isKeptWhole }
        val holding = HashSet<Entry>().also { all -> counting.filterTo(all) { it.event.fact.isKeptWhole } }
        val orders = textMap<MutableList<Long>>()
        for (copies in groups) {
            val event = copies.first().event
            // A baseline comes from another program, and no device gave its order.
            if (event.fact !is Fact.Baseline) orders.getOrPut(event.device ?: "") { mutableListOf() } += event.order
        }
        val given = textMap<GivenOrders>()
        earlier?.given?.forEach { device, own -> given[device] = own }
        orders.forEach { device, own -> given[device] = (given[device] ?: GivenOrders.NONE).with(own) }
        val left = EarlierEvents(
            size - marks.size, needsUpdate, latest(), earlier?.ranges ?: validity.ranges.all(),
            earlier?.voidedTimes ?: namedTimes(), given,
        )
        return LogSummary(left, marks.map { it.event to (it in holding) })
    }

    /** The times of the events that a void or an amendment names. Some of them may not have arrived yet. */
    private fun namedTimes(): List<Long> {
        val amended = counting.mapNotNull { (it.event.fact as? Fact.Amendment)?.answer?.time }
        val all = (validity.namedTimes + amended).sorted()
        return all.filterIndexed { n, time -> n == 0 || all[n - 1] != time }
    }

    /** Puts back what a snapshot keeps as it is, which is in the logical order. */
    internal fun restore(marks: List<Pair<Event, Boolean>>) {
        for ((event, counts) in marks) {
            val entry = Entry(event)
            groups += listOf(entry)
            if (counts) counting += entry
        }
    }

    private companion object {
        /** With more events than these, going through the whole log once is faster than looking for each one. */
        const val FEW = 16

        const val IMPORT = "import"

        /** With a section, they would be kept without any effect. */
        val OF_NO_SECTION = SettingShape.known.keys -
            listOf(Fact.Setting.TARGET_RETENTION, Fact.Setting.TARGET_AFTER_CATCHING_UP, Fact.Setting.STUDIED)

        /** In days of UTC. A study day can end at any hour, and anywhere in the world. */
        const val FARTHEST_DAY = 2
    }
}

/** What a snapshot keeps of a log: a summary, and the events on which others depend, with whether each one counts. */
internal class LogSummary(val earlier: EarlierEvents, val marks: List<Pair<Event, Boolean>>)
