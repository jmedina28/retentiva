/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/. */

package retentiva.progress

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import retentiva.progress.AnswerResult.CORRECT
import retentiva.progress.VoidTarget.OneEvent
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds
import kotlin.time.measureTimedValue

class HistoryTest {
    private fun answer(time: Long, item: String = "p", device: String? = "a", order: Long = time, day: Int = 1) =
        Event(time, Fact.Answer(item, "$item-1", day, AnswerResult.CORRECT), order, device)

    private fun void(time: Long, target: VoidTarget, device: String? = "a", order: Long = time) =
        Event(time, Fact.Void(target), order, device)

    private fun undo(time: Long, event: Event) = void(time, VoidTarget.OneEvent(event.reference))
    private fun historyOf(vararg events: Event) = History("s").apply { add("c", events.toList()) }
    private val History.valid get() = log("c").valid

    private fun read(line: String) = readEvent(line).run { event ?: error("$problem: $line") }

    /** Each case says which of its events count, by their place in the list. */
    @Test
    fun theEventsThatCountAreThoseOfTheCases() = runCases("history.json") { case ->
        fun events(field: String) = (case[field] as? JsonArray).orEmpty().map { read(it.toString()) }
        val course = events("course")
        val expected = (case.getValue("counts") as JsonArray).map { course[(it as JsonPrimitive).content.toInt()] }
        // Whatever arrives first, and however many times.
        val histories = listOf(
            History("s").apply { add(null, events("study")); add("c", course) },
            History("s").apply { add("c", course); add(null, events("study")); add("c", course) },
            History("s").apply { for (event in course.reversed()) add("c", listOf(event)); add(null, events("study")) },
        )
        // Any of its copies is the event.
        fun withoutOrigin(events: List<Event>) = events.map { it.copy(origin = emptyList()) }
        for (history in histories) {
            assertEquals(withoutOrigin(expected), withoutOrigin(history.valid.filter { it.fact !is Fact.Void }))
        }
        assertEquals(case["needsUpdate"] != null, histories.first().log("c").needsUpdate)
    }

    /** With one of them, no backup could be written again. */
    @Test
    fun aNameThatNoBackupCanHaveIsRefused() {
        val history = History("s")
        for (name in listOf("", HALF_A_CHARACTER, buildString { append("c").append(Char(0xDD50)) })) {
            assertFailsWith<IllegalArgumentException> { History(name) }
            assertFailsWith<IllegalArgumentException> { history.log(name) }
            assertFailsWith<IllegalArgumentException> { history.add(name, listOf(answer(1))) }
        }
        // A space is a name, and a course of which nothing is known yet can be read.
        assertEquals(0, history.log(" ").size)
        history.add(" ", listOf(answer(1)))
        history.add(null, emptyList())
        assertEquals(0, history.log(null).size)
        assertEquals(listOf(" "), history.courseNames)
        assertEquals(2, readProgress(writeProgress(history.logs())).logs.size)
    }

    /** In a section they would be saved without any effect, and the learner would believe that they have one. */
    @Test
    fun onlySomeSettingsAreOfASection() {
        val history = History("s")
        val day = JsonPrimitive(20_000)
        val order = JsonArray(listOf(JsonPrimitive("a")))
        fun record(name: String, value: JsonElement, section: String?) {
            val log = if (name in listOf("dailyMinutes", "limitNewMaterial")) history.whole else history.log("c")
            log.eventFor(Fact.Setting(name, value, section), 1000, "d")
        }
        val ofTheWhole = listOf(
            "dailyMinutes" to JsonPrimitive(20), "limitNewMaterial" to JsonPrimitive(false), "examDate" to day,
            "leastPriority" to JsonPrimitive(2), "sectionOrder" to order, "planChanges" to JsonObject(emptyMap()),
        )
        for ((name, value) in ofTheWhole) {
            record(name, value, null)
            assertFailsWith<IllegalArgumentException>(name) { record(name, value, "a") }
        }
        val ofAny = listOf(
            "targetRetention" to JsonPrimitive(0.9), "targetAfterCatchingUp" to JsonPrimitive(0.9),
            "studied" to JsonPrimitive(false),
        )
        for ((name, value) in ofAny) for (section in listOf(null, "a")) record(name, value, section)
    }

    /** The rules of the document written in the shortest way, however slow it is. */
    private fun countingBySimpleRules(course: List<Event>, study: List<Event>): List<String> {
        val undone = mutableListOf<Entry>()
        validVoids(study, undone, isOfTheStudy = true)
        val voids = validVoids(course, undone, isOfTheStudy = false)
        val counting = grouped(course).filter { copies ->
            val event = copies.first()
            when (event.event.fact) {
                is Fact.Unknown -> false
                is Fact.Void -> voids.any { it.text == event.text }
                else -> copies.any { !isImportUndone(it, undone, null) } && voids.none { names(it, event) }
            }
        }.map { it.first() }
        val converted = counting.filter { one ->
            // Several baselines have a rule of their own, and two resets of the same moment can be of different items.
            val isOnItsOwn = one.event.device != null || one.event.fact is Fact.Baseline || one.event.fact is Fact.Reset
            isOnItsOwn || counting.none {
                val (its, name) = listOf(it, one).map { entry -> entry.event.reference.withoutChecksum }
                its == name && ByPlace.compare(it, one) > 0
            }
        }
        return converted.filter { one ->
            val fact = one.event.fact as? Fact.Amendment
            val checksum = fact?.answer?.takeIf { it.device == null }?.checksum
            val named = converted.map { it.event }
                .filter { (it.fact as? Fact.Answer)?.item == fact?.item && fact?.answer?.isOf(it) == true }
            checksum == null || named.isEmpty() || checksumOf(named.single()) == checksum
        }.map { it.text }
    }

