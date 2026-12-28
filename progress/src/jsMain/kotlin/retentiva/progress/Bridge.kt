/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/. */

@file:JsExport

package retentiva.progress

import retentiva.textmap.EngineInternal

/*
 * What a JavaScript program sees of a history. Events come and go as text: a line for each one, as it is saved. Do not
 * parse a line and write it again with `JSON.stringify`, because it changes some numbers, and then it is another event.
 *
 * Times are numbers, as in `Date.now()`, and days are study days, counted from the first of January of 1970.
 */

class PlainProgressProblem internal constructor(
    val kind: String,
    val description: String,
    val line: Int,
    val message: String,
)

/** What could be read of a log. Without [study], its header was missing or damaged. */
class PlainLog internal constructor(
    val study: String?,
    /** `null` in the log of the whole study. */
    val course: String?,
    val device: String?,
    val time: Double?,
    val events: Array<String>,
    val damagedEvents: Int,
    val isWhole: Boolean,
    val needsUpdate: Boolean,
)

/** A file with a learner's history that has been read, with or without problems. */
class ProgressSource private constructor(internal val reading: ProgressReading) {
    /** Whether every log is here, as it was written. */
    val isWhole: Boolean get() = reading.isWhole

    fun logs(): Array<PlainLog> = reading.logs.map { log ->
        PlainLog(
            log.header?.study,
            log.header?.course,
            log.header?.device,
            log.header?.time?.toDouble(),
            log.events.map(::writeEvent).toTypedArray(),
            log.damagedEvents,
            log.isWhole,
            log.needsUpdate,
        )
    }.toTypedArray()

    fun problems(): Array<PlainProgressProblem> = reading.problems.map {
        PlainProgressProblem(it.kind.name, it.kind.description, it.line, it.message)
    }.toTypedArray()

    companion object {
        /** Reads a file. It never throws because of what the file says: see [problems]. */
        @JsStatic
        fun fromFile(text: String): ProgressSource {
            require(jsTypeOf(text) == "string") { "The file must be a string" }
            return ProgressSource(readProgress(text))
        }
    }
}

/** When and where something happened. */
external interface Moment {
    /** What the clock of the device says, as in `Date.now()`. */
    val time: Double

    /** An identifier that the app creates at random, once for each device. */
    val device: String

    /** `phone`, which includes tablets, or `computer`. */
    val deviceType: String?
}

/** What changed in a history when some events were added to it. */
class PlainHistoryChange internal constructor(@JsExport.Ignore val change: HistoryChange) {
    /** How many events were not known. */
    val added: Int get() = change.added
}

/** A log whose events have to be saved. */
class LinesToSave @JsExport.Ignore @EngineInternal constructor(
    /** `null` for the log of the whole study. */
    val course: String?,
    val lines: Array<String>,
)

/** What a log of a file has, to show it before saving anything. */
class PlainLogContents internal constructor(
    val study: String?,
    val course: String?,
    /** How many events of each kind it has: `{ answer: 120, reading: 3 }`. */
    val events: dynamic,
    /** How many of them this history does not have. */
    val newEvents: Int,
    val damagedEvents: Int,
    val items: Int,
    val firstDay: Int?,
    val lastDay: Int?,
)

/** What a file has. If it is not of this study, ask the learner before bringing it in with `importOf`. */
class PlainFileContents internal constructor(
    val logs: Array<PlainLogContents>,
    /** `null` if nobody knows, because nothing of the file can be read. */
    val isOfThisStudy: Boolean?,
    val isWhole: Boolean,
    val needsUpdate: Boolean,
)

/**
 * Everything that a learner has done in one study. It saves nothing: the app saves the lines that it gets from here or
 * from a calendar, and only then adds them.
 */
class StudyHistory @JsExport.Ignore @EngineInternal constructor(@JsExport.Ignore val history: History) {
    /** Whether every event is here. If not, it comes from a snapshot, and only what happens next can be added. */
    val isWhole: Boolean get() = history.isWhole

    val courses: Array<String> get() = history.courseNames.toTypedArray()

    /** Every event of a course, or of the whole study with `null`, ready to be saved. */
    fun lines(course: String?): Array<String> = history.log(course).events.map(::writeEvent).toTypedArray()

