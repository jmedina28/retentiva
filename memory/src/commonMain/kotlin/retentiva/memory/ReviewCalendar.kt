/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/. */

package retentiva.memory

import retentiva.progress.AnswerResult
import retentiva.progress.ByPlace
import retentiva.progress.Checksum
import retentiva.progress.Entry
import retentiva.progress.Event
import retentiva.progress.Fact
import retentiva.progress.History
import retentiva.progress.HistoryChange
import retentiva.progress.LogChange
import retentiva.progress.NEVER
import retentiva.progress.VoidTarget
import retentiva.progress.WholeHistoryNeededException
import retentiva.progress.readEvent
import retentiva.progress.writeEvent
import retentiva.textmap.EngineInternal
import retentiva.textmap.TextMap
import retentiva.textmap.getOrPut
import retentiva.textmap.textMap

/** The version of the engine. It is stored with each date and each correction, to know which rules they came from. */
const val ENGINE_VERSION: String = "0.3"

/** How busy a day already is, from 0 on, to choose among those that are almost as good. Infinite if it is a day off. */
fun interface Workload {
    fun on(day: Int): Double
}

/**
 * What is known of each item of a course and when it comes back, computed from its history.
 *
 * It only has conclusions, and all of them can be computed again. The app saves the event that [eventFor] gives, and
 * only then adds it to the history and tells the calendar with [update]:
 *
 *     val event = calendar.eventFor(answer, time, device)
 *     // Save it here. If that fails, nothing has happened.
 *     calendar.update(history.add(course, listOf(event)))
 */