    private val EventReference.withoutChecksum get() = copy(subject = JsonObject(subject - "checksum"))

    /** Of answers that only have an exercise, a response and a result. */
    private fun checksumOf(answer: Event) = with(answer.fact as Fact.Answer) {
        val said = """"response":$response,"result":"${result.written}""""
        Checksum().apply { addLine("""{"exercise":"$exercise",$said}""") }.toString()
    }

    private fun grouped(events: List<Event>) =
        events.distinct().map(::Entry).groupBy { it.text }.values.map { copies ->
            copies.filter { it.event.origin.isEmpty() }.ifEmpty { copies }
        }.sortedWith { one, other -> ByPlace.compare(one.first(), other.first()) }

    private fun isImportUndone(copy: Entry, undone: List<Entry>, by: Entry?) = undone.any { void ->
        val id = ((void.event.fact as Fact.Void).target as VoidTarget.WholeImport).id
        id in copy.event.origin && (by == null || ByPlace.compare(void, by) > 0)
    }

    private fun names(void: Entry, event: Entry): Boolean = when (val target = (void.event.fact as Fact.Void).target) {
        is VoidTarget.OneEvent -> target.event == event.event.reference ||
            target.event == event.event.reference.withoutChecksum
        is VoidTarget.Range -> target.device == event.event.device && event.event.order in target.order &&
            event.event.time in target.time && ByOwnOrder.compare(void, event) > 0
        is VoidTarget.WholeImport -> false
    }

    private fun validVoids(events: List<Event>, undone: MutableList<Entry>, isOfTheStudy: Boolean): List<Entry> {
        val valid = mutableListOf<Entry>()
        for (copies in grouped(events).filter { it.first().event.fact is Fact.Void }.reversed()) {
            val void = copies.first()
            if (valid.any { names(it, void) } || copies.all { isImportUndone(it, undone, void) }) continue
            valid += void
            if (isOfTheStudy && (void.event.fact as Fact.Void).target is VoidTarget.WholeImport) undone += void
        }
        return valid
    }

    /** Histories with few times, items and devices, so that nearly everything coincides. */
    private inner class Few(seed: Int) {
        private val random = Random(seed)
        private fun <T> one(vararg from: T) = from.random(random)
        private fun time() = random.nextLong(40)

        fun event(known: List<Event>, isOfTheStudy: Boolean): Event {
            val time = time()
            val order = if (random.nextInt(4) == 0) time() else time
            val device = one("a", "b", null)
            val origin = if (random.nextInt(3) > 0) emptyList() else one(listOf("x"), listOf("y"), listOf("x", "y"))
            val fact = when (random.nextInt(if (known.isEmpty()) 6 else 15)) {
                0, 1 -> Fact.Answer(
                    one("p", "q"), "e", one(1, 2), one(AnswerResult.CORRECT, AnswerResult.INCORRECT),
                    response = JsonPrimitive(one(1, 2)),
                )
                2 -> Fact.Baseline(one("p", "q"), 1, time(), 2)
                3 -> Fact.Setting.targetRetention(one(0.8, 0.9), one("s", null))
                4 -> Fact.Unknown("badge", JsonObject(mapOf("item" to JsonPrimitive(one("p", "q")))))
                5 -> Fact.Reset(listOf(one("p", "q")), one("s", null))
                6, 7 -> Fact.Void(VoidTarget.OneEvent(known.random(random).reference.let {
                    if (random.nextInt(3) > 0) it else it.withoutChecksum
                }))
                8, 9 -> {
                    val (first, last) = listOf(time(), time()).sorted()
                    val (from, to) = listOf(time(), time()).sorted()
                    Fact.Void(VoidTarget.Range(one("a", "b", null), first..last, from..to))
                }
                10 -> if (isOfTheStudy) Fact.Void(VoidTarget.WholeImport(one("x", "y"))) else Fact.Withdrawal("e")
                11, 12 -> {
                    val named = known.random(random)
                    val item = (named.fact as? Fact.Answer)?.item ?: return known.random(random).copy(origin = origin)
                    val checksum = one(checksumOf(named), checksumOf(named), null, "00000000")
                    val reference = AnswerReference(named.time, named.order, named.device, checksum)
                    Fact.Amendment(item, reference, AnswerResult.CORRECT)
                }
                else -> return known.random(random).copy(origin = origin)
            }
            return Event(time, fact, order, device, origin = origin)
        }

        fun events(count: Int, isOfTheStudy: Boolean) = buildList {
            repeat(random.nextInt(count) + 1) { add(event(this, isOfTheStudy)) }
        }

        fun <T> shuffled(list: List<T>) = list.shuffled(random)
        fun parts(list: List<Event>) = list.chunked(1 + random.nextInt(list.size))
    }

