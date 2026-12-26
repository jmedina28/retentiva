/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/. */

package retentiva.progress

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** A history that is opened again without its events. What depends on its calendars is tested with them. */
class HistorySnapshotTest {
    private fun textOf(history: History) = SnapshotWriter().also(history::writeTo).finish()

    private fun open(text: String): History {
        val reader = SnapshotReader(text)
        check(reader.isWhole)
        return historyFrom("s", reader)
    }

    /** What is prepared to be saved can always be added, and what cannot be added is not prepared. */
    @Test
    fun nothingIsPreparedThatCannotBeAdded() {
        val known = answer(50)
        val quick = open(textOf(History("s").apply { add("c", listOf(known)) }))
        val log = quick.log("c")
        for (fact in listOf(
            Fact.Void(VoidTarget.OneEvent(known.reference)), Fact.Reset(listOf("p")), Fact.Withdrawal("e"),
            Fact.Amendment("p", AnswerReference(50, device = "a"), AnswerResult.EASY),
        )) assertFailsWith<WholeHistoryNeededException> { log.eventFor(fact, 100, "a") }
        assertEquals(1, quick.add("c", listOf(log.eventFor(Fact.Exclusion("p", true), 10, "a"))).added)
        val file = readProgress(writeProgress(EventLog(LogHeader("t", "c"), listOf(known))))
        assertFailsWith<WholeHistoryNeededException> { quick.importOf(file, null, 1, 100, "a") }
    }

    private fun answer(time: Long, item: String = "p", device: String? = "a", order: Long = time) =
        Event(time, Fact.Answer(item, "e", 1, AnswerResult.CORRECT, model = "m"), order, device)

    /** Events with little in common, in few times, so that they often touch the same things. */
    private class Few(seed: Int) {
        val random = Random(seed)
        fun <T> one(vararg from: T): T = from.random(random)

        fun fact(): Fact = when (random.nextInt(10)) {
            0, 1, 2 -> Fact.Answer(one("p", "q"), "e", 1, AnswerResult.CORRECT, model = one("m", null))
            3 -> Fact.Introduction(one("p", "q"), 1)
            4 -> Fact.Setting.targetRetention(one(0.8, 0.9), one("s", null))
            5 -> Fact.Reset(listOf(one("p", "q")))
            6 -> Fact.Reading(one("r", "t"), 1)
            7 -> Fact.Exclusion(one("p", "q"), true)
            8 -> Fact.Advance(one("p", "q"), 2)
            else -> Fact.Withdrawal("e")
        }

        fun event(known: List<Event>): Event {
            val time = random.nextLong(60)
            val fact = when (random.nextInt(if (known.isEmpty()) 10 else 16)) {
                in 0..8 -> fact()
                9 -> one(
                    Fact.PriorAnswer(one("p", "q"), 1, AnswerResult.CORRECT), Fact.Baseline(one("p", "q"), 1, 20, 2),
                    Fact.Unknown("speech", JsonObject(mapOf("item" to JsonPrimitive("p")))),
                )
                in 10..12 -> Fact.Void(VoidTarget.OneEvent(known.random(random).reference))
                else -> {
                    val first = random.nextLong(60)
                    Fact.Void(VoidTarget.Range(one("a", "b"), first..first + 20, first..first + 20))
                }
            }
            val order = if (random.nextInt(4) == 0) random.nextLong(60) else time
            return Event(time, fact, order, one("a", "b", "a", null), origin = one(listOf(), listOf(), listOf("x")))
        }
    }

    private fun describe(log: LogHistory) = listOf(
        log.size, log.needsUpdate, log.models, log.latestTime, listOf("p", "q").map(log::latestReset),
        log.latestChange(Fact.Setting.TARGET_RETENTION),
        log.validEntries.filter { it.event.fact.isKeptWhole }.map { it.text },
        log.allEntries.filter { it.event.fact.isKeptWhole }.map { it.text },
    )

    /** What is asked gets the same answer as with everything, or that the whole history is needed. */
    @Test
    fun itDecidesTheSameAsTheWholeHistory() {
        var added = 0
        var refused = 0
        repeat(3000) { seed ->
            val few = Few(seed)
            var whole = History("s")
            val events = buildList { repeat(few.random.nextInt(12)) { add(few.event(this)) } }
            whole.add("c", events)
            var quick = open(textOf(whole))
            // What was prepared and not added is only known by the history that prepared it.
            fun openAgain() {
                quick = open(textOf(quick))
                whole = History("s").apply { add("c", whole.log("c").events) }
            }
            repeat(6) { step ->
                val what = "With seed $seed and step $step"
                assertEquals(describe(whole.log("c")), describe(quick.log("c")), what)
                val fact = few.fact()
                val time = few.random.nextLong(80)
                val next = whole.log("c").eventFor(fact, time, "a")
                val prepared = try {
                    quick.log("c").eventFor(fact, time, "a")
                } catch (_: WholeHistoryNeededException) {
                    // Nothing is prepared that could not be added.
                    assertFailsWith<WholeHistoryNeededException>(what) { quick.add("c", listOf(next)) }
                    openAgain()
                    null
                }
                if (prepared != null) assertEquals(next, prepared, what)
                val event = if (prepared == null || few.random.nextInt(3) == 0) few.event(events) else next
                val before = describe(quick.log("c"))
                val change = try {
                    quick.add("c", listOf(event))
                } catch (_: WholeHistoryNeededException) {
                    refused++
                    assertEquals(before, describe(quick.log("c")), what)
                    return@repeat
                }
                added++
                val expected = whole.add("c", listOf(event))
                assertEquals(expected.of("c").started, change.of("c").started, what)
                assertEquals(emptyList(), expected.of("c").stopped, what)
                if (few.random.nextBoolean()) openAgain()
            }
        }
        assertTrue(added > 5000 && refused > 1000, "$added were added and $refused were not")
    }

