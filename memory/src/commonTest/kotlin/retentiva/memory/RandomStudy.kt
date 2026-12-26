/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/. */

package retentiva.memory

import retentiva.course.AfterLastStep
import retentiva.course.OnTargetIncrease
import retentiva.course.OptionalPractice
import retentiva.course.SameDayRepeat
import retentiva.course.Struggling
import retentiva.progress.AnswerReference
import retentiva.progress.AnswerResult
import retentiva.progress.Event
import retentiva.progress.EventLog
import retentiva.progress.Fact
import retentiva.progress.History
import retentiva.progress.HistoryChange
import retentiva.progress.LogHeader
import retentiva.progress.SessionKind
import retentiva.progress.VoidTarget
import retentiva.progress.WholeHistoryNeededException
import retentiva.progress.kind
import retentiva.progress.readEvent
import retentiva.progress.readProgress
import retentiva.progress.reference
import retentiva.progress.writeEvent
import retentiva.progress.writeProgress
import kotlin.random.Random

internal const val DAY = 86_400_000L

/** A course that is only its rules and where its items are. */
internal class SmallCourse(
    private val rules: Map<String?, ScheduleRules>,
    private val parents: Map<String, String>,
    val items: Map<String, SyllabusItem>,
) : Syllabus {
    override fun find(item: String) = items[item]
    override fun parentOf(section: String) = parents[section]
    override fun rulesOf(section: String?) = rules[section] ?: rules.getValue(null)
}

/** What a device has: what it saved, as lines, and what it computes from that. */
internal class Device(val name: String, private val courses: Map<String, Syllabus>) {
    /** The lines of each log. It is what the app would have in its storage. */
    val saved = mutableListOf<Pair<String?, String>>()
    var history = History("study")
        private set
    var calendars = courses.mapValues { (name, syllabus) -> ReviewCalendar(history, name, syllabus) }
        private set
    var version = "1"

    /** How many times the whole history was needed after opening a snapshot, and how many events went without it. */
    var timesWhole = 0
        private set
    var timesQuick = 0
        private set

    /** Saves some events and takes them in, as an app does. Gives how many dates changed. */
    fun save(events: Map<String?, List<Event>>): Int {
        for ((course, own) in events) for (event in own) saved += course to writeEvent(event)
        return takeIn { history -> events.map { (course, own) -> history.add(course, own) } }
    }

    fun save(course: String?, event: Event): Int = save(mapOf(course to listOf(event)))

    /** Takes in a file of another device of the study. */
    fun receive(file: String): Int {
        val reading = readProgress(file)
        check(reading.isWhole) { reading.problems.toString() }
        for (log in reading.logs) for (event in log.events) saved += log.header!!.course to writeEvent(event)
        return takeIn { history -> listOf(history.add(reading)) }
    }

    private fun takeIn(add: (History) -> List<HistoryChange>): Int {
        val before = history.isWhole
        val changes = try {
            add(history)
        } catch (_: WholeHistoryNeededException) {
            openWhole()
            timesWhole++
            return 0
        }
        if (!before) timesQuick++
        return changes.sumOf { change -> calendars.values.sumOf { it.update(change) } }
    }

    /** What an app does when only the snapshot was opened and it is not enough. */
    fun <T> withWhole(ask: () -> T): T = try {
        ask()
    } catch (_: WholeHistoryNeededException) {
        openWhole()
        timesWhole++
        ask()
    }

    fun openWhole() {
        history = historyOf(saved)
        calendars = courses.mapValues { (name, syllabus) -> ReviewCalendar(history, name, syllabus) }
    }

    fun snapshot(): String = writeSnapshot(calendars.values.toList(), saved.size.toString())

    /** Opens a snapshot that was written some time ago, and adds what was saved after it. */
    fun open(snapshot: String) {
        val study = checkNotNull(openSnapshot(snapshot, "study", courses)) { "The snapshot is not valid" }
        history = study.history
        calendars = study.calendars
        val later = saved.drop(study.mark.toInt()).groupBy({ it.first }, { read(it.second) })
        if (later.isNotEmpty()) takeIn { history -> later.map { (course, events) -> history.add(course, events) } }
    }