    @Test
    fun undoingAndMergingFollowTheRules() {
        repeat(4000) { seed ->
            val few = Few(seed)
            val course = few.events(if (seed % 10 == 0) 60 else 14, isOfTheStudy = false)
            val study = few.events(6, isOfTheStudy = true)
            val expected = countingBySimpleRules(course, study)
            val whole = History("s").apply { add(null, study); add("c", course) }
            assertEquals(expected, whole.valid.map { Entry(it).text }, "All at once, with seed $seed")
            // In any order, in parts, with some events more than once, and little by little.
            val other = History("s")
            val pieces = few.parts(few.shuffled(course + course.take(3))).map { "c" to it } +
                few.parts(few.shuffled(study)).map { null to it }
            val changes = few.shuffled(pieces).map { (log, events) -> other.add(log, events).of("c") }
            assertEquals(whole.valid, other.valid, "In parts, with seed $seed")
            assertContentEquals(whole.log("c").events, other.log("c").events, "With seed $seed")
            // What each step says that has changed adds up to what counts at the end.
            val told = mutableListOf<Event>()
            for (change in changes) {
                told += change.started
                for (event in change.stopped) assertTrue(told.removeAll { Entry(it).text == Entry(event).text })
            }
            assertEquals(whole.valid.map { Entry(it).text }.sorted(), told.map { Entry(it).text }.sorted())
            assertEquals(0, other.add("c", course).added)
        }
    }

    @Test
    fun nothingIsLostWhenMerging() {
        repeat(300) { seed ->
            val few = Few(seed)
            val course = few.events(30, isOfTheStudy = false)
            val texts = History("s").apply { add("c", course) }.log("c").events.map { Entry(it).text }.toSet()
            assertEquals(course.map { Entry(it).text }.toSet(), texts)
        }
    }

    @Test
    fun aNewEventGoesAfterWhatIsKnownOfTheSameThing() {
        val history = historyOf(answer(1000), answer(5000, "q"))
        fun next(fact: Fact, time: Long) = history.log("c").eventFor(fact, time, "a", DeviceType.PHONE)
        val slow = next(Fact.Answer("p", "p-1", 1, AnswerResult.CORRECT), 10)
        assertEquals(listOf(10L, 1001L), listOf(slow.time, slow.order))
        assertEquals("phone", slow.deviceType)
        // What is about another item does not push it.
        assertEquals(2000, next(Fact.Answer("p", "p-1", 1, AnswerResult.CORRECT), 2000).order)
        // Neither does what was undone.
        history.add("c", listOf(undo(6000, answer(1000))))
        assertEquals(10, next(Fact.Introduction("p", 1), 10).order)
        assertEquals(6001, next(Fact.Void(VoidTarget.OneEvent(undo(6000, answer(1000)).reference)), 10).order)
        // A baseline counts with what it reflects, and what is not understood too.
        history.add("c", listOf(Event(1, Fact.Baseline("p", 1, 7000, 2, practiceThrough = 7100), device = null)))
        assertEquals(7101, next(Fact.Exclusion("p", true), 10).order)
        history.add("c", listOf(read("""{"kind":"badge","time":8000,"device":"b","item":"p"}""")))
        assertEquals(8001, next(Fact.Advance("p", 3), 10).order)
        assertEquals(9000, next(Fact.Advance("p", 3), 9000).order)
    }

    @Test
    fun anAnswerSaysWhatItsDeviceKnew() {
        val history = historyOf()
        fun save(fact: Fact, time: Long) =
            history.log("c").eventFor(fact, time, "a").also { history.add("c", listOf(it)) }
        val answer = Fact.Answer("p", "p-1", 1, AnswerResult.CORRECT)
        val first = save(answer, 10).fact as Fact.Answer
        assertEquals(listOf(0L, null), listOf(first.knownTargetChange, first.knownReset))
        save(Fact.Setting.targetRetention(0.8, "far away"), 2000)
        // With the clock right again, the next change goes after it all the same.
        assertEquals(2001, save(Fact.Setting.targetRetention(0.9), 20).order)
        val reset = save(Fact.Reset(listOf("p", "q")), 30)
        assertNull((reset.fact as Fact.Reset).knownReset)
        // The reset does not push it, only the answer before.
        val second = save(answer, 5)
        assertEquals(11, second.order)
        assertEquals(listOf(2001L, 30L), (second.fact as Fact.Answer).run { listOf(knownTargetChange, knownReset) })
        val again = save(Fact.Reset(listOf("q", "r")), 5)
        assertEquals(31, again.order)
        assertEquals(30, (again.fact as Fact.Reset).knownReset)
        // What never counts decides nothing.
        assertNull((save(answer.copy(isRepeat = true), 50).fact as Fact.Answer).knownTargetChange)
        assertNull((save(answer.copy(counts = false), 60).fact as Fact.Answer).knownTargetChange)
    }

    @Test
    fun aDeviceNeverGivesTheSameOrderTwice() {
        val history = historyOf()
        val orders = List(20) { n ->
            val event = history.log("c").eventFor(Fact.Introduction("item $n", 1), 1000, "a")
            history.add("c", listOf(event))
            event.order
        }
        assertEquals((1000L..1019L).toList(), orders)
        assertEquals(1000, history.log("c").eventFor(Fact.Introduction("p", 1), 1000, "b").order)
    }

