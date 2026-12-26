/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/. */

package retentiva.progress

import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonPrimitive
import kotlin.math.absoluteValue

/*
 * Files with a learner's history. `docs/progress-format.md` explains them.
 *
 * Nothing here opens a file. Texts come in and go out, encoded or compressed by the app.
 */

/** The version of the format that this program reads and writes. */
private const val FORMAT = 1

/** How many problems are listed. A file with more is not a progress file, or is of little use. */
private const val MOST_PROBLEMS = 1000

/** Whose history a log holds. */
data class LogHeader(
    /** The same for all the devices of a learner. */
    val study: String,
    /** `null` in the log of what concerns the whole study. */
    val course: String? = null,
    /** The device that wrote the file. */
    val device: String? = null,
    /** When the file was written. */
    val time: Long? = null,
)

/** The history of one course, or of what concerns the whole study. */
data class EventLog(val header: LogHeader, val events: List<Event>)

/** What could be read of a log. */
class LogReading internal constructor(
    /** `null` if it is missing or damaged. The study and the course are then unknown. */
    val header: LogHeader?,
    /** Those that can be read, in the order of the file. The same event can appear twice. */
    val events: List<Event>,
    /** How many lines could not be read. */
    val damagedEvents: Int,
    /**
     * Whether it is as it was written. If it is not, it may still be arriving. A line that cannot be read does not
     * change this: if everything else matches, the program that wrote it made a mistake.
     */
    val isWhole: Boolean,
) {
    /** Whether this program has to be updated to understand all of it. That is not a problem of the file. */
    val needsUpdate: Boolean get() = events.any { it.needsUpdate }
}

/** What could be read of a file. */
class ProgressReading internal constructor(
    val logs: List<LogReading>,
    /** The first thousand, in the order of the file. Without any, everything that was written is in [logs]. */
    val problems: List<ProgressProblem>,
    /** Whether every log is here, as it was written. A line may have been written wrong: see [problems]. */
    val isWhole: Boolean,
) {
    /** Whether this program has to be updated to understand all of it, or to read anything of it at all. */
    val needsUpdate: Boolean
        get() = logs.any { it.needsUpdate } || problems.any { it.kind == ProgressProblemKind.NEWER_FORMAT }
}

/** Something that is wrong with a file. */
data class ProgressProblem(
    val kind: ProgressProblemKind,
    /** Counting from 1. */
    val line: Int,
    /** In English, for whoever investigates it. It never quotes the history, which is private. */
    val message: String,
)

/** The kinds of problem. It is a closed list, so that an app can have its own message for each one. */
enum class ProgressProblemKind(val description: String) {
    NOT_PROGRESS("it is not a progress file"),
    NEWER_FORMAT("the file is from a newer version, and is not opened"),
    DAMAGED_HEADER("the study and the course of a log are unknown"),
    DAMAGED_EVENT("an event cannot be read"),
    CUT_SHORT("a log ends too soon"),
    ALTERED("a log is not as it was written"),
    MISSING_LOGS("the file has fewer logs than it says"),
}

/** Reads a file with one or more logs. It never throws: it gives what can be read, and says what is wrong. */
fun readProgress(text: String): ProgressReading = ProgressReader(text).read()

/**
 * Writes a file with one or more logs, which [readProgress] can read. The same logs give the same text on every
 * platform. What could not be read again is an [IllegalArgumentException], as in [writeEvent].
 *
 * Lines that could not be read are not in [LogReading.events]. Before writing over a file that had any problem, keep a
 * copy of it.
 */
fun writeProgress(logs: List<EventLog>): String = buildString {
    require(logs.isNotEmpty()) { "A progress file has at least one log" }
    logs.forEachIndexed { n, log ->
        val header = if (logs.size == 1) WrittenHeader(log.header) else WrittenHeader(log.header, n + 1, logs.size)
        val checksum = Checksum()
        fun line(line: String) {
            checksum.addLine(line)
            append(line).append('\n')
        }
        line(
            buildString {
                append("{\"$FORMAT_FIELD\":").append(FORMAT)
                HeaderShape.write(header, this)
                append('}')
            },
        )
        for (event in log.events) line(writeEvent(event))
        append("{\"$EVENTS\":").append(log.events.size).append(",\"$CHECKSUM\":\"").append(checksum).append('"')
        if (header.part != null) append(",\"part\":").append(header.part)
        append("}\n")
    }
}

