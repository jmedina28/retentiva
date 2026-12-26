/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/. */

// The types of the other modules are exported too, in the same library.
@file:Suppress("NON_EXPORTABLE_TYPE")
@file:JsExport

package retentiva.memory

/*
 * What a JavaScript program sees of a calendar.
 */

import retentiva.course.CourseSource
import retentiva.course.Level
import retentiva.progress.Moment
import retentiva.progress.NEVER
import retentiva.progress.PlainHistoryChange
import retentiva.progress.StudyHistory
import retentiva.progress.lineFor
import retentiva.progress.writeEvent
import retentiva.textmap.EngineInternal

/** What is known now of an item. */
class PlainItemState internal constructor(
    val item: String,
    /** A study day, or `null` if it does not have to come back. */
    val due: Int?,
    val isAnswered: Boolean,
    val isMastered: Boolean,
    val isFailing: Boolean,
    val isExcluded: Boolean,
    val isRetired: Boolean,
    val memorySpan: Int,
    /** `recognize`, `complete`, `recall` or `apply`. */
    val level: String,
    val stability: Double?,
    val difficulty: Double?,
    val step: Int?,
    val lastDay: Int,
    val firstSeen: Int,
    val successes: Int,
    val failures: Int,
)

/** One of the events of an item, and what came of it. */
class PlainItemEvent internal constructor(
    val line: String,
    val effect: String,
    val description: String,
    val fingerprint: String,
)

/** Where an item that is not in the course would be. */
external interface ItemOfAnApp {
    val section: String?
    val validSince: String?
    val isShownFirst: Boolean?
    val isRetired: Boolean?
}

external interface PlainMemory {
    val stability: Double
    val difficulty: Double
}

/** A memory model written by an app. Ratings are `again`, `hard`, `good` and `easy`. See `MemoryModel` in Kotlin. */
external interface ModelOfAnApp {
    val name: String
    fun first(rating: String): PlainMemory
    fun next(before: PlainMemory, days: Int, rating: String): PlainMemory
    fun recall(stability: Double, days: Int): Double
    fun interval(stability: Double, retention: Double, longest: Int): Int
    fun recallAfter(times: Double): Double
    fun timesUntil(recall: Double): Double
}

external interface CalendarOptions {
    /** Says where an item that is not in the course would be. `undefined` if it is not an item. */
    val findItem: ((String) -> ItemOfAnApp?)?
    val model: ModelOfAnApp?
}

private fun syllabusOf(course: CourseSource, options: CalendarOptions?): Syllabus {
    val syllabus = requireNotNull(course.course) { "The course cannot be read. Its validate() says why" }.syllabus()
    val findItem = options?.findItem
    return if (findItem == null) syllabus else WithOtherItems(syllabus, findItem)
}

private fun modelOf(options: CalendarOptions?): MemoryModel = options?.model?.let(::PluggedModel) ?: Fsrs6()

/**
 * When each item of a course comes back. The line that [eventFor] gives is saved, added to the history, and then the
 * calendar is updated:
 *
 *     const line = calendar.eventFor(answer, moment);
 *     await save(line);
 *     calendar.update(history.add('french-bakery', [line]));
 */
class StudyCalendar internal constructor(
    @JsExport.Ignore @property:EngineInternal val calendar: ReviewCalendar,
) {
    /** The name of the course in the history. */
    val course: String get() = calendar.course

    /** Takes in what has changed. Gives how many dates are now another one. */
    fun update(change: PlainHistoryChange): Int = calendar.update(change.change)

    /**
     * The line to save for something that has just happened, written as in the format but without what the engine
     * decides: `{ kind: 'answer', item: 'le-pain', exercise: 'le-pain-1', day: 20833, result: 'correct' }`. Nothing
     * changes until it is added.
     *
     * [workload] says how busy each day already is: a number, `Infinity` for a day off, or nothing if it is free.
     * Without it, the reviews of this course are counted.
     */
    fun eventFor(fact: dynamic, moment: Moment, workload: ((Int) -> Double?)? = null): String =
        lineFor(fact, moment) { own, time, device, type ->
            calendar.eventFor(own, time, device, type, workload?.let { busy -> Workload { numberOrZero(busy(it)) } })
        }

    fun state(item: String): PlainItemState? = calendar.state(item)?.let(::plain)
    fun states(): Array<PlainItemState> = calendar.states().map(::plain).toTypedArray()

    /** What has to be reviewed on a day, the most overdue first. */
    fun dueOn(day: Int): Array<PlainItemState> {
        requireDay(day)
        return calendar.dueOn(day).map(::plain).toTypedArray()
    }

    /** The items of a section and of those inside it, to start them over. With `null`, those of the whole course. */
    fun itemsIn(section: String?): Array<String> = calendar.itemsIn(section).toTypedArray()
    fun isExcluded(item: String): Boolean = calendar.isExcluded(item)
    fun recallOn(day: Int, item: String): Double? {
        requireDay(day)
        return calendar.recallOn(day, item)
    }

    fun personalFactorOf(section: String?): Double = calendar.personalFactorOf(section)
    fun targetRetentionOf(section: String?): Double = calendar.targetRetentionOf(section)

    /** Whether some date may be wrong because this version does not know something that is in the history. */
    val needsUpdate: Boolean get() = calendar.needsUpdate

    /** What came of each event of an item. */
    fun historyOf(item: String): Array<PlainItemEvent> = calendar.historyOf(item).map {
        PlainItemEvent(writeEvent(it.event), it.effect.name, it.effect.description, it.fingerprint)
    }.toTypedArray()

    companion object {
        /** The calendar of a course, computed from everything that its history has. */
        @JsStatic
        fun of(
            history: StudyHistory,
            name: String,
            course: CourseSource,
            options: CalendarOptions? = null,
        ): StudyCalendar =
            StudyCalendar(ReviewCalendar(history.history, name, syllabusOf(course, options), modelOf(options)))
    }
}