    /** In a mock exam, all the answers can be prepared at the end. Undoing one must not undo another. */
    @Test
    fun anOrderIsNotGivenAgainAlthoughItsEventWasNotAdded() {
        val history = historyOf(answer(500))
        val prepared = List(3) { history.log("c").eventFor(Fact.Answer("p", "p-$it", 1, CORRECT), 1000, "a") }
        assertEquals(listOf(1000L, 1001L, 1002L), prepared.map { it.order })
        assertEquals(1000, history.log("c").eventFor(Fact.Exclusion("p", true), 1000, "b").order)
        // Each log has its own.
        assertEquals(1000, history.log("d").eventFor(Fact.Exclusion("p", true), 1000, "a").order)
        history.add("c", prepared)
        history.add("c", listOf(history.log("c").eventFor(Fact.Void(OneEvent(prepared[1].reference)), 2000, "a")))
        assertEquals(listOf("p-1", "p-0", "p-2"), history.valid.mapNotNull { (it.fact as? Fact.Answer)?.exercise })
    }

    /** It would be saved, and the learner would believe that something was undone. */
    @Test
    fun onlyWhatIsInALogCanBeUndoneOrAmendedThere() {
        val here = answer(500)
        val baseline = Event(9, Fact.Baseline("q", 1, 700, 2))
        val unknown = read("""{"kind":"speech","time":5,"device":"a","speed":1.50}""")
        val history = historyOf(here, baseline, unknown)
        val minutes = Event(600, Fact.Setting.dailyMinutes(List(7) { 30 }), device = "a")
        history.add(null, listOf(minutes))
        fun undo(event: Event, course: String?) =
            history.log(course).eventFor(Fact.Void(OneEvent(event.reference)), 1000, "a")
        for (event in listOf(here, baseline, unknown)) undo(event, "c")
        undo(minutes, null)
        val elsewhere = listOf(here to null, here to "d", minutes to "c", answer(501) to "c", answer(500, "q") to "c")
        for ((event, course) in elsewhere) {
            assertFailsWith<IllegalArgumentException>("$event in $course") { undo(event, course) }
        }
        fun amend(event: Event, item: String) = history.log("c").eventFor(
            Fact.Amendment(item, AnswerReference(event.time, event.order, event.device), CORRECT), 1000, "a",
        )
        amend(here, "p")
        val message = assertFailsWith<IllegalArgumentException> { amend(here, "q") }.message!!
        assertTrue("another item" in message, message)
        for (event in listOf(answer(501), answer(500, device = "b"), answer(500, order = 7), unknown)) {
            val why = assertFailsWith<IllegalArgumentException>("$event") { amend(event, "p") }.message!!
            assertTrue("not in this log" in why, why)
        }
    }

    /** Another answer could be there later. The one that counts now is the one that the learner saw. */
    @Test
    fun anAmendmentSaysWhatAnAnswerWithoutADeviceSaid() {
        fun brought(response: Int, import: String) = answer(500, device = null).run {
            copy(fact = (fact as Fact.Answer).copy(response = JsonPrimitive(response)), origin = listOf(import))
        }
        val history = historyOf(brought(1, "x"), brought(2, "y"), answer(500))
        fun recorded(device: String?): AnswerReference {
            val amendment = Fact.Amendment("p", AnswerReference(500, device = device, checksum = "old"), CORRECT)
            return (history.log("c").eventFor(amendment, 1000, "a").fact as Fact.Amendment).answer
        }
        assertEquals(AnswerReference(500, checksum = checksumOf(brought(2, "y"))), recorded(null))
        assertEquals(AnswerReference(500, device = "a"), recorded("a"), "That one has a name of its own")
        history.add(null, listOf(void(600, VoidTarget.WholeImport("y"))))
        assertEquals(checksumOf(brought(1, "x")), recorded(null).checksum)
        history.add(null, listOf(void(601, VoidTarget.WholeImport("x"))))
        assertEquals(checksumOf(brought(2, "y")), recorded(null).checksum, "With none that counts, the last one")
    }

    @Test
    fun anAmendmentOfAnotherAnswerDoesNotCountWhenItArrivesAloneEither() {
        val there = answer(500, device = null)
        val history = historyOf(there)
        fun amendment(time: Long, checksum: String?) =
            Event(time, Fact.Amendment("p", AnswerReference(500, checksum = checksum), CORRECT), device = "a")
        val (other, own) = listOf(amendment(700, "00000000"), amendment(701, there.checksum))
        for (one in listOf(other, own)) history.add("c", listOf(one))
        assertEquals(listOf(there, own), history.log("c").valid)
    }

    /** It is the same with what is undone, whoever names it: what counts is what the learner saw. */
    @Test
    fun aVoidSaysWhatAnAnswerWithoutADeviceSaid() {
        fun brought(milliseconds: Long, import: String): Event {
            val fact = Fact.PriorAnswer("p", 1, CORRECT, milliseconds = milliseconds, predictedRecall = 0.9)
            return Event(500, fact, origin = listOf(import))
        }
        val history = historyOf(brought(1, "x"), brought(2, "y"), answer(500))
        fun recorded(named: EventReference): EventReference {
            val void = history.log("c").eventFor(Fact.Void(OneEvent(named)), 1000, "a").fact as Fact.Void
            return (void.target as OneEvent).event
        }
        val (one, other) = listOf(brought(1, "x"), brought(2, "y")).map { it.reference }
        assertNotEquals(one, other)
        assertEquals(other, recorded(other.withoutChecksum))
        assertEquals(other, recorded(other))
        // The one that does not count, because only the last conversion does.
        assertFailsWith<IllegalArgumentException> { recorded(one) }
        assertEquals(answer(500).reference, answer(500).reference.withoutChecksum, "That one has a name of its own")
        // What the model expected can change in another version of the conversion.
        val expected = (brought(1, "x").fact as Fact.PriorAnswer).copy(predictedRecall = 0.5, day = 2)
        assertEquals(one, brought(1, "x").copy(fact = expected).reference)
    }