/** Writes a file with a single log. */
fun writeProgress(log: EventLog): String = writeProgress(listOf(log))

/**
 * The month of a time in UTC, such as `2027-01`. A log that is split into files has one for each month, and every
 * device has to put an event in the same one.
 */
fun monthOf(time: Long): String {
    // Counted from the first of March, so that the day that some years have is the last one. Four hundred years always
    // have the same days.
    val day = time.floorDiv(MILLISECONDS_OF_A_DAY) + DAYS_UP_TO_1970
    val dayOfCycle = day.mod(DAYS_OF_400_YEARS)
    val yearOfCycle = (dayOfCycle - dayOfCycle / 1460 + dayOfCycle / 36_524 - dayOfCycle / 146_096) / 365
    val dayOfYear = dayOfCycle - (365 * yearOfCycle + yearOfCycle / 4 - yearOfCycle / 100)
    val month = (5 * dayOfYear + 2) / 153
    val year = day.floorDiv(DAYS_OF_400_YEARS) * 400 + yearOfCycle + if (month < 10) 0 else 1
    val digits = year.absoluteValue.toString().padStart(4, '0')
    return "${if (year < 0) "-" else ""}$digits-${((month + 2) % 12 + 1).toString().padStart(2, '0')}"
}

internal const val MILLISECONDS_OF_A_DAY = 86_400_000L
private const val DAYS_OF_400_YEARS = 146_097L

/** From the first of March of the year 0. */
private const val DAYS_UP_TO_1970 = 719_468L

private const val FORMAT_FIELD = "format"
private const val EVENTS = "events"
private const val CHECKSUM = "checksum"

/** A header as it is in the file, with the place of its log. */
internal class WrittenHeader(val header: LogHeader, val part: Int? = null, val parts: Int? = null)

/** The fields of a header, after its format. */
internal object HeaderShape : Shape<WrittenHeader>() {
    val study = required("study", Identifier) { it.header.study }
    val course = optional("course", Identifier) { it.header.course }
    val device = optional("device", Identifier) { it.header.device }
    val time = optional("time", Whole.TIME) { it.header.time }
    val part = optional("part", SmallWhole.POSITION) { it.part }
    val parts = optional("parts", SmallWhole.POSITION) { it.parts }

    fun build(values: Values): WrittenHeader? {
        val header = LogHeader(values[study], values[course], values[device], values[time])
        val part = values[part]
        val parts = values[parts]
        val isRight = if (part == null || parts == null) part == parts else part <= parts
        return if (isRight) WrittenHeader(header, part, parts) else null
    }
}

/** The last line of a log. */
internal class EndLine(val events: Int, val checksum: String, val part: Int?)

internal object EndShape : Shape<EndLine>() {
    val events = required(EVENTS, SmallWhole.COUNT) { it.events }
    val checksum = required(CHECKSUM, Identifier) { it.checksum }
    val part = optional("part", SmallWhole.POSITION) { it.part }

    fun build(values: Values) = EndLine(values[events], values[checksum], values[part])
}

private class ProgressReader(private val text: String) {
    private val json = JsonLineReader(text)
    private val logs = mutableListOf<LogReading>()
    private val problems = mutableListOf<ProgressProblem>()
    private var log: OpenLog? = null

    /** The place in the file of the last log, and how many there should be. Zero if the file does not say it. */
    private var part = 0
    private var parts = 0
    private var areMissing = false

    /** A log whose end has not been found yet. */
    private class OpenLog(val header: LogHeader?) {
        val events = mutableListOf<Event>()
        val checksum = Checksum()

        /** How many lines there were before each event. */
        private val positions = mutableListOf<Int>()
        var lines = 0
            private set

        /** How many lines there were before the first one that cannot be read. */
        var firstDamaged = Int.MAX_VALUE
            private set

        fun add(event: Event?) {
            if (event != null) {
                events += event
                positions += lines
            } else if (firstDamaged == Int.MAX_VALUE) firstDamaged = lines
            lines++
        }

        fun reading(isWhole: Boolean) = LogReading(header, events, lines - events.size, isWhole)