    fun file(): String = withWhole { writeProgress(history.logs(name, 1)) }

    companion object {
        fun read(line: String): Event = readEvent(line).run { event ?: error("$problem: $line") }

        fun historyOf(lines: List<Pair<String?, String>>) = History("study").apply {
            for ((course, own) in lines.groupBy({ it.first }, { it.second })) add(course, own.map(::read))
        }
    }
}

/** A study in several devices in which anything happens. With the same number, always the same one. */
internal class RandomStudy(seed: Int, private val steps: Int = 90, private val restarts: Boolean = true) {
    private val random = Random(seed)
    private fun <T> one(vararg from: T): T = from.random(random)
    private fun chance(part: Double) = random.nextDouble() < part

    private fun rules() = ScheduleRules(
        targetRetention = one(0.8, 0.85, 0.9),
        steps = if (chance(0.25)) one(listOf(1, 2, 4, 8, 16, 32), listOf(1, 20), listOf(3)) else null,
        afterLastStep = one(AfterLastStep.STOP, AfterLastStep.REPEAT),
        maxIntervalDays = one(5, 365, 36_500),
        retryPartialNextDay = chance(0.5),
        balanceWorkload = chance(0.5),
        personalize = chance(0.7),
        onTargetIncrease = one(OnTargetIncrease.KEEP_DATES, OnTargetIncrease.RESCHEDULE),
        sameDayRepeat = one(SameDayRepeat.IGNORE, SameDayRepeat.FAILURES_ONLY, SameDayRepeat.COUNT),
        optionalPractice = one(OptionalPractice.COUNT, OptionalPractice.FAILURES_ONLY),
        struggling = if (chance(0.3)) Struggling(one(1, 2, 3), one(2, 7)) else null,
    )

    /** `inner` is inside `outer`, and the course has items out of any section. */
    private fun course(prefix: String, count: Int) = SmallCourse(
        rules = listOf(null, "outer", "inner").associateWith { rules() },
        parents = mapOf("inner" to "outer"),
        items = (0 until count).associate { n ->
            "$prefix$n" to SyllabusItem(
                section = listOf("outer", "inner", null)[n % 3],
                validSince = if (chance(0.1)) one("2", "3") else null,
                isShownFirst = chance(0.3),
                isRetired = chance(0.05),
            )
        },
    )

    val courses: Map<String, SmallCourse> = mapOf("one" to course("p", 9), "two" to course("q", 3))

    /** The last one is not in its course, such as one that will arrive with the next version. */
    private val items = courses.mapValues { it.value.items.keys.toList() + "unknown" }

    /** Now and then two of them have the same identifier, because one was set up with the copy of the other. */
    val devices: List<Device> = buildList {
        val names = listOf("phone", if (chance(0.1)) "phone" else "computer", "tablet")
        for (name in names.take(if (chance(0.4)) 3 else 2)) add(Device(name, courses))
    }
    private var today = 20_000
    private val snapshots = mutableMapOf<Device, String>()

    init {
        val converted = conversion()
        for (device in devices) if (converted.isNotEmpty()) device.save(converted)
        repeat(steps) { step(devices.random(random)) }
    }

    /** What came from another program: baselines, with some of the answers that they reflect. */
    private fun conversion(): Map<String?, List<Event>> {
        val events = items.getValue("one").filter { chance(0.25) }.flatMap { item ->
            List(one(1, 1, 2)) { baseline(item) } + List(random.nextInt(4)) { n ->
                val result = one(AnswerResult.CORRECT, AnswerResult.INCORRECT)
                val recall = if (chance(0.7)) random.nextInt(500, 1000) / 1000.0 else null
                Event((19_970L + n) * DAY, Fact.PriorAnswer(item, 19_970 + n, result, predictedRecall = recall))
            }
        }
        return if (events.isEmpty()) emptyMap() else mapOf("one" to events)
    }