    /** The clock of the device that undoes it can be slow. */
    @Test
    fun undoingAnImportGoesAfterTheImport() {
        val history = History("s")
        history.add(null, listOf(Event(900, Fact.Import("i", 1), device = "a")))
        history.add("c", listOf(answer(500).copy(origin = listOf("i"))))
        assertEquals(901, history.undoImport("i", 600, "b").order)
        history.add("c", listOf(answer(950).copy(origin = listOf("i"))))
        assertEquals(951, history.undoImport("i", 600, "b").order, "And after everything that it brought")
        history.add(null, listOf(Event(970, Fact.Setting.dailyMinutes(List(7) { 30 }), origin = listOf("i"))))
        assertEquals(971, history.undoImport("i", 600, "b").order, "In any log")
    }

    /** A double click would save two voids, and undoing one of them would not bring it back. */
    @Test
    fun whatIsAlreadyUndoneIsNotUndoneTwice() {
        val here = answer(500)
        val unknown = read("""{"kind":"speech","time":5,"device":"a"}""")
        val brought = answer(600).copy(origin = listOf("i"))
        val history = historyOf(here, unknown, brought)
        fun undo(event: Event) = history.log("c").eventFor(Fact.Void(OneEvent(event.reference)), 1000, "a")
        fun record(event: Event) = event.also { history.add("c", listOf(it)) }
        for (event in listOf(here, unknown)) {
            val first = record(undo(event))
            val message = assertFailsWith<IllegalArgumentException> { undo(event) }.message
            assertEquals("It is already undone. To bring it back, undo what undid it", message)
            // An undo that was undone does not count, and then it can be done again. That one, only once too.
            val back = record(undo(first))
            assertFailsWith<IllegalArgumentException> { undo(first) }
            record(undo(event))
            assertFailsWith<IllegalArgumentException> { undo(event) }
            record(undo(back))
        }
        // Two devices can undo the same thing: what another one sends is kept.
        val twice = Event(2000, Fact.Void(OneEvent(here.reference)), device = "b")
        assertEquals(1, history.add("c", listOf(twice)).added)
        // A period is not looked at.
        val period = Fact.Void(VoidTarget.Range(here.device, here.order..here.order, here.time..here.time))
        history.log("c").eventFor(period, 1000, "a")
        // With the import that brought it, too.
        history.add(null, listOf(Event(3000, Fact.Void(VoidTarget.WholeImport("i")), device = "a")))
        assertFailsWith<IllegalArgumentException> { undo(brought) }
    }

    /** What an import brought is undone with it, and not with the event that says so. */
    @Test
    fun onlyAnImportThatIsHereCanBeUndone() {
        val history = historyOf(answer(1))
        val empty = fileOf("other", "c" to emptyList())
        val import = history.importOf(empty, null, 1, 50, "a").first().events.single()
        val id = (import.fact as Fact.Import).id
        assertFailsWith<IllegalArgumentException>("It has not been added") { history.undoImport(id, 60, "a") }
        history.add(null, listOf(import))
        assertEquals(60, history.undoImport(id, 60, "a").order)
        assertFailsWith<IllegalArgumentException> { history.undoImport("another", 60, "a") }
        val alone = Fact.Void(OneEvent(import.reference))
        val message = assertFailsWith<IllegalArgumentException> { history.whole.eventFor(alone, 60, "a") }.message!!
        assertTrue("undoImport" in message, message)
    }

    /** A day in seconds, or counted from another date, would spoil every date that comes after. */
    @Test
    fun theStudyDayHasToBeThatOfTheTime() {
        val history = History("s")
        val facts = listOf<Pair<String?, (Int) -> Fact>>(
            "c" to { Fact.Answer("p", "p-1", it, CORRECT) }, "c" to { Fact.Introduction("p", it) },
            "c" to { Fact.Reading("r", it) }, "c" to { Fact.Activity("listening", it) },
        )
        // Just before midnight in UTC, so that a day of 24 hours more is two days later.
        val time = 101 * MILLISECONDS_OF_A_DAY - 1
        for ((course, fact) in facts) {
            for (day in 98..102) history.log(course).eventFor(fact(day), time, "a")
            for (day in listOf(97, 103, Int.MIN_VALUE + 1, 0)) {
                assertFailsWith<IllegalArgumentException>("$day") { history.log(course).eventFor(fact(day), time, "a") }
            }
        }
        val file = fileOf("other", "c" to listOf(answer(1)))
        history.importOf(file, null, 102, time, "a")
        assertFailsWith<IllegalArgumentException> { history.importOf(file, null, 103, time, "a") }
        // Before 1970 too.
        history.log("c").eventFor(Fact.Reading("r", -3), -1, "a")
        assertFailsWith<IllegalArgumentException> { history.log("c").eventFor(Fact.Reading("r", -4), -1, "a") }
        // What tells the past can be of any day.
        history.log("c").eventFor(Fact.Baseline("p", 5, 5, 9), time, "a")
        history.log("c").eventFor(Fact.PriorAnswer("p", 5, CORRECT), time, "a")
    }