    /** Whether some event needs a newer version of the program. The dates may then be wrong. */
    val needsUpdate: Boolean
        get() = (history.courseNames + null).any { history.log(it).needsUpdate }

    /** Adds the events of a course, or of the whole study with `null`. Every calendar has to be updated with this. */
    fun add(course: String?, lines: Array<String>): PlainHistoryChange {
        val events = lines.mapIndexed { n, line -> eventFrom(line, "Line ${n + 1}") }
        return PlainHistoryChange(history.add(course, events))
    }

    /** What a file has, and how much of it is new. Nothing is added. */
    fun contentsOf(file: ProgressSource): PlainFileContents = history.contentsOf(file.reading).run {
        PlainFileContents(logs.map(::plain).toTypedArray(), isOfThisStudy, isWhole, needsUpdate)
    }

    /**
     * What has to be saved to add a file of this same study: the lines that are not known yet. Nothing is added: save
     * them, and then add them.
     */
    fun missingFrom(file: ProgressSource): Array<LinesToSave> =
        history.missingFrom(file.reading).map(::toSave).toTypedArray()

    /** Adds a file of this same study at once, for an app that has already saved it. */
    fun addFile(file: ProgressSource): PlainHistoryChange = PlainHistoryChange(history.add(file.reading))

    /**
     * What has to be saved to bring in a file of another study. Nothing is added: save the lines, and then add them.
     * All of it can be undone at once, with the `id` that the first line has.
     */
    fun importOf(file: ProgressSource, name: String?, day: Int, moment: Moment): Array<LinesToSave> =
        history.importOf(file.reading, name, day, timeOf(moment), moment.device, moment.deviceType)
            .map(::toSave).toTypedArray()

    /** The line that undoes an import. It goes in the log of the whole study. */
    fun undoImport(id: String, moment: Moment): String =
        writeEvent(history.undoImport(id, timeOf(moment), moment.device, moment.deviceType))

    /** The line to save in the log of the whole study for something that has just happened. */
    fun eventFor(fact: dynamic, moment: Moment): String = lineFor(fact, moment, history.whole::eventFor)

    /** A file with everything, for a backup or for another device. */
    fun write(device: String? = null, time: Double? = null): String =
        writeProgress(history.logs(device, time?.let { checked(it).toLong() }))

    /**
     * The months of a log that have events, in UTC, such as `2027-01`. With `null`, those of the log of the whole
     * study.
     */
    fun months(course: String?): Array<String> =
        eventsOf(course).map { monthOf(it.time) }.distinct().sorted().toTypedArray()

    /** A file with one log only, whole or with the events of a month, for a folder that devices share. */
    fun writeLog(course: String?, month: String? = null, device: String? = null, time: Double? = null): String {
        val all = eventsOf(course)
        val events = if (month == null) all else all.filter { monthOf(it.time) == month }
        // An empty file could take the place of a good one.
        require(events.isNotEmpty()) {
            "There is nothing to write: no events in that log or month. A month is written such as 2027-01"
        }
        val header = LogHeader(history.study, course, device, time?.let { checked(it).toLong() })
        return writeProgress(EventLog(header, events))
    }

    private fun eventsOf(course: String?): List<Event> {
        // Without an argument it is `undefined`, which would be taken as the log of the whole study.
        val isGiven = jsTypeOf(course) != "undefined" && (course == null || jsTypeOf(course) == "string")
        require(isGiven) { "The course must be a string, or null for the whole study" }
        return history.log(course).events
    }

    /**
     * Whether what the clock says fits the history: `BEFORE_THE_LAST_EVENT`, `LONG_AFTER_THE_LAST_EVENT` or `null`.
     * Ask before recording anything.
     */
    fun clockProblem(now: Double): String? = history.clockProblem(checked(now).toLong())?.name

    /**
     * Whether something that was recorded a week ago or more is in no backup. [lastBackup] is when the last good one
     * was written, or `null`.
     */
    fun isBackupOverdue(lastBackup: Double?, now: Double): Boolean =
        history.isBackupOverdue(lastBackup?.let { checked(it).toLong() }, checked(now).toLong())

    companion object {
        /** An empty history of a study. */
        @JsStatic
        fun of(study: String): StudyHistory {
            require(jsTypeOf(study) == "string") { "The study must be a string" }
            return StudyHistory(History(study))
        }
    }
}

