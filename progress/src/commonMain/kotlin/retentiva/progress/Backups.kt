/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/. */

package retentiva.progress

import retentiva.textmap.textSet

/*
 * Copies of a history, and what the app has to tell the learner about them and about the clock. Nothing here opens a
 * file: the app reads and writes them, and gives their contents.
 */

/** What a log of a file has, to show it before saving anything. */
class LogContents internal constructor(
    /** `null` if its header could not be read. Then nobody knows its course either, and it cannot be added. */
    val study: String?,
    /** `null` in the log of what concerns the whole study. */
    val course: String?,
    /** How many events it has of each kind that this version knows. */
    val events: Map<String, Int>,
    /** How many different ones this history does not have, not even because they came in another file. */
    val newEvents: Int,
    /** How many lines could not be read. */
    val damagedEvents: Int,
    /** How many different items were answered. */
    val items: Int,
    /** The first and the last study day on which something was answered. */
    val firstDay: Int?,
    val lastDay: Int?,
)

/** What a file has, and whether it is of this study. */
class FileContents internal constructor(
    val logs: List<LogContents>,
    /**
     * Whether it can be added as it is. If not, ask the learner first, and bring it in with [History.importOf], which
     * can be undone as a whole. It is `null` if nobody knows, because no header can be read: then it cannot be brought
     * in either.
     */
    val isOfThisStudy: Boolean?,
    /** Whether every log is here, as it was written. */
    val isWhole: Boolean,
    /** Whether the file, or some event of it, needs a newer version of the program. */
    val needsUpdate: Boolean,
)

/** What a file has, and how much of it is new. Nothing is added. */
fun History.contentsOf(file: ProgressReading): FileContents {
    val logs = file.logs.map { log ->
        val answers = log.events.mapNotNull { it.fact as? Fact.Answer }
        LogContents(
            study = log.header?.study,
            course = log.header?.course,
            events = log.events.filter { it.fact !is Fact.Unknown }.groupingBy { it.fact.kind }.eachCount(),
            newEvents = if (log.header == null) 0 else log(log.header.course).countUnknown(log.events),
            damagedEvents = log.damagedEvents,
            items = textSet(answers.map { it.item }).size,
            firstDay = answers.minOfOrNull { it.day },
            lastDay = answers.maxOfOrNull { it.day },
        )
    }
    return FileContents(
        logs,
        isOfThisStudy = logs.mapNotNull { it.study }.takeIf { it.isNotEmpty() }?.all { it == study },
        isWhole = file.isWhole,
        needsUpdate = file.needsUpdate,
    )
}

/**
 * How many events of an earlier backup are not in a later one. Only with 0 can the later one take its place. If there
 * are any, something was lost, and the learner has to know.
 *
 * It is `null` if part of the earlier one could not be read, because then nobody knows what else it had: it is damaged,
 * or of a newer version, or it is not a backup. Set it aside, and write the later one beside it.
 */
fun countMissing(earlier: ProgressReading, later: ProgressReading): Int? {
    if (earlier.problems.isNotEmpty()) return null
    val histories = LinkedHashMap<String, History>()
    for (log in later.logs) log.header?.let { header ->
        histories.getOrPut(header.study) { History(header.study) }.add(header.course, log.events)
    }
    return earlier.logs.sumOf { log ->
        val header = log.header!!
        val history = histories[header.study] ?: History(header.study)
        history.log(header.course).missingFrom(log.events).size
    }
}

/** A backup that the app has written. */
data class Backup(
    /** Anything that serves the app to find it, such as the name of the file. */
    val name: String,
    /** When it was written. */
    val time: Long,
    /** The day on which it was written, for the learner. */
    val day: Int,
)

private const val DAILY = 7
private const val WEEKLY = 4
private const val MONTHLY = 6

/** The day 0 is a Thursday, and weeks start on Monday. */
private const val DAYS_SINCE_MONDAY = 3
private const val DAYS_OF_A_WEEK = 7

/**
 * Which backups are kept: the last one of each of the last seven days that have any, of the last four weeks and of the
 * last six months. The rest can be deleted. Damage can go unnoticed for some time, and then the recent ones have it.
 *
 * Those with a day that has not come yet, because the clock was ahead, are kept and do not take the place of any other.
 */
fun backupsToKeep(backups: List<Backup>, today: Int): List<Backup> {
    val (past, ahead) = backups.sortedWith(compareBy({ it.day }, { it.time })).partition { it.day <= today }
    fun lastOf(count: Int, period: (Backup) -> Any) =
        past.associateBy(period).values.sortedWith(compareBy({ it.day }, { it.time })).takeLast(count)
    val kept = lastOf(DAILY) { it.day } +
        lastOf(WEEKLY) { (it.day + DAYS_SINCE_MONDAY).floorDiv(DAYS_OF_A_WEEK) } +
        lastOf(MONTHLY) { monthOf(it.day * MILLISECONDS_OF_A_DAY) }
    return backups.filter { it in kept || it in ahead }
}

/**
 * Whether the learner has to be told that backups are not being made: something that was recorded a week ago or more is
 * in none. [lastBackup] is when the last good one was written, or `null` if there is none. One that has not come yet,
 * because the clock was ahead, says nothing, and it is as if there was none.
 *
 * It looks at the time of each event. What arrives from another device after the backup, but was recorded before, is
 * not noticed: that device has it too. [countMissing] looks at the events themselves.
 */
fun History.isBackupOverdue(lastBackup: Long?, now: Long): Boolean {
    val limit = now - DAYS_OF_A_WEEK * MILLISECONDS_OF_A_DAY
    val last = lastBackup?.takeIf { it <= now }
    return (courseNames + null).any { course ->
        log(course).events.any { it.time <= limit && (last == null || it.time > last) }
    }
}

/** Why the clock of the device does not seem right. */
enum class ClockProblem(val description: String) {
    /** It is behind now, or it was ahead then. A difference of five minutes is allowed. */
    BEFORE_THE_LAST_EVENT("something was already recorded at a later time"),

    /** The learner has taken a long break, or the clock is ahead. */
    LONG_AFTER_THE_LAST_EVENT("nothing was recorded for more than two months"),
}

/** The clocks of two devices are never exactly the same. */
private const val ALLOWED_DIFFERENCE = 5 * 60_000L
private const val LONG_BREAK = 60 * MILLISECONDS_OF_A_DAY

/**
 * Whether what the clock says fits the history. Ask before recording anything: what is recorded with a wrong clock gets
 * a wrong study day. What was already recorded with one can be undone with a [VoidTarget.Range].
 */
fun History.clockProblem(now: Long): ClockProblem? {
    val last = (courseNames + null).mapNotNull { log(it).latestTime }.maxOrNull() ?: return null
    return when {
        now < last - ALLOWED_DIFFERENCE -> ClockProblem.BEFORE_THE_LAST_EVENT
        now > last + LONG_BREAK -> ClockProblem.LONG_AFTER_THE_LAST_EVENT
        else -> null
    }
}