    @Test
    fun whatIsNewNeverFallsInsideAPeriodThatWasUndone() {
        fun range(orders: LongRange, times: LongRange) = VoidTarget.Range("a", orders, times)
        val period = void(3000, range(1000L..2000L, 1000L..2000L))
        val nested = void(3000, range(1500L..2500L, 0L..9000L), order = 3001)
        val history = historyOf(period, nested)
        fun orderAt(time: Long, device: String = "a") =
            history.log("c").eventFor(Fact.Introduction("p", 1), time, device).order
        assertEquals(2501, orderAt(1200))
        assertEquals(1200, orderAt(1200, "b"))
        // The one that has just been given is not given again.
        assertEquals(2502, orderAt(1200))
        assertEquals(900, orderAt(900))
        // Not even if the undoing was undone: it could be done again.
        history.add("c", listOf(undo(4000, period), undo(4001, nested)))
        assertEquals(2503, orderAt(1200))
    }

    @Test
    fun theOrderNeverGoesAboveTheLargest() {
        val largest = 9_007_199_254_740_991
        val history = historyOf(answer(5, order = largest))
        repeat(2) { n ->
            val event = history.log("c").eventFor(Fact.Introduction("p", 1), 10L + n, "a")
            assertEquals(largest, event.order)
            history.add("c", listOf(event))
        }
        assertEquals(listOf(5L, 10L, 11L), history.valid.map { it.time })
    }

    /** What a baseline says it reflects are orders too: up to one that no clock gives, no answer would count. */
    @Test
    fun aBaselineThatReflectsWhatNoClockCanGiveIsNotBroughtIn() {
        val latest = 8_640_000_000_000_000
        fun baseline(through: Long, practiceThrough: Long? = null) =
            Event(1, Fact.Baseline("p", 1, through, 2, practiceThrough = practiceThrough), device = null)
        fun bring(event: Event) = History("s").importOf(fileOf("other", "c" to listOf(event)), null, 1, 50, "a")
        bring(baseline(latest, latest))
        for (event in listOf(baseline(latest + 1, practiceThrough = 5), baseline(5, latest + 1))) {
            assertFailsWith<IllegalArgumentException>("${event.fact}") { bring(event) }
            // A file of the same study is added whatever it has.
            val history = History("s")
            history.add(fileOf("s", "c" to listOf(event)))
            assertEquals(1, history.valid.size)
        }
    }

    /** What is given to the app is what will be read, so that everybody computes with the same number. */
    @Test
    fun aNewEventIsAsItWillBeRead() {
        val history = historyOf()
        val fact = Fact.PriorAnswer("p", 1, AnswerResult.CORRECT, predictedRecall = 1.0 / 3)
        assertEquals(0.333333, (history.log("c").eventFor(fact, 1, "a").fact as Fact.PriorAnswer).predictedRecall)
        assertFailsWith<IllegalArgumentException> { history.log("c").eventFor(Fact.Withdrawal(""), 1, "a") }
        val import = Fact.Void(VoidTarget.WholeImport("x"))
        assertFailsWith<IllegalArgumentException> { history.log("c").eventFor(import, 1, "a") }
    }

    private fun fileOf(study: String, vararg logs: Pair<String?, List<Event>>) =
        readProgress(writeProgress(logs.map { (course, events) -> EventLog(LogHeader(study, course), events) }))

    @Test
    fun aFileOfAnotherStudyIsBroughtInAndTakenOut() {
        val history = historyOf(answer(1))
        val before = history.valid
        val file = fileOf("other", "c" to listOf(answer(100), answer(200, "q")), "d" to listOf(answer(300)))
        assertFailsWith<IllegalArgumentException> { history.add(file) }
        val brought = history.importOf(file, "old.jsonl", day = 1, time = 50, device = "a")
        for ((course, events) in brought) history.add(course, events)
        val import = history.whole.valid.single().fact as Fact.Import
        assertEquals(listOf("other", "old.jsonl"), listOf(import.study, import.name))
        assertEquals(mapOf("answer" to 3), import.events)
        assertEquals(3, history.valid.size)
        assertEquals(1, history.log("d").valid.size)
        // The same file again is another import, and each event counts once.
        val again = history.importOf(file, "old.jsonl", day = 1, time = 50, device = "a")
        assertNotEquals(brought.first().events.single(), again.first().events.single())
        for ((course, events) in again) history.add(course, events)
        assertEquals(3, history.valid.size)
        val undone = history.undoImport(import.id, 60, "a")
        assertEquals(301, undone.order)
        history.add(null, listOf(undone))
        assertEquals(3, history.valid.size)
        val other = (again.first().events.single().fact as Fact.Import).id
        val message = assertFailsWith<IllegalArgumentException> { history.undoImport(import.id, 70, "a") }.message
        assertEquals("It is already undone. To bring it back, undo what undid it", message)
        // Unless the undo was undone in turn.
        val back = history.whole.eventFor(Fact.Void(OneEvent(undone.reference)), 65, "a")
        history.add(null, listOf(back))
        history.undoImport(import.id, 70, "a")
        history.add(null, listOf(history.whole.eventFor(Fact.Void(OneEvent(back.reference)), 68, "a")))
        val change = history.add(null, listOf(history.undoImport(other, 70, "a")))
        assertEquals(before, history.valid)
        assertEquals(2, change.of("c").stopped.size)
        // What arrives later from that import is undone too, also in a course that nobody knew.
        history.add("e", listOf(answer(400).copy(origin = listOf(other))))
        assertEquals(emptyList(), history.log("e").valid)
        assertEquals(listOf("c", "d", "e"), history.courseNames)
        // And all of it can be saved and read again.
        val copy = History("s").apply { add(readProgress(writeProgress(history.logs()))) }
        assertEquals(history.valid, copy.valid)
        assertEquals(history.log("d").events, copy.log("d").events)
        assertEquals(emptyList(), copy.log("e").valid)
    }