private fun toSave(log: EventsToSave) = LinesToSave(log.course, log.events.map(::writeEvent).toTypedArray())

/** What could be read of some lines that an app saved one by one. */
class PlainSavedLines internal constructor(
    val lines: Array<String>,
    /** Which ones could not be read, counting from 1. The last one may have been left half written. */
    val damagedLines: Array<Int>,
)

/**
 * Reads events that were saved one in each line. Write a line break before each one as well as after it. Then a line
 * that was left half written by a power cut does not spoil the next one.
 */
@JsName("readSavedLines")
fun readPlainSavedLines(text: String): PlainSavedLines {
    require(jsTypeOf(text) == "string") { "What was saved must be a string" }
    return readSavedLines(text).run {
        PlainSavedLines(events.map(::writeEvent).toTypedArray(), damagedLines.toTypedArray())
    }
}

/**
 * The study day of a time, counted from the first of January of 1970, where the learner is. It ends at the hour
 * [endsAt], from 0 to 23.
 */
@JsName("studyDay")
fun localStudyDay(time: Double, endsAt: Int = 0): Int {
    checked(time)
    val minutesFromUtc = -(js("new Date(time).getTimezoneOffset()") as Int)
    return studyDay(time.toLong(), minutesFromUtc, endsAt)
}

private fun plain(log: LogContents): PlainLogContents {
    val events = js("{}")
    for ((kind, count) in log.events) events[kind] = count
    return log.run { PlainLogContents(study, course, events, newEvents, damagedEvents, items, firstDay, lastDay) }
}

/**
 * How many events of an earlier backup are not in a later one. Only with 0 can the later one take its place. It is
 * `null` if part of the earlier one could not be read: then set it aside, and write the later one beside it.
 */
@JsName("countMissing")
fun countMissingEvents(earlier: ProgressSource, later: ProgressSource): Int? =
    countMissing(earlier.reading, later.reading)

/** A backup that the app has written. */
external interface BackupOfAnApp {
    val name: String
    val time: Double

    /** The day on which it was written. */
    val day: Int
}

/** The names of the backups to keep: of the last seven days, the last four weeks and the last six months. */
@JsName("backupsToKeep")
fun namesOfBackupsToKeep(backups: Array<BackupOfAnApp>, today: Int): Array<String> =
    backupsToKeep(backups.map { Backup(it.name, checked(it.time).toLong(), it.day) }, today)
        .map { it.name }.toTypedArray()

/**
 * Whether an error only says that a snapshot is not enough. Then read everything that was saved, open it again without
 * the snapshot, and try once more. Nothing had changed.
 */
fun needsWholeHistory(error: Any?): Boolean = error is WholeHistoryNeededException

/**
 * What an event names it with, to undo it or to amend it: `{ kind: 'void', event: referenceTo(line) }`. The line itself
 * can go there too, and it is safer for an event of a kind that this version does not know: an object of JavaScript
 * does not tell 1.5 from 1.50.
 */
fun referenceTo(line: String): dynamic {
    val reference = eventFrom(line, "The line").reference
    return JSON.parse(buildString { EventReferenceValue.write(reference, this) })
}

internal fun eventFrom(line: String, what: String): Event {
    require(jsTypeOf(line) == "string") { "$what must be a string" }
    val reading = readEvent(line)
    return requireNotNull(reading.event) { "$what is not an event. ${reading.problem}" }
}

/** JavaScript can pass anything, and what is not a number would be taken as another time without saying so. */
private fun checked(time: Double): Double {
    require(jsTypeOf(time) == "number" && time.isFinite()) { "The time must be a number" }
    return time
}

private fun timeOf(moment: Moment): Long {
    val time = checked(moment.time)
    // Without a device, it would be taken as something that was converted from another program.
    require(jsTypeOf(moment.device) == "string" && moment.device.isNotEmpty()) { "The moment must say its device" }
    // Some clocks give fractions.
    return js("Math.round")(time).unsafeCast<Double>().toLong()
}

/**
 * The line for a fact written as in the format, such as `{ kind: 'exclusion', item: 'le-pain', excluded: true }`. What
 * the engine decides does not have to be given.
 */