class ReviewCalendar internal constructor(
    @property:EngineInternal val history: History,
    val course: String,
    internal val syllabus: Syllabus,
    @property:EngineInternal val model: MemoryModel,
    saved: SavedCalendar?,
) {
    /** From the whole history. To open a course sooner, see [openSnapshot]. */
    constructor(history: History, course: String, syllabus: Syllabus, model: MemoryModel = Fsrs6()) :
        this(history, course, syllabus, model, null)

    /** The version of the course that it was made with, or `null` if it has none. */
    val version: String? get() = syllabus.version

    private val log = history.log(course)
    private var context = contextNow()

    /** The events that count of each item, in the logical order. From a snapshot, nobody knows them. */
    private val entries = textMap<MutableList<Entry>>()
    private val tracks = saved?.tracks ?: textMap()
    private val recent = saved?.recent ?: RecentAnswers()

    /** The items with some event that the course does not have. */
    private val missing = saved?.missing ?: textMap()

    /** From a snapshot, what has already been taken in. With the whole history, doing it again changes nothing. */
    private val taken = HashSet<LogChange>()

    init {
        if (saved == null) {
            requireWhole()
            for (entry in log.validEntries) itemOf(entry.event.fact)?.let { item ->
                entries.getOrPut(item) { mutableListOf() } += entry
            }
            entries.forEach { item, _ -> recompute(item) }
        } else {
            tracks.forEach { item, track -> settle(track, syllabus.find(item)!!) }
        }
    }

    private fun requireWhole() {
        if (!history.isWhole) throw WholeHistoryNeededException()
    }

    /** What a snapshot keeps of this calendar. */
    internal fun saved(): SavedCalendar {
        tracks.forEach { item, _ -> syllabus.find(item)!!.section.let { recentOf(it) } }
        return SavedCalendar(tracks, missing, recent)
    }

    private fun contextNow(): Context {
        val valid = log.validEntries
        val counting = HashSet<Entry>()
        for (entry in valid) if (isMark(entry.event.fact)) counting += entry
        val marks = log.allEntries.filter { isMark(it.event.fact) }
        return Context(
            syllabus,
            model,
            Targets(marks.mapNotNull { targetChangeOf(it, it in counting) }, syllabus),
            Resets(marks.filter { it.event.fact is Fact.Reset }.map { ResetMark(it, it in counting) }),
            withdrawnExercises(valid),
        )
    }

    /** Whether it is something that the answers can name, even once it is undone. */
    private fun isMark(fact: Fact) =
        fact is Fact.Reset || fact is Fact.Setting && fact.name == Fact.Setting.TARGET_RETENTION

    private fun itemOf(fact: Fact): String? = when (fact) {
        is Fact.Answer -> fact.item
        is Fact.Introduction -> fact.item
        is Fact.Amendment -> fact.item
        is Fact.Exclusion -> fact.item
        is Fact.Advance -> fact.item
        is Fact.Baseline -> fact.item
        is Fact.PriorAnswer -> fact.item
        else -> null
    }

    private fun recompute(item: String) {
        val place = syllabus.find(item)
        val own = entries[item]
        if (own.isNullOrEmpty()) missing.remove(item) else if (place == null) missing[item] = Unit
        if (place == null || own.isNullOrEmpty()) return tracks.remove(item)
        val track = Replay(context, item, place).all(own)
        tracks[item] = track.also { settle(it, place) }
    }

    /** Decides again when an item comes back, with what is stored of its last answer. */
    private fun settle(track: Track, place: SyllabusItem, targets: Targets = context.targets) {
        val rules = syllabus.rulesOf(place.section)
        val due = track.decision?.due(rules, targets, targets.of(place.section), model) ?: NEVER
        val closer = minOf(due, track.broughtTo)
        // Nothing comes back on the day on which it was answered, whatever brought it closer. What was only shown does.
        track.due = if (track.isAnswered) maxOf(closer, later(track.lastDay, 1)) else closer
        track.lasts = lastsOf(track, rules)
    }

    /**
     * To try what would come of studying some of these [items], by their place in the list. With [targetOf], as if the
     * learner chose now those targets for each section.
     */
    @EngineInternal
    fun rehearsal(items: List<String>, targetOf: ((section: String?) -> Double)? = null): Rehearsal =
        Rehearsal(this, context, items, targetOf)

    @EngineInternal
    fun rulesOf(section: String?): ScheduleRules = syllabus.rulesOf(section)

    /** What is known of an item, or `null` if the course does not have it or there is nothing about it. */
    @EngineInternal
    fun known(item: String): KnownItem? = tracks[item]

    /**
     * Whether something recorded about an item says nothing about what is known now: the exercise was faulty, the text
     * was revised later or the item was started over.
     */
    @EngineInternal
    fun isPast(entry: Entry, item: String): Boolean {
        val place = syllabus.find(item) ?: return true
        return Replay(context, item, place).isPast(entry)
    }

    /**
     * Takes in what has changed in the history. Every calendar has to be told about every change, because one course
     * can change with what arrives for the whole study. Gives how many dates are now another one.
     */
    fun update(change: HistoryChange): Int {
        changes++
        return update(change.of(course))
    }

    /** How many times it has been told that something changed. With the same number, it knows the same. */
    @EngineInternal
    var changes: Int = 0
        private set

    private fun update(change: LogChange): Int {
        if (change.added.isEmpty() && change.started.isEmpty() && change.stopped.isEmpty()) return 0
        // One that was undone and no longer is does not arrive now: it only starts to count.
        val changed = (change.added + change.started + change.stopped).map { it.fact }
        val isAnyReset = changed.any { it is Fact.Reset }
        val isAnyTarget = changed.any { it is Fact.Setting && it.name == Fact.Setting.TARGET_RETENTION }
        val withdrawn = (change.started + change.stopped).mapNotNull { (it.fact as? Fact.Withdrawal)?.exercise }
        val affected = textMap<Unit>()
        for (event in change.started + change.stopped) itemOf(event.fact)?.let { affected[it] = Unit }
        if (isAnyReset || isAnyTarget || withdrawn.isNotEmpty()) context = contextNow()
        if (!history.isWhole) return if (taken.add(change)) goOn(change.started, isAnyTarget) else 0
        if (isAnyReset) {
            // An answer can name a reset that in turn names another one, so any item can have changed.
            entries.forEach { item, _ -> affected[item] = Unit }
        }
        if (withdrawn.isNotEmpty()) {
            val exercises = textMap<Unit>().also { all -> for (one in withdrawn) all[one] = Unit }
            entries.forEach { item, own ->
                if (own.any { entry -> (entry.event.fact as? Fact.Answer)?.let { exercises[it.exercise] } != null }) {
                    affected[item] = Unit
                }
            }
        }
        takeEntries(change)
        var count = 0
        affected.forEach { item, _ ->
            val before = tracks[item]
            val place = syllabus.find(item)
            recompute(item)
            if (place != null) keepRecent(place.section ?: "", before, tracks[item])
            if ((before?.due ?: NEVER) != (tracks[item]?.due ?: NEVER)) count++
        }
        if (isAnyTarget) count += settleAll(except = affected)
        return count
    }

    /** Looks again at the date of every item. Gives how many change. */
    private fun settleAll(except: TextMap<Unit>): Int {
        var count = 0
        tracks.forEach { item, track ->
            if (except[item] != null) return@forEach
            val before = track.due
            settle(track, syllabus.find(item)!!)
            if (track.due != before) count++
        }
        return count
    }

    /** The same from a snapshot, where what has just happened goes after everything else. */
    private fun goOn(started: List<Event>, isAnyTarget: Boolean): Int {
        val before = textMap<Int>()
        for (event in started) {
            val item = itemOf(event.fact) ?: continue
            val place = syllabus.find(item)
            if (place == null) {
                missing[item] = Unit
                continue
            }
            val track = tracks.getOrPut(item) { Track(item) }
            if (before[item] == null) before[item] = track.due
            val known = track.samples.size
            Replay(context, item, place).step(track, log.entryOf(event))
            settle(track, place)
            for (n in known until track.samples.size) {
                recent.add(place.section ?: "", track.samples.placeAt(n), track.samples.valueAt(n))
            }
        }
        var count = 0
        val changed = textMap<Unit>()
        before.forEach { item, due ->
            if (tracks[item]!!.due != due) count++
            changed[item] = Unit
        }
        return if (isAnyTarget) count + settleAll(except = changed) else count
    }

    /** Puts each event with those of its item, and takes out the ones that no longer count. */
    private fun takeEntries(change: LogChange) {
        val touched = textMap<Unit>()
        for (event in change.started + change.stopped) itemOf(event.fact)?.let { touched[it] = Unit }
        if (touched.size == 0) return
        if (change.stopped.isEmpty() && change.started.size == 1) {
            val entry = log.entryOf(change.started.single())
            val own = entries.getOrPut(itemOf(entry.event.fact)!!) { mutableListOf() }
            val n = own.binarySearch(entry, ByPlace)
            if (n < 0) own.add(-n - 1, entry)
            return
        }
        touched.forEach { item, _ -> entries.remove(item) }
        for (entry in log.validEntries) {
            val item = itemOf(entry.event.fact) ?: continue
            if (touched[item] != null) entries.getOrPut(item) { mutableListOf() } += entry
        }
    }

    /** If an item only has more answers, the last ones of its section are those that there were and these. */
    private fun keepRecent(section: String, before: Track?, now: Track?) {
        val old = before?.samples ?: Samples()
        val new = now?.samples ?: Samples()
        fun isSame(n: Int) =
            old.placeAt(n) == new.placeAt(n) && old.valueAt(n).toRawBits() == new.valueAt(n).toRawBits()
        if (new.size < old.size || (0 until old.size).any { !isSame(it) }) return recent.forget(section)
        for (n in old.size until new.size) recent.add(section, new.placeAt(n), new.valueAt(n))
    }

    /** The last answers of a section. */
    private fun recentOf(section: String?) = recent.numbersOf(section ?: "") { tracksOf(section) }

    private fun tracksOf(section: String?): List<Track> =
        buildList { tracks.forEach { item, track -> if (syllabus.find(item)?.section == section) add(track) } }

    /** How long memories last for the learner in a section, compared with the average. */
    fun personalFactorOf(section: String?): Double {
        if (!syllabus.rulesOf(section).personalize) return 1.0
        return recent.factorOf(section ?: "", model) { tracksOf(section) }
    }

    /** What the answers of a section say of the factor, and how much it can be trusted. */
    @EngineInternal
    fun factorEstimateOf(section: String?): FactorEstimate =
        recent.estimateOf(section ?: "", model) { tracksOf(section) }

    /** The target retention that is in force in a section. */
    fun targetRetentionOf(section: String?): Double = context.targets.of(section).now

    /** What is known of an item, or `null` if nothing has been recorded about it or the course does not have it. */
    fun state(item: String): ItemState? {
        val place = syllabus.find(item) ?: return null
        return tracks[item]?.takeIf { it.isKnown }?.let { stateOf(it, place) }
    }

    /**
     * What has to be reviewed on a day: the items whose date is that one or has already gone by, the most overdue
     * first. Without those that were set aside or that the course no longer asks. An item that was only shown is due on
     * that same day.
     */
    fun dueOn(day: Int): List<ItemState> =
        states().filter { it.due <= day && !it.isExcluded && !it.isRetired }
            .sortedWith(compareBy({ it.due }, { it.item }))

    /** The items of a section and of those inside it, to start them over. With `null`, those of the whole course. */
    fun itemsIn(section: String?): List<String> = syllabus.itemsIn(section)

    /** What is known of every item of the course about which something is known, in no particular order. */
    fun states(): List<ItemState> = buildList {
        tracks.forEach { item, track -> if (track.isKnown) add(stateOf(track, syllabus.find(item)!!)) }
    }

    /**
     * Whether some date may be wrong because this version does not know something that is in the history: a newer kind
     * of event, or a memory model that is neither that of this calendar nor that of the engine.
     */
    val needsUpdate: Boolean
        get() = log.needsUpdate || history.whole.needsUpdate || log.models.any { it != model.name && it != Fsrs6.NAME }

    /** Whether the learner set an item aside, also if nothing else is known about it. */
    fun isExcluded(item: String): Boolean = tracks[item]?.isExcluded ?: false

    private fun stateOf(track: Track, place: SyllabusItem): ItemState {
        val steps = syllabus.rulesOf(place.section).steps
        val span = when {
            !track.isAnswered -> 0
            steps != null -> steps[(track.step - 1).coerceIn(steps.indices)]
            else -> track.memory?.let { spanOf(it.stability, track.decision!!.factor, model) } ?: 0
        }
        return ItemState(
            item = track.item,
            due = track.due,
            isAnswered = track.isAnswered,
            isMastered = track.isMastered,
            isFailing = track.isFailing,
            isExcluded = track.isExcluded,
            isRetired = place.isRetired,
            memorySpan = span,
            level = levelFor(track.isAnswered, span, track.isFailing),
            memory = if (steps == null) track.memory else null,
            step = if (steps == null) null else track.step,
            lastDay = track.lastDay,
            firstSeen = track.firstSeen,
            successes = track.successes,
            failures = track.failures,
        )
    }

    /**
     * The probability that an item is recalled on a day, or `null` if nobody knows it: it has not been answered, or it
     * is in a fixed schedule.
     */
    fun recallOn(day: Int, item: String): Double? {
        if (syllabus.find(item)?.let { syllabus.rulesOf(it.section).steps } != null) return null
        val track = tracks[item]?.takeIf { it.isAnswered } ?: return null
        val memory = track.memory ?: return null
        return model.recall(memory.stability * track.decision!!.factor, track.daysSince(day))
    }

    /**
     * What came of each event of an item, in the logical order: answers, introductions, baselines, and what brought it
     * closer or set it aside. It serves to explain to the learner why an item comes back when it does. A change of the
     * target retention can also have moved its date, and is not of any item.
     */
    fun historyOf(item: String): List<ItemEvent> {
        requireWhole()
        val own = entries[item].orEmpty()
        val place = syllabus.find(item)
        if (place == null) return own.map { ItemEvent(it.event, Effect.NOT_IN_THE_COURSE, Checksum().toString()) }
        return buildList { Replay(context, item, place).all(own, trace = this) }
    }

    /** What was expected of the answers that say how well something is recalled, in the logical order. */
    @EngineInternal
    fun predictions(): List<Prediction> {
        // From a snapshot nobody knows the events, and it would look as if there were no answers.
        val whole = entries.also { requireWhole() }
        val all = mutableListOf<Prediction>()
        whole.forEach { item, own ->
            val place = syllabus.find(item) ?: return@forEach
            Replay(context, item, place, predictions = all).all(own)
        }
        // So that every device adds them up in the same order, also those that have the same place.
        return all.sortedWith(compareBy<Prediction>({ it.place }, { it.item }, { it.isRecalled }))
    }

    /** How many reviews there are on each day, without those of the items that are no longer asked. */
    private fun reviews(without: String): HashMap<Int, Int> = HashMap<Int, Int>().also { countReviews(it, without) }

    private fun countReviews(count: HashMap<Int, Int>, without: String?) {
        tracks.forEach { item, track ->
            val isAsked = item != without && track.isKnown && !track.isExcluded && !syllabus.find(item)!!.isRetired
            if (isAsked) count[track.due] = (count[track.due] ?: 0) + 1
        }
    }

    /** The reviews of each day in this course and in [others], without those of one item of this one. */
    @EngineInternal
    fun workloadWith(others: List<ReviewCalendar>, without: String): Workload {
        val count = reviews(without)
        for (one in others) one.countReviews(count, null)
        return workloadOf(count)
    }

    private fun workload(without: String): Workload = workloadOf(reviews(without))

    /** The reviews of each day, for the minutes that the learner has: a day with half of them counts double. */
    private fun workloadOf(reviews: HashMap<Int, Int>): Workload {
        val minutes = lastDailyMinutes()
        val average = minutes?.average()?.takeIf { it > 0 }
        return Workload { day ->
            val count = (reviews[day] ?: 0).toDouble()
            if (minutes == null || average == null) count
            else {
                val own = minutes[(day + THURSDAY).mod(DAYS_OF_A_WEEK)]
                if (own == 0) Double.POSITIVE_INFINITY else count * average / own
            }
        }
    }

    private fun lastDailyMinutes(): List<Int>? {
        val changes = history.whole.validEntries.mapNotNull { it.event.fact as? Fact.Setting }
        return changes.lastOrNull { it.name == Fact.Setting.DAILY_MINUTES && it.section == null }?.dailyMinutes
    }

    /**
     * The event that has to be saved for something that has just happened, with everything that the engine decides:
     * its order and, if it is an answer, when the item comes back. Nothing changes until it is added to the history.
     *
     * Add each event before asking for the next one. If not, the date of the second is decided without the first.
     *
     * [time] is what the clock of the device says, right or wrong. [workload] is how busy each day is. Without it, the
     * reviews of this course are counted. An app with several courses can add up those of all of them. If [fact] does
     * not say with which version of the course it was recorded, it gets that of this one.
     *
     * What cannot be right is an [IllegalArgumentException]: a study day that is far from [time], undoing or amending
     * something that is not in the log of this course, undoing an event that is already undone, or something new about
     * an item or a section that the course does not have. It does not know the exercises.
     *
     * From a snapshot, it throws [WholeHistoryNeededException] with what could not be added later, so that nothing is
     * saved in vain.
     */
    fun eventFor(
        fact: Fact,
        time: Long,
        device: String,
        deviceType: String? = null,
        workload: Workload? = null,
    ): Event {
        require(fact !is Fact.Void || fact.target !is VoidTarget.WholeImport) { "Use undoImport of the history" }
        requireInTheCourse(fact)
        if (fact !is Fact.Answer) return log.eventFor(withVersion(fact), time, device, deviceType)
        // What the app may have copied from another answer is decided again.
        val plain = fact.copy(
            version = versionOf(fact.version),
            due = null, unbalancedDue = null, engine = null, model = null, targetRetention = null,
            personalFactor = null, fingerprint = null,
        )
        val event = log.eventFor(plain, time, device, deviceType)
        val target = targetRetentionOf(syllabus.find(fact.item)!!.section)
        return decided(event, tracks[fact.item] ?: Track(fact.item), target, context.targets, workload)
    }

    /**
     * The event of an answer that nobody has recorded yet, once it is graded in another way. It stays in its place, and
     * is decided with what the device knew then and with what goes before it: what came later says nothing about it.
     * From a snapshot, the log has to [accept][LogHistory.accepts] the event: if not, nobody knows what goes before.
     */
    @EngineInternal
    fun gradedAgain(event: Event, fact: Fact.Answer, workload: Workload? = null): Event {
        val given = event.fact as Fact.Answer
        val changes = context.targets.changes
        // If it did not count, it does not say what was known, and it is taken to be all that goes before it.
        val lastChange = given.knownTargetChange
            ?: changes.map { it.order }.filter { it <= event.order }.maxOrNull()?.toLong() ?: 0
        // The course may have revised its text since then, so the version is that of the question.
        val plain = fact.copy(
            version = given.version, personalFactor = given.personalFactor.takeIf { fact.counts },
            knownTargetChange = lastChange.takeIf { fact.counts }, knownReset = given.knownReset,
        )
        val answer = event.copy(fact = plain)
        val own = entries[fact.item]
        val place = syllabus.find(fact.item)!!
        val track = if (own == null) tracks[fact.item] ?: Track(fact.item) else {
            val entry = log.entryOf(answer)
            // An amendment is of an answer, and holds for it from the beginning.
            val before = own.filter { ByPlace.compare(it, entry) < 0 || it.event.fact is Fact.Amendment }
            Replay(context, fact.item, place).all(before)
        }
        // A change of target that came later is not in its date: who reads it already takes that into account.
        val known = context.targets.knownUpTo(lastChange.toDouble())
        val targets = Targets(changes.filter { it.order <= known }, syllabus)
        return decided(answer, track, given.targetRetention ?: targets.of(place.section).now, targets, workload)
    }

    /** With when the item comes back, and everything that has decided it. [track] is what is known before it. */
    private fun decided(event: Event, track: Track, target: Double?, targets: Targets, workload: Workload?): Event {
        val fact = event.fact as Fact.Answer
        if (!fact.counts || fact.isRepeat) return event
        val place = syllabus.find(fact.item)!!
        val rules = syllabus.rulesOf(place.section)
        val informed = fact.copy(
            engine = ENGINE_VERSION,
            model = model.name.takeIf { rules.steps == null },
            targetRetention = target,
            personalFactor = fact.personalFactor ?: personalFactorOf(place.section),
            fingerprint = Checksum(track.fingerprint).toString(),
        )
        val after = track.copy()
        val effect = Replay(context, fact.item, place).step(after, log.entryOf(event.copy(fact = informed)))
        settle(after, place, targets)
        if (effect != Effect.CHANGED || informed.result == AnswerResult.NOT_ASKED) return event.with(informed)
        val isDecided = after.decision !== track.decision
        if (!isDecided && after.broughtTo == track.broughtTo) return event.with(informed)
        val canChoose = isDecided && rules.balanceWorkload && after.due != NEVER
        if (!canChoose) return event.with(informed.copy(due = after.due))
        val chosen = balanced(after, rules, targets.of(place.section).now, workload ?: workload(fact.item))
        return event.with(informed.copy(due = chosen, unbalancedDue = after.due.takeIf { it != chosen }))
    }

    /**
     * What has just happened has to be about something of the course: if not, it would wait for ever. What names an
     * event of the log, and what the syllabus does not know, is not looked at.
     */
    private fun requireInTheCourse(fact: Fact) {
        val items = when (fact) {
            is Fact.Answer -> listOf(fact.item)
            is Fact.Introduction -> listOf(fact.item)
            is Fact.Exclusion -> listOf(fact.item)
            is Fact.Advance -> listOf(fact.item)
            is Fact.Reset -> fact.items
            else -> emptyList()
        }
        for (item in items) require(syllabus.find(item) != null) {
            "This course has no item \"$item\". Is it of another course, or the identifier of an exercise?"
        }
        val section = (fact as? Fact.Setting)?.section ?: return
        require(syllabus.hasSection(section)) { "This course has no section \"$section\"" }
    }

    /** Without its version, something would no longer count once a text is revised. */
    private fun versionOf(given: String?): String? = given ?: syllabus.version

    private fun withVersion(fact: Fact): Fact = when (fact) {
        is Fact.Introduction -> fact.copy(version = versionOf(fact.version))
        is Fact.Advance -> fact.copy(version = versionOf(fact.version))
        is Fact.Withdrawal -> fact.copy(version = versionOf(fact.version))
        // Who records it says with what, as in an answer.
        is Fact.Amendment -> fact.copy(version = versionOf(fact.version), engine = ENGINE_VERSION)
        is Fact.Reading -> fact.copy(
            version = versionOf(fact.version),
            knownReset = syllabus.itemsOf(fact.reading).mapNotNull(log::latestReset).maxOrNull(),
        )
        else -> fact
    }

    /** As it will be read back. */
    private fun Event.with(fact: Fact): Event = readEvent(writeEvent(copy(fact = fact))).event!!

    /**
     * Among the days that serve almost as well as the best one, the least busy. Of those that are as good, the nearest
     * to the best one, and the first of two. If all of them are days off, the best one.
     */
    internal fun balanced(track: Track, rules: ScheduleRules, target: Double, workload: Workload): Int {
        val decision = track.decision!!
        val ideal = decision.daysWith(rules, target, model)
        val alike = decision.daysLike(ideal, rules, target, model)
        var chosen = ideal
        var least = Double.POSITIVE_INFINITY
        fun look(days: Int, distance: Double) {
            if (days !in alike) return
            // Of the day on which it would really fall: what keeps failing does not go beyond its limit.
            val busy = workload.on(minOf(decision.limit, later(decision.day, days)))
            require(busy >= 0) { "The workload of a day must be a number, from 0 on" }
            if (busy == Double.POSITIVE_INFINITY) return
            val cost = busy + distance
            if (cost < least || cost == least && days < chosen) {
                chosen = days
                least = cost
            }
        }
        // From the best one outward. Beyond some distance, no day can be better however empty it is.
        val farthest = maxOf(ideal - alike.first, alike.last - ideal)
        var away = 0
        while (away <= farthest && away / DISTANCE_WEIGHT <= least) {
            look(ideal - away, away / DISTANCE_WEIGHT)
            if (away > 0) look(ideal + away, away / DISTANCE_WEIGHT)
            away++
        }
        return minOf(decision.limit, later(decision.day, chosen))
    }

    private companion object {
        /** The day 0 is the first of January of 1970, a Thursday, and weeks start on Monday. */
        const val THURSDAY = 3
        const val DAYS_OF_A_WEEK = 7

        /** With the same work, the day nearest to the best one. */
        const val DISTANCE_WEIGHT = 1000.0
    }
}