    private fun soon(what: String, test: () -> Unit) {
        val time = measureTimedValue(test).duration
        println("$what: ${time.inWholeMilliseconds} ms")
        assertTrue(time < 10.seconds, "$what took $time")
    }

    /** Histories made to take forever. */
    @Test
    fun aHostileHistoryDoesNotStopTheProgram() {
        val count = 20_000L
        soon("Periods inside periods") {
            val ranges = List(count.toInt()) { VoidTarget.Range("a", it.toLong()..count * 3, it.toLong()..count * 3) }
            val events = ranges.mapIndexed { n, range -> void(count * 3 + n, range) }
            val undone = List(count.toInt()) { answer(count + it, "item $it") }
            val history = historyOf(*(events + undone).toTypedArray())
            assertEquals(emptyList(), history.valid.filter { it.fact is Fact.Answer })
        }
        soon("Periods one after another") {
            val ranges = List(count.toInt()) { n ->
                void(count * 9 + n, VoidTarget.Range("a", n * 2L..n * 2L, 0L..count * 9))
            }
            val history = historyOf(*ranges.toTypedArray(), *Array(count.toInt()) { answer(it.toLong(), "item $it") })
            assertEquals(count / 2, history.valid.count { it.fact is Fact.Answer }.toLong())
            assertEquals(1, history.log("c").eventFor(Fact.Introduction("z", 1), 0, "a").order % 2)
        }
        soon("Everything at the same time") {
            val events = Array(count.toInt()) { answer(1, "item $it", day = it) }
            val history = historyOf(*events)
            assertEquals(count, history.valid.size.toLong())
            assertEquals(count + 1, history.log("c").apply {
                for (n in 1..count) if (n % 100 == 0L) eventFor(Fact.Introduction("z", 1), 1, "a")
            }.size + 1L)
        }
        soon("Everything undone one by one") {
            val answers = List(count.toInt()) { answer(1, "item $it", device = null) }
            val history = historyOf(*answers.toTypedArray(), *Array(answers.size) { undo(2, answers[it]) })
            assertEquals(emptyList(), history.valid.filter { it.fact is Fact.Answer })
        }
        soon("Names stored in the same place") {
            val names = List(count.toInt()) { n ->
                n.toString(2).padStart(15, '0').map { if (it == '0') "Aa" else "BB" }.joinToString("")
            }
            assertEquals(1, names.map { it.hashCode() }.toSet().size)
            val history = historyOf(*Array(names.size) { answer(it.toLong(), names[it]) })
            assertEquals(8, history.log("c").eventFor(Fact.Introduction(names[7], 1), 0, "b").order)
            // The same when a file is looked at, with names of items, of kinds and of courses.
            val kinds = names.mapIndexed { n, name -> Event(n.toLong(), Fact.Unknown(name, NO_FIELDS)) }
            val inCourses = names.mapIndexed { n, name -> EventLog(LogHeader("s", name), listOf(answer(n.toLong()))) }
            val logs = listOf(EventLog(LogHeader("s", "c"), history.log("c").events + kinds)) + inCourses
            val file = readProgress(writeProgress(logs))
            assertEquals(count * 3, History("s").missingFrom(file).sumOf { it.events.size }.toLong())
            assertEquals(count * 3, History("s").contentsOf(file).logs.sumOf { it.newEvents }.toLong())
            assertEquals(0, countMissing(file, file))
            assertEquals(count * 3, History("s").add(file).added.toLong())
            assertEquals(count.toInt() + 2, History("t").importOf(file, null, 1, 1, "a").size)
        }
        soon("Copies of one event") {
            val copies = Array(count.toInt()) { answer(1).copy(origin = listOf("import $it")) }
            assertEquals(1, historyOf(*copies).valid.size)
        }
    }

    @Test
    fun aHistoryKnowsWhetherItNeedsAnUpdate() {
        val badge = read("""{"kind":"badge","time":1}""")
        assertTrue(historyOf(badge).log("c").needsUpdate)
        assertFalse(historyOf(badge.copy(isSkippable = true)).log("c").needsUpdate)
        assertEquals(listOf(badge), historyOf(badge).log("c").events)
        assertEquals(emptyList(), historyOf(badge).valid)
    }

    /** With the same place, everything else decides, so that every device puts them in the same order. */
    @Test
    fun whatSharesItsPlaceIsAlwaysInTheSameOrder() {
        val sorted = listOf(
            answer(5, device = null), Event(9, Fact.Baseline("p", 1, 5, 2), order = 3),
            answer(5), answer(5, item = "q"),
            Event(5, Fact.Introduction("a", 0), device = "a"),
            answer(6, order = 5), answer(5, device = "b"), answer(1, order = 6, device = null),
        )
        for (order in listOf(sorted, sorted.reversed(), sorted.drop(3) + sorted.take(3))) {
            assertEquals(sorted, historyOf(*order.toTypedArray()).valid)
        }
    }