@JsExport.Ignore
@EngineInternal
fun lineFor(fact: dynamic, moment: Moment, prepare: (Fact, Long, String, String?) -> Event): String {
    val time = timeOf(moment)
    val whole = withoutSlips(fact)
    // `JSON.stringify` leaves it out, and a setting without it says something else.
    if (whole.kind == "setting") {
        require(!isGivenAsUndefined(whole, "value")) {
            "\"value\" is undefined. To go back to the default, leave it out"
        }
        require(!isGivenAsUndefined(whole, "section")) {
            "\"section\" is undefined. For the whole course, leave it out"
        }
    }
    whole.time = time.toDouble()
    val isByItsLine = whole.kind == "void" && jsTypeOf(whole.event) == "string"
    val undone = if (isByItsLine) eventFrom(whole.event.unsafeCast<String>(), "What is undone").reference else null
    if (undone != null) whole.event = undefined
    val text = withWholeCharacters(JSON.stringify(whole))
    val line = if (undone == null) text else buildString {
        append(text.dropLast(1)).append(",\"event\":")
        EventReferenceValue.write(undone, this)
        append('}')
    }
    val reading = readEvent(line)
    val given = requireNotNull(reading.event) { "The fact is not an event. ${reading.problem}" }
    val kind = given.fact.kind
    require(given.fact !is Fact.Unknown) {
        val field = reading.unknownField
        when {
            field != null -> "\"$field\" has something that this version does not know, in an event of the kind $kind"
            kind in SHAPES -> "This version does not know such a combination of fields in an event of the kind $kind"
            else -> "This version does not know the kind $kind"
        }
    }
    val unknown = given.unknownFields.keys
    require(unknown.isEmpty()) { "There is no field \"${unknown.first()}\" in an event of the kind $kind" }
    val event = prepare(given.fact, time, moment.device, moment.deviceType)
    return writeEvent(event.copy(extra = given.extra))
}

private fun isGivenAsUndefined(fact: dynamic, name: String): Boolean =
    js("name in fact && fact[name] === undefined").unsafeCast<Boolean>()

/**
 * A text that was cut can have half a character at its end. `JSON.stringify` writes it as an escape, and the format
 * does not accept it. A backslash of the learner comes twice, and what follows it is not an escape.
 */
private fun withWholeCharacters(text: String): String {
    val escapes = js("/\\\\(?:\\\\|u(d[89a-f][0-9a-f]{2}))/g")
    val replace = { whole: String, half: String? -> if (half == null) whole else "\uFFFD" }
    return text.asDynamic().replace(escapes, replace).unsafeCast<String>()
}

private const val MILLION = 1_000_000.0

/** What a clock gives, sometimes with fractions. */
private val OF_A_CLOCK = listOf("milliseconds", "sessionStart")

/** The fields that can hold anything. A setting of an app, whose name has a dot, has one more: its value. */
private val AS_GIVEN = listOf("response", "inputs", "extra")

/** A copy with the numbers as the format keeps them, and where an answer can be named as it is to undo it. */
private fun withoutSlips(fact: dynamic): dynamic {
    require(jsTypeOf(fact) == "object" && fact != null) { "The fact must be an object" }
    val copy = js("Object.assign({}, fact)")
    val isOfAnApp = copy.kind == "setting" && jsTypeOf(copy.name) == "string" && '.' in copy.name.unsafeCast<String>()
    for (name in js("Object.keys(copy)").unsafeCast<Array<String>>()) {
        // Rounding what only the app understands would change what it says.
        if (name in AS_GIVEN || isOfAnApp && name == "value") continue
        val value = copy[name]
        // 0.8 + 0.07 is not 0.87 in JavaScript, and the format does not accept so many decimals.
        if (jsTypeOf(value) != "number" || value % 1.0 == 0.0) continue
        val parts = if (name in OF_A_CLOCK) 1.0 else MILLION
        copy[name] = js("Math.round")(value * parts) / parts
    }
    val answer = copy.answer
    if (copy.kind == "amendment" && answer != null && answer.kind == "answer") {
        val named = js("{}")
        named.time = answer.time
        if (answer.order != undefined) named.order = answer.order
        if (answer.device != undefined) named.device = answer.device
        copy.answer = named
    }
    return copy
}