/** For the compiler it is already a number. With anything else, nothing would seem to be due. */
private fun requireDay(day: Int) = require(js("Number.isInteger")(day).unsafeCast<Boolean>()) {
    "The day must be a whole number, such as the one that studyDay gives"
}

/** A table of the busy days does not have the free ones. */
private fun numberOrZero(value: Double?): Double {
    if (value == null) return 0.0
    require(jsTypeOf(value) == "number") { "The workload of a day must be a number" }
    return value
}

/** A course of a study, by its name in the history. */
external interface CourseToOpen {
    val name: String
    val course: CourseSource
}

/** A study that was opened from a snapshot. */
class PlainSavedStudy internal constructor(
    /** What the app wrote with the snapshot, to know which events it saved later. They have to be added now. */
    val mark: String,
    /** Only what happens next can be added to it. See `needsWholeHistory`. */
    val history: StudyHistory,
    /** One for each course, in the same order. */
    val calendars: Array<StudyCalendar>,
)

/**
 * Writes what is known now, to open the study sooner the next time. It needs all the calendars of a history. [mark] is
 * anything that tells the app which events are in it, such as how many it had saved. It is not a backup.
 */
@JsName("writeSnapshot")
fun writeStudySnapshot(calendars: Array<StudyCalendar>, mark: String): String =
    writeSnapshot(calendars.map { it.calendar }, mark)

/** Opens a snapshot, or gives `null` if it cannot be used. Then the whole history has to be opened. */
@JsName("openSnapshot")
fun openStudySnapshot(
    text: String,
    study: String,
    courses: Array<CourseToOpen>,
    options: CalendarOptions? = null,
): PlainSavedStudy? {
    val syllabuses = courses.associate { it.name to syllabusOf(it.course, options) }
    val saved = openSnapshot(text, study, syllabuses, modelOf(options)) ?: return null
    val calendars = courses.map { StudyCalendar(saved.calendars.getValue(it.name)) }
    return PlainSavedStudy(saved.mark, StudyHistory(saved.history), calendars.toTypedArray())
}

private fun plain(state: ItemState) = PlainItemState(
    state.item,
    state.due.takeIf { it != NEVER },
    state.isAnswered,
    state.isMastered,
    state.isFailing,
    state.isExcluded,
    state.isRetired,
    state.memorySpan,
    when (state.level) {
        Level.RECOGNIZE -> "recognize"
        Level.COMPLETE -> "complete"
        Level.RECALL -> "recall"
        Level.APPLY -> "apply"
    },
    state.memory?.stability,
    state.memory?.difficulty,
    state.step,
    state.lastDay,
    state.firstSeen,
    state.successes,
    state.failures,
)

/** The model of the engine, for an app that wants to change only part of it. */
class PlainFsrs6 {
    private val model = Fsrs6()
    val name: String get() = model.name
    private fun rating(text: String) =
        requireNotNull(Rating.entries.firstOrNull { it.name.lowercase() == text }) { "There is no rating \"$text\"" }

    private fun plain(memory: MemoryState): PlainMemory {
        val plain = js("{}")
        plain.stability = memory.stability
        plain.difficulty = memory.difficulty
        return plain.unsafeCast<PlainMemory>()
    }

    fun first(rating: String): PlainMemory = plain(model.first(rating(rating)))
    fun next(before: PlainMemory, days: Int, rating: String): PlainMemory =
        plain(model.next(MemoryState(before.stability, before.difficulty), days, rating(rating)))

    fun recall(stability: Double, days: Int): Double = model.recall(stability, days)
    fun interval(stability: Double, retention: Double, longest: Int): Int =
        model.interval(stability, retention, longest)

    fun recallAfter(times: Double): Double = model.recallAfter(times)
    fun timesUntil(recall: Double): Double = model.timesUntil(recall)
}