    /** Two devices with the same identifier can give the same order to two answers. */
    @Test
    fun theTimeIsPartOfTheNameOfAnEvent() {
        val one = answer(5, order = 10)
        val other = answer(6, order = 10)
        // Another one with the time of the second is also undone.
        val third = answer(6, order = 12)
        val history = historyOf(one, other, third, undo(20, one), undo(21, third))
        assertEquals(listOf(other), history.valid.filter { it.fact is Fact.Answer })
    }

    /** What is new goes after everything that it is about, even if that was recorded with a clock that was ahead. */
    @Test
    fun whatIsNewGoesAfterWhatItIsAbout() {
        val history = historyOf(answer(500), answer(700, item = "q"), Event(600, Fact.Reset(listOf("r")), device = "a"))
        // Each time another device, because none gives the same order twice.
        var device = 0
        fun orderOf(fact: Fact) = history.log("c").eventFor(fact, 100, "b${device++}").order
        assertEquals(501, orderOf(Fact.Reset(listOf("p"))))
        assertEquals(701, orderOf(Fact.Reset(listOf("p", "q", "r"))))
        assertEquals(601, orderOf(Fact.Reset(listOf("p", "r"))))
        assertEquals(100, orderOf(Fact.Reset(listOf("s"))))
        assertEquals(801, orderOf(Fact.Void(VoidTarget.Range("a", 1L..800L, 1L..2L))))
        assertEquals(701, orderOf(Fact.Void(VoidTarget.OneEvent(answer(700, item = "q").reference))))
        assertEquals(501, orderOf(Fact.Introduction("p", 1)))
        assertEquals(100, orderOf(Fact.Introduction("r", 1)))
    }

    /** A file can bring what came in another one, and undoing any of the two removes it. */
    @Test
    fun whatCameInAnotherFileKeepsSayingSo() {
        val inside = answer(5).copy(origin = listOf("x"))
        val file = readProgress(writeProgress(EventLog(LogHeader("t", "c"), listOf(inside))))
        val history = History("s")
        val brought = history.importOf(file, "a.jsonl", 1, 50, "a")
        val (itself, inCourse) = brought
        val id = (itself.events.single().fact as Fact.Import).id
        assertEquals(listOf(null, "c"), brought.map { it.course })
        assertEquals(listOf("x", id), inCourse.events.single().origin)
        for (one in brought) history.add(one.course, one.events)
        for (import in listOf("x", id)) {
            val another = History("s").apply { for (one in brought) add(one.course, one.events) }
            another.add(null, listOf(another.undoImport(import, 60, "a")))
            assertEquals(emptyList(), another.valid)
        }
        assertEquals(1, history.valid.size)
    }

    /** Two files brought in at the same moment are two imports, even before adding any. */
    @Test
    fun eachImportHasItsOwnName() {
        val file = readProgress(writeProgress(EventLog(LogHeader("t", "c"), listOf(answer(5)))))
        val history = History("s")
        val names = List(3) { history.importOf(file, null, 1, 50, "a").first().events.single() }
            .map { (it.fact as Fact.Import).id }
        assertEquals(3, names.toSet().size, "$names")
    }

    /** Undoing an import has to be able to go after everything that it brought. */
    @Test
    fun anImportThatCouldNotBeUndoneIsNotBroughtIn() {
        fun bring(order: Long): History {
            val everything = VoidTarget.Range(null, -LARGEST_ORDER..LARGEST_ORDER, 0L..Whole.LATEST_TIME)
            val void = Event(9, Fact.Void(everything), order, device = "zz")
            val file = readProgress(writeProgress(EventLog(LogHeader("t", "c"), listOf(void))))
            val history = historyOf(answer(5, device = null))
            for (one in history.importOf(file, null, 1, 50, "a")) history.add(one.course, one.events)
            assertEquals(1, history.valid.size, "It undoes what was here")
            val id = (history.whole.events.single().fact as Fact.Import).id
            history.add(null, listOf(history.undoImport(id, 60, "a")))
            return history
        }
        assertEquals(listOf(answer(5, device = null)), bring(8_640_000_000_000_000).valid)
        assertFailsWith<IllegalArgumentException> { bring(8_640_000_000_000_001) }
    }

    /** A conversion can start over several items at the same moment, each one on its own. */
    @Test
    fun convertedResetsDoNotReplaceOneAnother() {
        val resets = listOf("p", "q").map { Event(5, Fact.Reset(listOf(it))) }
        assertEquals(2, historyOf(*resets.toTypedArray()).valid.size)
    }

    /** A change of a setting says which one it knew, for when it is undone. */
    @Test
    fun aSettingSaysWhichChangeItKnew() {
        val log = historyOf(Event(500, Fact.Setting.targetRetention(0.9, "s"), device = "a")).log("c")
        assertEquals(500, (log.eventFor(Fact.Setting.targetRetention(0.8), 9, "a").fact as Fact.Setting).knownChange)
        assertNull((log.eventFor(Fact.Setting("app.voice", null), 9, "a").fact as Fact.Setting).knownChange)
    }
}