    private fun baseline(item: String): Event {
        val day = 19_990 + random.nextInt(9)
        val hasMemory = chance(0.7)
        val through = (day + if (chance(0.1)) 40 else 0) * DAY + DAY / 2
        return Event(
            20_000 * DAY + random.nextInt(3),
            Fact.Baseline(
                item, day, through,
                due = if (chance(0.05)) Int.MAX_VALUE else day + 1 + random.nextInt(30),
                version = one("1", "2", null),
                practiceThrough = if (chance(0.2)) through + 2 * DAY else null,
                stability = if (hasMemory) random.nextInt(1, 40) / 2.0 else null,
                difficulty = if (hasMemory) 5.25 else null,
                targetRetention = one(0.9, null),
                personalFactor = one(0.8, null),
                step = if (hasMemory) null else 1 + random.nextInt(6),
                isMastered = chance(0.2),
                isFailing = chance(0.2),
                successes = random.nextInt(5),
                failures = random.nextInt(3),
                firstSeen = one(day - 5, null),
            ),
        )
    }

    private fun step(device: Device) {
        if (chance(0.3)) today += random.nextInt(6)
        if (chance(0.02)) device.version = one("2", "3")
        // The clock is wrong now and then: ahead, or so far behind that the day goes back.
        val day = today + if (chance(0.02)) 30 else if (chance(0.02)) -400 else 0
        val time = day * DAY + random.nextInt(DAY.toInt())
        val course = if (chance(0.8)) "one" else "two"
        val item = if (chance(0.03)) "unknown" else items.getValue(course).dropLast(1).random(random)
        if (restarts && chance(0.05)) snapshots[device] = device.snapshot()
        if (restarts && chance(0.05)) snapshots[device]?.let(device::open)
        fun record(fact: Fact) = device.save(
            course,
            device.withWhole {
                try {
                    device.calendars.getValue(course).eventFor(fact, time, device.name)
                } catch (_: IllegalArgumentException) {
                    // About an item that is not in the course: it is as if another device had recorded it.
                    device.history.log(course).eventFor(fact, time, device.name)
                }
            },
        )
        if (chance(0.7)) {
            val session = if (chance(0.15)) SessionKind.OPTIONAL_PRACTICE else SessionKind.DAILY
            record(Fact.Answer(
                item, "$item-${one(1, 2)}", day,
                one(
                    AnswerResult.CORRECT, AnswerResult.CORRECT, AnswerResult.CORRECT, AnswerResult.EASY,
                    AnswerResult.PARTIAL, AnswerResult.INCORRECT, AnswerResult.INCORRECT,
                ).let { if (chance(0.03)) AnswerResult.NOT_ASKED else it },
                device.version, session = session, isRepeat = chance(0.05), counts = !chance(0.05),
                hints = if (chance(0.1)) 1 else 0, lookedAtText = chance(0.05),
            ))
            return
        }
        when (random.nextInt(14)) {
            0 -> record(Fact.Introduction(item, day, device.version))
            1 -> {
                val answer = known(device, course).filter { it.fact is Fact.Answer }.randomOrNull(random) ?: return
                val result = one(AnswerResult.CORRECT, AnswerResult.INCORRECT, AnswerResult.NOT_ASKED)
                val reference = AnswerReference(answer.time, answer.order, answer.device)
                record(Fact.Amendment((answer.fact as Fact.Answer).item, reference, result))
            }
            2, 3 -> undo(device, course, time)
            4 -> bringIn(device, day, time)
            5 -> record(Fact.Withdrawal("$item-1"))
            6 -> {
                val section = one("outer", "inner", null)
                val own = courses.getValue(course).items.filter { it.value.section == section }.keys.toList()
                record(if (chance(0.5)) Fact.Reset(listOf(item)) else Fact.Reset(own.ifEmpty { listOf(item) }, section))
            }
            7 -> record(Fact.Advance(item, day + 1, version = device.version))
            8 -> record(Fact.Setting.targetRetention(one(0.8, 0.87, 0.95, null), one("outer", "inner", null)))
            9 -> record(Fact.Exclusion(item, chance(0.6)))
            10 -> device.save(null, device.withWhole {
                val minutes = List(7) { one(0, 20, 60) }
                device.history.whole.eventFor(Fact.Setting.dailyMinutes(minutes), time, device.name)
            })
            11 -> record(Fact.Reading("reading", day))
            else -> device.receive(devices.filter { it !== device }.random(random).file())
        }
    }