        /** Its events, up to a line and from there on. Only the first ones are known to be of this log. */
        fun splitAt(line: Int): List<LogReading> {
            val count = positions.count { it < line }
            val damagedBefore = minOf(line, lines) - count
            return listOf(
                LogReading(header, events.take(count), damagedBefore, isWhole = false),
                LogReading(null, events.drop(count), lines - events.size - damagedBefore, isWhole = false),
            )
        }
    }

    fun read(): ProgressReading {
        var from = if (text.startsWith(BYTE_ORDER_MARK)) 1 else 0
        var line = 0
        var lastLine = 0
        while (from <= text.length) {
            val lineFeed = text.indexOf('\n', from)
            val next = if (lineFeed < 0) text.length else lineFeed
            val to = if (next > from && text[next - 1] == '\r') next - 1 else next
            line++
            if (!isBlank(from, to)) {
                lastLine = line
                if (!readLine(line, from, to)) return ProgressReading(emptyList(), problems, isWhole = false)
            }
            from = next + 1
        }
        if (log != null) cutShort(lastLine, nextPart = null)
        if (logs.all { it.header == null && it.events.isEmpty() }) return notProgress(isEmpty = lastLine == 0)
        if (part < parts) missing(lastLine, part + 1, parts)
        return ProgressReading(logs, problems, isWhole = !areMissing && logs.all { it.isWhole })
    }

    private fun isBlank(from: Int, to: Int): Boolean {
        for (n in from until to) if (text[n] != ' ' && text[n] != '\t') return false
        return true
    }

    private fun notProgress(isEmpty: Boolean): ProgressReading {
        val message =
            if (isEmpty) "The file is empty"
            else "No line of the file is a header or an event. If the file is compressed, decompress it first"
        val problem = ProgressProblem(ProgressProblemKind.NOT_PROGRESS, 1, message)
        return ProgressReading(emptyList(), listOf(problem), isWhole = false)
    }

    private fun report(kind: ProgressProblemKind, line: Int, message: String) {
        if (problems.size < MOST_PROBLEMS) problems += ProgressProblem(kind, line, message)
    }

    private fun missing(line: Int, part: Int, parts: Int) {
        areMissing = true
        report(ProgressProblemKind.MISSING_LOGS, line, "Log $part of $parts should be here, and it is missing")
    }

    /** `false` if nothing else has to be read. */
    private fun readLine(line: Int, from: Int, to: Int): Boolean {
        val fields = json.read(from, to)
        when {
            fields == null -> unknown(line, from, to, NOT_JSON)
            KIND in fields -> event(line, from, to, readEvent(fields))
            FORMAT_FIELD in fields -> return header(line, from, to, fields)
            CHECKSUM in fields -> end(line, fields)
            else -> unknown(line, from, to, "It is not a header, an event or the end of a log")
        }
        return true
    }

    private fun header(line: Int, from: Int, to: Int, fields: Fields): Boolean {
        val format = fields.take(FORMAT_FIELD)!!
        if (isNewerFormat(format)) {
            val message = "It uses format $format, which is newer than this program. Update the program to read it"
            problems.clear()
            report(ProgressProblemKind.NEWER_FORMAT, line, message)
            return false
        }
        val values = HeaderShape.values(fields)
        val isRight = SmallWhole.POSITION.read(format) == FORMAT && values is Outcome.Read && !fields.haveRepeated()
        val written = if (isRight) HeaderShape.build(values.value) else null
        // A damaged one is taken as the one that was expected.
        val nextPart = if (written == null) part + 1 else written.part ?: 0
        if (log != null) cutShort(line, nextPart)
        if (written == null) {
            val why = (values as? Outcome.Damaged)?.message ?: "Its format, or which log of the file it is, is wrong"
            open(null, from, to)
            report(ProgressProblemKind.DAMAGED_HEADER, line, why)
            return true
        }
        // If the header of the last log was missing, its end line may have said which one it was.
        val expected = if (part < parts || parts == 0 && part > 0) part + 1 else 1
        if ((written.part ?: 1) != expected) missing(line, expected, if (part < parts) parts else written.parts ?: 1)
        open(written.header, from, to)
        part = written.part ?: 0
        parts = written.parts ?: 0
        return true
    }

