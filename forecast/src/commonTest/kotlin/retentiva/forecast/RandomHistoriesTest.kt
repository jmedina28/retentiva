/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/. */

package retentiva.forecast

import retentiva.memory.ReviewCalendar
import retentiva.progress.AnswerReference
import retentiva.progress.AnswerResult
import retentiva.progress.Event
import retentiva.progress.Fact
import retentiva.progress.History
import retentiva.progress.SessionKind
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class RandomHistoriesTest {
    private val courses = listOf("one", "two")
    private val syllabus = AnyItem(setOf("p7"), setOf("p6"))

    /** A few months in which some items are much harder than others. With the same number, always the same ones. */
    private fun eventsOf(seed: Int): Map<String, List<Event>> {
        val random = Random(seed)
        val hardness = DoubleArray(8) { random.nextDouble() * random.nextDouble() }
        return courses.associateWith {
            val events = mutableListOf<Event>()
            var day = 20_000
            repeat(250) { n ->
                if (random.nextDouble() < 0.3) day += random.nextInt(1, 6)
                val item = random.nextInt(8)
                val time = day * DAY + n
                val before = events.filter { it.fact is Fact.Answer }.randomOrNull(random)
                val fact = when {
                    random.nextDouble() < 0.02 -> Fact.Reset(listOf("p$item"))
                    random.nextDouble() < 0.02 -> Fact.Exclusion("p$item", random.nextBoolean())
                    random.nextDouble() < 0.03 && before != null -> Fact.Amendment(
                        (before.fact as Fact.Answer).item,
                        AnswerReference(before.time, before.order, before.device), AnswerResult.CORRECT,
                    )
                    else -> Fact.Answer(
                        "p$item", "p$item-1", day,
                        if (random.nextDouble() < hardness[item]) AnswerResult.INCORRECT
                        else listOf(AnswerResult.CORRECT, AnswerResult.PARTIAL, AnswerResult.EASY).random(random),
                        session = if (random.nextDouble() < 0.1) SessionKind.OPTIONAL_PRACTICE else SessionKind.DAILY,
                        hints = if (random.nextDouble() < 0.1) 1 else 0,
                        personalFactor = listOf(0.6, 1.0, 1.0, 1.7).random(random),
                    )
                }
                events += Event(time, fact, device = listOf("a", "b").random(random))
            }
            events
        }
    }

    private fun calendars(events: Map<String, List<Event>>, arrive: (List<Event>) -> List<List<Event>>) =
        History("s").let { history ->
            courses.map { course ->
                val calendar = ReviewCalendar(history, course, syllabus)
                for (part in arrive(events.getValue(course))) calendar.update(history.add(course, part))
                calendar
            }
        }

    /**
     * Everything that is said of them, with every digit. Without the outcomes, which depend on where the line of what
     * is clear is drawn.
     */
    private fun describe(calendars: List<ReviewCalendar>): String = buildString {
        fun add(vararg what: Any) = what.joinTo(this, " ", postfix = "\n")
        fun bits(number: Double) = number.toRawBits()
        val all = calibrationOf(calendars)
        add(all.answers, bits(all.expected), bits(all.recalled))
        for (band in all.bands) add(bits(band.from), band.answers, bits(band.expected), bits(band.recalled))
        for (rival in listOf(all.withoutFactor, all.ownRate)) {
            add(rival.answers, bits(rival.loss), bits(rival.lossOfTheEngine))
        }
        for (calendar in calendars) for (one in keepsFailing(calendar)) {
            add(one.item, one.answers, one.failures, bits(one.expected), bits(one.chance))
        }
    }

    /** The same on every platform, to the last digit, and whatever the order in which the events arrive. */
    @Test
    fun everyPlatformAndEveryOrderGiveTheSame() {
        var digest = 0L
        var resisting = 0
        for (seed in 1..40) {
            val events = eventsOf(seed)
            val calendars = calendars(events) { listOf(it) }
            val said = describe(calendars)
            val inParts = calendars(events) { it.shuffled(Random(seed)).chunked(17) }.reversed()
            assertEquals(said, describe(inParts.reversed()), "With seed $seed")
            assertEquals(
                calibrationOf(calendars).expected.toRawBits(), calibrationOf(inParts).expected.toRawBits(),
                "With seed $seed",
            )
            resisting += calendars.sumOf { keepsFailing(it).size }
            for (character in said) digest = digest * 31 + character.code
        }
        assertTrue(resisting > 10, "$resisting")
        assertEquals("1a1b79250810241d", digest.toString(16))
    }
}