    /** The events of a log that the device has saved. */
    private fun known(device: Device, course: String?) =
        device.saved.filter { it.first == course }.map { Device.read(it.second) }

    private fun undo(device: Device, course: String, time: Long) {
        val log = if (chance(0.15)) null else course
        val event = known(device, log).filter { it.fact !is Fact.Baseline }.randomOrNull(random) ?: return
        val import = (event.fact as? Fact.Import)?.id ?: event.origin.randomOrNull(random)
        val undone = device.withWhole {
            when {
                import != null -> try {
                    device.history.undoImport(import, time, device.name)
                } catch (_: IllegalArgumentException) {
                    val brought = (device.history.courseNames + null).flatMap { device.history.log(it).events }
                    val last = brought.filter { import in it.origin }.maxOf { it.order }
                    device.undoneElsewhereToo(null, VoidTarget.WholeImport(import), last, time)
                }
                chance(0.25) -> {
                    val range = VoidTarget.Range(
                        event.device, event.order..event.order + DAY, event.time..event.time + DAY,
                    )
                    device.history.log(log).eventFor(Fact.Void(range), time, device.name)
                }
                else -> {
                    val target = VoidTarget.OneEvent(event.reference)
                    try {
                        device.history.log(log).eventFor(Fact.Void(target), time, device.name)
                    } catch (_: IllegalArgumentException) {
                        device.undoneElsewhereToo(log, target, event.order, time)
                    }
                }
            }
        }
        device.save(if (import != null) null else log, undone)
    }

    /**
     * A second void, as another device would send it: this one does not prepare it. It gets the order that a void of a
     * period that ends at [last] would get, because both go after what they name.
     */
    private fun Device.undoneElsewhereToo(log: String?, target: VoidTarget, last: Long, time: Long): Event {
        val period = VoidTarget.Range(name, last..last, time..time)
        return history.log(log).eventFor(Fact.Void(period), time, name).copy(fact = Fact.Void(target))
    }

    /** A file of another study, which sometimes has already been brought, and sometimes has another one inside. */
    private fun bringIn(device: Device, day: Int, time: Long) {
        val inside = one(emptyList(), listOf("from-before"))
        val events = List(3) { n ->
            val item = items.getValue("one").random(random)
            val fact = Fact.Answer(item, "$item-1", 19_990, one(AnswerResult.CORRECT, AnswerResult.INCORRECT))
            Event(19_990 * DAY + n, fact, device = "stranger", origin = inside)
        }
        val file = readProgress(writeProgress(EventLog(LogHeader("another", "one"), events)))
        val brought = device.withWhole { device.history.importOf(file, "file", day, time, device.name) }
        device.save(brought.associate { it.course to it.events })
    }
}

/** Everything that is known of the items of a course, so that two calendars can be compared to the last digit. */
internal fun describe(
    calendar: ReviewCalendar,
    course: SmallCourse,
    withHistory: Boolean = true,
): String = buildString {
    fun add(vararg what: Any?) = what.joinTo(this, " ", postfix = "\n")

    // Each platform writes the decimals in its own way.
    fun bits(number: Double?) = number?.toRawBits()
    for (item in course.items.keys + "unknown") {
        val state = calendar.state(item)
        add(
            item, calendar.isExcluded(item), state?.due, state?.isAnswered, state?.isMastered, state?.isFailing,
            state?.isExcluded, state?.memorySpan, state?.level, state?.step, state?.lastDay, state?.firstSeen,
            state?.successes, state?.failures, bits(state?.memory?.stability), bits(state?.memory?.difficulty),
            bits(calendar.recallOn(20_300, item)),
        )
        if (withHistory) for (one in calendar.historyOf(item)) {
            add("-", one.event.fact.kind, one.event.order, one.effect, one.fingerprint)
        }
    }
    for (section in listOf("outer", "inner", null)) {
        add(section, bits(calendar.personalFactorOf(section)), bits(calendar.targetRetentionOf(section)))
    }
}