    @Test
    fun aDamagedSnapshotIsNoticed() {
        val text = textOf(History("s").apply { add("c", listOf(answer(5))) })
        assertTrue(SnapshotReader(text).isWhole)
        for (damaged in listOf("", text.drop(1), text.dropLast(1), text.replaceFirst("p", "q"), "\n")) {
            assertFalse(SnapshotReader(damaged).isWhole)
        }
    }

    /** The names are those of the learner's courses, and can have anything. */
    @Test
    fun strangeNamesAreKept() {
        for (name in listOf("a\tb", "a\nb", "a\\nb", "\\", "é🥐", " ")) {
            val history = History("s").apply {
                add(name, listOf(answer(5, item = name), Event(6, Fact.Reset(listOf(name)), device = name)))
            }
            val log = open(textOf(history)).log(name)
            assertEquals(6, log.latestReset(name))
            assertEquals(2, log.size)
            assertEquals(6, log.eventFor(Fact.Introduction(name, 1), 1, "a").order)
        }
    }

    /** What goes before something known, what an import brings, and what had already been undone. */
    @Test
    fun whatDoesNotGoAtTheEndIsNotTaken() {
        val undone = answer(90, item = "q")
        val quick = open(textOf(History("s").apply {
            add("c", listOf(answer(50), Event(60, Fact.Void(VoidTarget.OneEvent(undone.reference)), device = "a")))
        }))
        for (event in listOf(answer(49), answer(50, device = "b"), answer(70).copy(origin = listOf("x")), undone)) {
            assertFailsWith<WholeHistoryNeededException> { quick.add("c", listOf(event)) }
            assertFailsWith<WholeHistoryNeededException> { quick.add("c", listOf(answer(80), event)) }
        }
        assertEquals(1, quick.add("c", listOf(answer(49, item = "q"))).added)
        assertEquals(1, quick.add("c", listOf(answer(51), answer(49, item = "q"))).added, "One was already there")
    }

    /** An amendment can arrive before its answer, and then the snapshot has to remember it. */
    @Test
    fun anAmendmentThatWaitsForItsAnswerIsRemembered() {
        val waiting = Event(5, Fact.Amendment("p", AnswerReference(50, device = "b"), AnswerResult.EASY), device = "b")
        val quick = open(textOf(History("s").apply { add("c", listOf(waiting)) }))
        assertFailsWith<WholeHistoryNeededException> { quick.add("c", listOf(answer(50, device = "b"))) }
        assertEquals(1, quick.add("c", listOf(answer(51, device = "b"))).added)
    }

    /** A prior answer has the same time as the answer that it stands for, and that is how they are matched. */
    @Test
    fun aPriorAnswerIsRemembered() {
        val prior = Event(50, Fact.PriorAnswer("p", 1, AnswerResult.CORRECT))
        val quick = open(textOf(History("s").apply { add("c", listOf(prior)) }))
        assertFailsWith<WholeHistoryNeededException> { quick.add("c", listOf(answer(50))) }
        assertEquals(1, quick.add("c", listOf(answer(51))).added)
    }

    @Test
    fun itSaysWhenItDoesNotKnowAnOrder() {
        val history = History("s").apply { add("c", (0L until 1200).map { answer(1000 + it, item = "p$it") }) }
        val log = open(textOf(history)).log("c")
        assertEquals(2200, log.eventFor(Fact.Introduction("q", 1), 1300, "a").order)
        assertEquals(1200, log.eventFor(Fact.Introduction("q", 1), 1200, "b").order)
        assertFailsWith<WholeHistoryNeededException> { log.eventFor(Fact.Introduction("q", 1), 1100, "a") }
    }

    @Test
    fun aCourseThatItDoesNotHaveIsEmpty() {
        val quick = open(textOf(History("s")))
        assertEquals(0, quick.log("c").size)
        assertNull(quick.log("c").latestTime)
        assertEquals(1, quick.add("c", listOf(answer(5))).added)
        assertEquals(1, open(textOf(quick)).log("c").size)
    }
}
