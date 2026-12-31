/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/. */

package retentiva.progress

import retentiva.textmap.TextMap
import retentiva.textmap.getOrPut
import retentiva.textmap.textMap

/** What changed in a history when some events were added to it. */
class HistoryChange internal constructor(
    /** How many events were not known. */
    val added: Int,
    /** The logs that changed, by course. That of the whole study has an empty name. */
    private val logs: TextMap<LogChange>,
) {
    /** What changed in the log of a course, or in that of the whole study. */
    fun of(course: String?): LogChange = logs[course ?: WHOLE_STUDY] ?: LogChange.NONE
}

/** Events that have to be saved in the same log, and then added to it. */
data class EventsToSave(
    /** `null` for the log of the whole study. */
    val course: String?,
    val events: List<Event>,
)

/** No course has an empty name. */
internal const val WHOLE_STUDY = ""

/**
 * Everything that a learner has done in one study: the log of each course and that of the whole study.
 *
 * It opens no files. The app gives it the events that it has saved, saves the ones that it gets from here, and only
 * then adds them.
 */
class History private constructor(val study: String, private val saved: Map<String, LogSummary>?) {
    /** A name of a [study] that no backup can have, such as an empty one, is an [IllegalArgumentException]. */
    constructor(study: String) : this(study, null)

    init {
        require(Identifier.accepts(study)) {
            "No backup could have this study: its name is empty or has half a character. Give its identifier"
        }
    }

    /** What concerns every course: the settings of the study, and which files were brought in. */
    val whole: LogHistory = logOf(null) { UndoneImports() }
    private val courses = textMap<LogHistory>()

    init {
        for (course in saved.orEmpty().keys) if (course != WHOLE_STUDY) log(course)
    }

    /** Whether every event is here. If not, it comes from a snapshot, and only what happens next can be added. */
    val isWhole: Boolean get() = saved == null

    /** A log, with what a snapshot has of it. */
    private fun logOf(course: String?, undone: () -> UndoneImports): LogHistory {
        if (saved == null) return LogHistory(course, undone)
        val own = saved[course ?: WHOLE_STUDY] ?: return LogHistory(course, undone, EarlierEvents.none())
        return LogHistory(course, undone, own.earlier).also { it.restore(own.marks) }
    }

    /** The courses with some event. */
    val courseNames: List<String>
        get() = buildList { courses.forEach { course, log -> if (log.size > 0) add(course) } }.sorted()

    /**
     * The log of a course, or that of the whole study with `null`. A name that no backup can have, such as an empty
     * one, is an [IllegalArgumentException].
     */
    fun log(course: String?): LogHistory {
        if (course == null) return whole
        // Refused now: once it had events, nothing of the history could be written.
        require(Identifier.accepts(course)) {
            "No backup could have this course: its name is empty or has half a character. " +
                "Give its identifier, or null for the whole study"
        }
        return courses.getOrPut(course) { logOf(course) { whole.undoneHere } }
    }

    /** Adds what is missing. Adding something that was known changes nothing. */
    fun add(course: String?, events: Collection<Event>): HistoryChange = addAll(listOf(course to events))

    /**
     * Adds the logs of a file of this same study: the ones saved here, a backup or what another device sends. Logs
     * without a header are left out, because nobody knows their course. If there is no other, it is an
     * [IllegalArgumentException]. For a file of another study, see [importOf].
     */
    fun add(file: ProgressReading): HistoryChange {
        requireThisStudy(file)
        return addAll(file.logs.mapNotNull { log -> log.header?.let { it.course to log.events } })
    }

    private fun requireThisStudy(file: ProgressReading) =
        require(readableLogs(file).all { it.header!!.study == study }) {
            "The file is of another study. Ask the learner, and then bring it in with importOf"
        }

    /** If there are none, nothing would be brought in, and the learner would believe that it was. */
    private fun readableLogs(file: ProgressReading): List<LogReading> {
        val logs = file.logs.filter { it.header != null }
        require(logs.isNotEmpty()) {
            if (file.needsUpdate) "The file is from a newer version. Update the program to read it"
            else "No log of the file can be read. Its problems say why"
        }
        return logs
    }

    /**
     * What has to be saved to add a file of this same study: the events that are not known yet, in each log. Nothing is
     * added. A file of which nothing can be read is an [IllegalArgumentException].
     */
    fun missingFrom(file: ProgressReading): List<EventsToSave> {
        requireThisStudy(file)
        return byCourse(file.logs.mapNotNull { log -> log.header?.let { it.course to log.events } })
            .map { (course, events) -> EventsToSave(course, log(course).missingFrom(events)) }
            .filter { it.events.isNotEmpty() }
    }

