/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/. */

package retentiva.plan

import retentiva.course.ChangeKind
import retentiva.memory.KnownItem
import retentiva.memory.ReviewCalendar
import retentiva.progress.AnswerResult
import retentiva.progress.Entry
import retentiva.progress.Fact
import retentiva.progress.LogChange
import retentiva.progress.NEVER
import retentiva.progress.SessionKind
import retentiva.textmap.textMap
import kotlin.math.max
import kotlin.math.min

/**
 * What a learner has done in a course, from its history. The calendar has what is known of each item. This has the rest
 * of what the planner needs: which exercises were asked and when, what was read and what was done today.
 */
internal class RecordedState(
    private val calendar: ReviewCalendar,
    material: Material,
    times: ExpectedTimes,
    numbers: PlanNumbers,
) : CourseState(material, calendar.model, times, numbers) {
    private val rules = Array(material.items.size) { n -> calendar.rulesOf(material.items[n].section) }

    /** What the calendar has of each item now. It is asked for many times each day. */
    private val knownNow = arrayOfNulls<KnownItem>(material.items.size)

    /** Of each reading, the first version of the course in which its text is the present one. */
    private val readSince: Array<String?> = arrayOfNulls(material.readings.size)

    override fun known(item: Int): KnownItem? = knownNow[item]
    override fun isInFixedSchedule(item: Int): Boolean = rules[item].steps != null

    /** Of each item, when it was due and the day of its last answer, according to what was stored. */
    private val storedDue = IntArray(material.items.size) { NEVER }
    private val storedDay = IntArray(material.items.size) { LONG_AGO }
    private var amendments = textMap<AnswerResult>()

    /** The days on which something was done, of any kind. */
    val studyDays = HashSet<Int>()

    /** The days on which something that was due was answered. */
    private val reviewDays = HashSet<Int>()

    /** How many items were answered for the first time, and how many of those were right. */
    var firstAnswers = 0
        private set
    var firstRight = 0
        private set
    private var lastPlace = Double.NEGATIVE_INFINITY

    init {
        val version = material.course.version
        for (change in material.course.changes.orEmpty()) {
            val reading = material.reading(change.reading)
            val isOut = version != null && change.since <= version
            if (reading == NONE || change.kind != ChangeKind.REVISION || !isOut) continue
            readSince[reading] = maxOf(readSince[reading] ?: change.since, change.since)
        }
        readHistory()
    }

    /** Goes through what counts of the history, in the logical order. */
    private fun readHistory() {
        forgetAll()
        storedDue.fill(NEVER)
        storedDay.fill(LONG_AGO)
        amendments = textMap()
        studyDays.clear()
        reviewDays.clear()
        firstAnswers = 0
        firstRight = 0
        lastPlace = Double.NEGATIVE_INFINITY
        val entries = calendar.history.log(calendar.course).validEntries
        for (entry in entries) (entry.event.fact as? Fact.Amendment)?.let { fact ->
            amendments[keyOf(fact.answer.time, fact.answer.order, fact.answer.device)] = fact.result
        }
        for (entry in entries) take(entry)
    }

    /** Takes in what has changed, without going through everything if it only goes at the end. */
    fun update(change: LogChange) {
        val log = calendar.history.log(calendar.course)
        val entries = change.started.map(log::entryOf)
        val isAtTheEnd = change.stopped.isEmpty() &&
            entries.all { it.place > lastPlace && !changesOthers(it.event.fact) }
        if (isAtTheEnd) entries.sortedBy { it.place }.forEach(::take) else readHistory()
    }

    /** What is recorded later can change what earlier events say. */
    private fun changesOthers(fact: Fact) =
        fact is Fact.Amendment || fact is Fact.Void || fact is Fact.Reset || fact is Fact.Withdrawal

    private fun take(entry: Entry) {
        lastPlace = max(lastPlace, entry.place)
        val fact = entry.event.fact
        dayOf(fact)?.let { studyDays += it }
        when (fact) {
            is Fact.Answer -> answer(entry, fact)
            is Fact.Introduction -> {
                val item = material.item(fact.item)
                if (item != NONE && !calendar.isPast(entry, fact.item)) dayShown[item] = max(dayShown[item], fact.day)
            }
            is Fact.Baseline -> {
                val item = material.item(fact.item)
                if (item != NONE && !calendar.isPast(entry, fact.item)) {
                    storedDay[item] = fact.day
                    storedDue[item] = fact.due
                }
            }
            is Fact.Advance -> {
                val item = material.item(fact.item)
                if (item != NONE && !calendar.isPast(entry, fact.item)) storedDue[item] = min(storedDue[item], fact.due)
            }
            is Fact.Reading -> read(entry, fact)
            is Fact.Activity -> {
                val exercise = fact.exercise?.let(material::exercise) ?: NONE
                if (fact.isSkipped) skipped += fact.activity to fact.day
                else activities += ActivityDone(fact.activity, exercise, fact.day, entry.place)
            }
            is Fact.Withdrawal -> material.exercise(fact.exercise).let { if (it != NONE) isWithdrawn[it] = true }
            else -> Unit
        }
    }

    private fun dayOf(fact: Fact): Int? = when (fact) {
        is Fact.Answer -> fact.day
        is Fact.Introduction -> fact.day
        is Fact.Reading -> fact.day
        // Whoever only skipped something did not study.
        is Fact.Activity -> fact.day.takeUnless { fact.isSkipped }
        else -> null
    }

    private fun answer(entry: Entry, fact: Fact.Answer) {
        val item = material.item(fact.item)
        if (item == NONE || calendar.isPast(entry, fact.item)) return
        see(entry, fact, item)
        val event = entry.event
        val result = amendments[keyOf(event.time, event.order, event.device)] ?: fact.result
        if (!fact.counts || fact.isRepeat || result == AnswerResult.NOT_ASKED) return
        learn(item, fact.day, isHere = fact.session == SessionKind.DAILY)
        if (storedDay[item] == LONG_AGO) {
            firstAnswers++
            if (result != AnswerResult.INCORRECT) firstRight++
        }
        val wasDue = storedDay[item] != LONG_AGO && storedDay[item] != fact.day && fact.day >= storedDue[item]
        if (wasDue) reviewDays += fact.day
        if (wasDue && fact.session != SessionKind.OPTIONAL_PRACTICE && !isInFixedSchedule(item)) {
            val target = fact.targetRetention ?: calendar.targetRetentionOf(material.items[item].section)
            reviews += ReviewDone(item, result != AnswerResult.INCORRECT, target)
        }
        storedDay[item] = fact.day
        fact.due?.let { storedDue[item] = it }
    }

    private fun keyOf(time: Long, order: Long, device: String?) = "$time $order ${device ?: ""}"

    private fun see(entry: Entry, fact: Fact.Answer, item: Int) {
        val exercise = material.exercise(fact.exercise)
        if (exercise == NONE || material.itemOf[exercise] != item) return
        lastExercise[item] = exercise
        lastAsked[exercise] = entry.place
        dayAsked[exercise] = fact.day
    }

    private fun read(entry: Entry, fact: Fact.Reading) {
        val reading = material.reading(fact.reading)
        if (reading == NONE) return
        wasEverRead[reading] = true
        val since = readSince[reading]
        val version = fact.version
        if (since != null && (version == null || version < since)) return
        if (material.itemsOfReading[reading].any { calendar.isPast(entry, material.items[it].id) }) return
        dayRead[reading] = max(dayRead[reading], fact.day)
    }

    private var changesSeen = -1

    /** Looks again at what the calendar knows, if it has changed. A session asks for it for every question. */
    fun refresh() {
        if (changesSeen == calendar.changes) return
        changesSeen = calendar.changes
        for (n in knownNow.indices) knownNow[n] = calendar.known(material.items[n].id)
    }

    /** What was done on a day in this course. */
    fun doneOn(day: Int, numbers: PlanNumbers): Done {
        val done = Done(LongArray(material.items.size), LongArray(material.readings.size), day in reviewDays)
        for (entry in calendar.history.log(calendar.course).validEntries) {
            when (val fact = entry.event.fact) {
                is Fact.Answer -> if (fact.day == day) {
                    val item = material.item(fact.item)
                    val exercise = material.exercise(fact.exercise)
                    val isRecalled = fact.result != AnswerResult.INCORRECT
                    val correction =
                        if (fact.session == SessionKind.MOCK_EXAM) 0
                        else times.correction[if (isRecalled) 0 else 1]
                    val expected = if (exercise == NONE) null else times.toAnswer(exercise, isRecalled)
                    val seen = if (item == NONE) null else known(item)?.takeIf { it.isKnown }?.firstSeen
                    val counted = counted(fact.milliseconds, expected, numbers) + correction
                    done.add(counted, isNew = seen == null || seen == day)
                    if (item != NONE) done.ofItems[item] += counted
                }
                is Fact.Introduction -> if (fact.day == day) {
                    val item = material.item(fact.item)
                    val expected = if (item == NONE) null else times.toIntroduce[item]
                    val counted = counted(fact.milliseconds, expected, numbers)
                    done.add(counted, isNew = true)
                    if (item != NONE) done.ofItems[item] += counted
                }
                is Fact.Reading -> if (fact.day == day) {
                    val reading = material.reading(fact.reading)
                    val expected = if (reading == NONE) null else times.toRead[reading]
                    val counted = counted(fact.milliseconds, expected, numbers)
                    done.add(counted, isNew = true)
                    if (reading != NONE) done.ofReadings[reading] += counted
                }
                is Fact.Activity -> if (fact.day == day) {
                    done.add(fact.milliseconds ?: 0, isNew = false)
                    done.onActivities += fact.milliseconds ?: 0
                }
                else -> Unit
            }
        }
        return done
    }

    class Done(val ofItems: LongArray, val ofReadings: LongArray, val isAnyReview: Boolean) {
        var milliseconds = 0L
            private set
        var onNew = 0L
            private set
        var onActivities = 0L

        fun add(milliseconds: Long, isNew: Boolean) {
            this.milliseconds += milliseconds
            if (isNew) onNew += milliseconds
        }
    }
}

/**
 * How long something counts. A phone that was left on the table says nothing about studying, so it is never much more
 * than what was expected.
 */
internal fun counted(milliseconds: Long?, expected: Long?, numbers: PlanNumbers): Long {
    if (milliseconds == null) return expected ?: 0
    return min(milliseconds, max(MILLISECONDS_OF_A_MINUTE, (expected ?: 0) * numbers.timesExpected))
}
