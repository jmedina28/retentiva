/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/. */

package retentiva.memory

import retentiva.progress.Checksum
import retentiva.progress.History
import retentiva.progress.SnapshotLine
import retentiva.progress.SnapshotReader
import retentiva.progress.SnapshotWriter
import retentiva.progress.historyFrom
import retentiva.progress.writeTo
import retentiva.textmap.TextMap
import retentiva.textmap.textMap

/*
 * What has already been computed, so that a study opens without going through years of history. It has nothing that
 * cannot be computed again, so it can be thrown away at any time.
 */

/** A study that was opened from a snapshot. */
class SavedStudy internal constructor(
    /** What the app wrote with the snapshot, to know which events it saved later. They have to be added now. */
    val mark: String,
    /** Only what happens next can be added to it. For anything else it throws `WholeHistoryNeededException`. */
    val history: History,
    /** One for each course. */
    val calendars: Map<String, ReviewCalendar>,
)

/** What a snapshot has of a calendar. */
internal class SavedCalendar(
    val tracks: TextMap<Track>,
    val missing: TextMap<Unit>,
    val recent: RecentAnswers,
)

/** The first field of a snapshot. It changes if the way of writing it does. */
private const val KIND = "retentiva-snapshot-1"

/**
 * Writes a snapshot of a history and of its calendars, all of which have to be up to date. [mark] is anything that
 * tells the app which events are in it, such as how many it had saved.
 *
 * It is only for this device and this version of the engine. It is not a backup.
 */
fun writeSnapshot(calendars: List<ReviewCalendar>, mark: String): String {
    val history = requireNotNull(calendars.firstOrNull()) { "There are no calendars" }.history
    require(calendars.all { it.history === history }) { "The calendars are not of the same history" }
    return SnapshotWriter().apply {
        line(KIND, ENGINE_VERSION, history.study, mark)
        history.writeTo(this)
        line(calendars.size)
        for (calendar in calendars) write(calendar)
    }.finish()
}

/**
 * Opens a snapshot, or gives `null` if it cannot be used: because it is damaged, because it was written by another
 * version of the engine, or because a course has changed. Then the app opens the whole history, as it does the first
 * time. [courses] are those of the study, by the name that they have in the history.
 */
fun openSnapshot(
    text: String,
    study: String,
    courses: Map<String, Syllabus>,
    model: MemoryModel = Fsrs6(),
): SavedStudy? {
    val snapshot = SnapshotReader(text)
    if (!snapshot.isWhole) return null
    val head = snapshot.next()
    if (head.text(0) != KIND || head.text(1) != ENGINE_VERSION || head.text(2) != study) return null
    val history = historyFrom(study, snapshot)
    val calendars = LinkedHashMap<String, ReviewCalendar>()
    repeat(snapshot.next().whole(0)) {
        val calendar = readCalendar(snapshot, history, courses, model) ?: return null
        calendars[calendar.course] = calendar
    }
    for ((course, syllabus) in courses) if (course !in calendars) {
        if (history.log(course).size > 0) return null
        val nothing = SavedCalendar(textMap(), textMap(), RecentAnswers())
        calendars[course] = ReviewCalendar(history, course, syllabus, model, nothing)
    }
    return SavedStudy(head.text(3), history, calendars)
}

private fun SnapshotWriter.write(calendar: ReviewCalendar) {
    val saved = calendar.saved()
    val sections = textMap<Unit>()
    saved.tracks.forEach { item, _ -> sections[calendar.syllabus.find(item)!!.section ?: ""] = Unit }
    line(calendar.course, calendar.model.name, sections.size, saved.missing.size, saved.tracks.size)
    sections.forEach { section, _ ->
        // With a rule that is another one, what was computed no longer holds.
        line(section, calendar.syllabus.rulesOf(section.ifEmpty { null }).toString())
        line(*saved.recent.numbersOf(section) { emptyList() }.toTypedArray())
    }
    saved.missing.forEach { item, _ -> line(item) }
    saved.tracks.forEach { item, track -> write(track, calendar.syllabus.find(item)!!) }
}

private fun readCalendar(
    snapshot: SnapshotReader,
    history: History,
    courses: Map<String, Syllabus>,
    model: MemoryModel,
): ReviewCalendar? {
    val head = snapshot.next()
    val syllabus = courses[head.text(0)] ?: return null
    if (head.text(1) != model.name) return null
    val recent = RecentAnswers()
    repeat(head.whole(2)) {
        val section = snapshot.next()
        if (syllabus.rulesOf(section.textOrNull(0)).toString() != section.text(1)) return null
        val numbers = snapshot.next()
        recent.put(section.text(0), (0 until numbers.size).mapNotNull(numbers::numberOrNull))
    }
    val missing = textMap<Unit>()
    repeat(head.whole(3)) {
        val item = snapshot.next().text(0)
        if (syllabus.find(item) != null) return null
        missing[item] = Unit
    }
    val tracks = textMap<Track>()
    repeat(head.whole(4)) {
        val line = snapshot.next()
        val place = syllabus.find(line.text(0)) ?: return null
        val isSame = line.textOrNull(1) == place.section && line.textOrNull(2) == place.validSince &&
            line.flag(3) == place.isShownFirst
        if (!isSame) return null
        tracks[line.text(0)] = readTrack(line)
    }
    return ReviewCalendar(history, head.text(0), syllabus, model, SavedCalendar(tracks, missing, recent))
}

private fun SnapshotWriter.write(track: Track, place: SyllabusItem) {
    val decision = track.decision
    line(
        track.item, place.section, place.validSince, place.isShownFirst,
        track.memory?.stability, track.memory?.difficulty, track.step, track.isAnswered, track.lastDay,
        track.highestDay, track.firstSeen, track.successes, track.failures, track.isMastered, track.isFailing,
        track.isExcluded, track.fingerprint, track.broughtTo, track.through.takeIf { it.isFinite() },
        track.practiceThrough.takeIf { it.isFinite() },
        decision?.day, decision?.isTomorrow, decision?.isFinished, decision?.stability, decision?.factor,
        decision?.step, decision?.place, decision?.known, decision?.target, decision?.date, decision?.limit,
        decision?.isFixed, track.isBackForItsResult,
    )
}

private fun readTrack(line: SnapshotLine): Track = Track(line.text(0)).apply {
    memory = line.numberOrNull(4)?.let { MemoryState(it, line.number(5)) }
    step = line.whole(6)
    isBackForItsResult = line.flag(32)
    isAnswered = line.flag(7)
    lastDay = line.whole(8)
    highestDay = line.whole(9)
    firstSeen = line.whole(10)
    successes = line.whole(11)
    failures = line.whole(12)
    isMastered = line.flag(13)
    isFailing = line.flag(14)
    isExcluded = line.flag(15)
    fingerprint = line.whole(16)
    broughtTo = line.whole(17)
    through = line.numberOrNull(18) ?: Double.NEGATIVE_INFINITY
    practiceThrough = line.numberOrNull(19) ?: Double.NEGATIVE_INFINITY
    decision = line.numberOrNull(20)?.let {
        Decision(
            day = it.toInt(),
            isTomorrow = line.flag(21),
            isFinished = line.flag(22),
            stability = line.number(23),
            factor = line.number(24),
            step = line.whole(25),
            place = line.number(26),
            known = line.numberOrNull(27),
            target = line.numberOrNull(28),
            date = line.numberOrNull(29)?.toInt(),
            limit = line.whole(30),
            isFixed = line.flag(31),
        )
    }
}