    /** All the events of each log together. That of the whole study goes first: it says which imports were undone. */
    private fun byCourse(logs: List<Pair<String?, Collection<Event>>>): List<Pair<String?, List<Event>>> {
        val places = textMap<Int>()
        val all = mutableListOf<Pair<String?, MutableList<Event>>>()
        for ((course, events) in logs.sortedBy { it.first != null }) {
            val place = places.getOrPut(course ?: WHOLE_STUDY) { all.size.also { all += course to mutableListOf() } }
            all[place].second += events
        }
        return all
    }

    private fun addAll(logs: List<Pair<String?, Collection<Event>>>): HistoryChange {
        val together = byCourse(logs)
        // Before changing anything.
        if (together.any { (course, events) -> !log(course).accepts(events) }) throw WholeHistoryNeededException()
        val before = whole.undoneHere
        val changes = textMap<LogChange>()
        var added = 0
        for ((course, own) in together) {
            changes[course ?: WHOLE_STUDY] = log(course).add(own).also { added += it.added.size }
        }
        if (!whole.undoneHere.isSameAs(before)) {
            courses.forEach { course, log ->
                val change = log.recount()
                val earlier = changes[course]
                changes[course] = if (earlier == null) change else joined(earlier, change)
            }
        }
        return HistoryChange(added, changes)
    }

    private fun joined(one: LogChange, next: LogChange) =
        LogChange(one.added, one.started + next.started, one.stopped + next.stopped)

    /**
     * The event that undoes a whole import. It goes in the log of the whole study, and holds for every course. One that
     * is not here, or that is already undone, is an [IllegalArgumentException].
     */
    fun undoImport(id: String, time: Long, device: String, deviceType: String? = null): Event {
        // The import itself goes before being undone, and so does what is recorded in its name later.
        val itself = whole.allEntries.map { it.event }.filter { (it.fact as? Fact.Import)?.id == id }
            .maxOfOrNull { it.order }
        var last = listOfNotNull(whole.highestFrom(id), itself).maxOrNull()
        courses.forEach { _, log -> log.highestFrom(id)?.let { last = maxOf(last ?: it, it) } }
        require(last != null) {
            "There is no import with that identifier"
        }
        require(!whole.undoneHere.anyOf(listOf(id))) { ALREADY_UNDONE }
        return whole.eventAfter(last, Fact.Void(VoidTarget.WholeImport(id)), time, device, deviceType)
    }

    /**
     * What has to be saved to bring in a file of another study: its events, marked so that all of them can be undone
     * at once, and one more that says so, which is the first one. Nothing is added: save them, and then add them.
     *
     * An event with an order that no clock can give is an [IllegalArgumentException]. Nothing could go after it, not
     * even undoing the import. So is a baseline that reflects up to such an order, and a file of which nothing can be
     * read.
     */
    fun importOf(
        file: ProgressReading,
        name: String?,
        day: Int,
        time: Long,
        device: String,
        deviceType: String? = null,
    ): List<EventsToSave> {
        if (!isWhole) throw WholeHistoryNeededException()
        val logs = readableLogs(file)
        require(logs.all { log -> log.events.all { it.order <= Whole.LATEST_TIME && it.fact.hasPossibleOrders() } }) {
            "The file has an event with an order that no clock can give"
        }
        // By their name, those that this version knows. A file can have as many others as it likes.
        val counts = logs.flatMap { it.events }.filter { it.fact !is Fact.Unknown }
            .groupingBy { it.fact.kind }.eachCount()
        val from = logs.first().header!!.study
        val fact = Fact.Import("?", day, name, from, counts)
        val import = whole.eventAfter(null, fact, time, device, deviceType)
        // A device never gives the same order twice, so no other import has this name.
        val id = "$device-${import.order}"
        val brought = logs.map { log -> log.header!!.course to log.events.map { it.copy(origin = it.origin + id) } }
        val itself = listOf<Pair<String?, List<Event>>>(null to listOf(import.copy(fact = fact.copy(id = id))))
        return byCourse(itself + brought).map { (course, events) -> EventsToSave(course, events) }
    }

    /** What a snapshot has to keep of each log. That of the whole study has an empty name. */
    internal fun summaries(): Map<String, LogSummary> =
        (listOf(null) + courseNames).associate { (it ?: WHOLE_STUDY) to log(it).summary() }

    /** Everything, ready to be written in a file. The log of the whole study always goes. */
    fun logs(device: String? = null, time: Long? = null): List<EventLog> =
        (listOf(null) + courseNames).map { EventLog(LogHeader(study, it, device, time), log(it).events) }

    internal companion object {
        fun from(study: String, saved: Map<String, LogSummary>) = History(study, saved)
    }
}

/** A baseline holds orders too: what goes before them is taken as already counted. */
private fun Fact.hasPossibleOrders() = this !is Fact.Baseline ||
    through <= Whole.LATEST_TIME && (practiceThrough ?: through) <= Whole.LATEST_TIME