    /** Starts a log. Its first line is that between the two positions. */
    private fun open(header: LogHeader?, from: Int, to: Int) {
        log = OpenLog(header).also { it.checksum.addLine(text, from, to) }
        // If its header is damaged, it is taken as the one that was expected.
        if (header == null && part < parts) part++
    }

    private fun event(line: Int, from: Int, to: Int, reading: EventReading) {
        if (log == null) {
            open(null, from, from)
            report(ProgressProblemKind.DAMAGED_HEADER, line, "There should be a header before this event")
        }
        val log = log!!
        log.add(reading.event)
        log.checksum.addLine(text, from, to)
        if (reading.event == null) report(ProgressProblemKind.DAMAGED_EVENT, line, reading.problem.orEmpty())
    }

    /** A line that could be anything. It is taken as what should be there: a header, or an event. */
    private fun unknown(line: Int, from: Int, to: Int, problem: String) {
        if (log != null) return event(line, from, to, EventReading(null, problem))
        open(null, from, to)
        report(ProgressProblemKind.DAMAGED_HEADER, line, problem)
    }

    private fun end(line: Int, fields: Fields) {
        val log = log ?: return withoutLog(line)
        val values = EndShape.values(fields)
        if (values !is Outcome.Read || fields.haveRepeated()) return cutShort(line, nextPart = 0)
        val written = EndShape.build(values.value)
        when {
            log.header == null -> part = written.part ?: part
            written.part == null -> if (part > 0) return cutShort(line, nextPart = 0)
            written.part != part -> return endOfAnother(line, log, written)
        }
        val matches = written.events == log.lines && written.checksum == log.checksum.toString()
        if (!matches) {
            val message =
                if (written.events != log.lines) "There should be ${written.events} events, and there are ${log.lines}"
                else "The checksum does not match, so at least one line is not as it was written"
            report(ProgressProblemKind.ALTERED, line, message)
        }
        close(listOf(log.reading(isWhole = matches && log.header != null)))
    }

    /** An end line that closes nothing. Something was lost before it. */
    private fun withoutLog(line: Int) {
        areMissing = true
        report(ProgressProblemKind.DAMAGED_HEADER, line, "There should be a log before this line, which closes one")
    }

    /**
     * The end of the log that was open and the header of this one were lost, so the events of both seem to be of the
     * first. They would be saved in a course that is not theirs. The last ones are of this one, which has no header.
     */
    private fun endOfAnother(line: Int, log: OpenLog, end: EndLine) {
        val ended = end.part!!
        report(ProgressProblemKind.CUT_SHORT, line, "This line closes another log. Events may be missing")
        report(ProgressProblemKind.DAMAGED_HEADER, line, "The header of the log that ends here is missing")
        val isNext = ended == part + 1
        if (ended > part + 1) missing(line, part + 1, parts)
        // Before the last ones there may be others of a log that was lost whole.
        close(log.splitAt(if (isNext) minOf(log.firstDamaged, maxOf(0, log.lines - end.events)) else 0))
        part = ended
        if (part > parts) parts = 0
    }

    /** [nextPart] is that of the header that comes now, 0 if nobody knows it, and `null` if nothing else comes. */
    private fun cutShort(line: Int, nextPart: Int?) {
        report(ProgressProblemKind.CUT_SHORT, line, "The log ends without a line that closes it. Events may be missing")
        val log = log!!
        // The line that cannot be read may be the end of this log, and what follows it, part of a lost one.
        val isMixed = part < parts && nextPart != part + 1 && log.firstDamaged < log.lines - 1
        close(if (isMixed) log.splitAt(log.firstDamaged) else listOf(log.reading(isWhole = false)))
    }

    private fun close(readings: List<LogReading>) {
        logs += readings
        log = null
    }

    private companion object {
        const val BYTE_ORDER_MARK = "\uFEFF"

        fun isNewerFormat(format: JsonElement): Boolean {
            val digits = (format as? JsonPrimitive)?.takeIf { !it.isString }?.content ?: return false
            // However large it is.
            return digits.all { it in '0'..'9' } && (digits.length > 1 || digits.single() - '0' > FORMAT)
        }
    }
}
