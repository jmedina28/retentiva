/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/. */

package retentiva.memory

import retentiva.course.AfterLastStep
import retentiva.course.SameDayRepeat
import retentiva.course.Struggling
import retentiva.progress.AnswerResult
import retentiva.progress.Fact
import retentiva.progress.History
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals

/** What is rehearsed is what would be known if it were recorded. */
class RehearsalTest {
    private val names = List(30) { "i$it" }

    private fun courseOf(random: Random): Syllabus {
        fun <T> one(vararg all: T) = all.random(random)
        fun rules() = ScheduleRules(
            targetRetention = one(0.8, 0.85, 0.9),
            steps = if (random.nextInt(4) == 0) one(listOf(1, 2, 4, 8, 16, 32), listOf(1, 20), listOf(3)) else null,
            afterLastStep = one(AfterLastStep.STOP, AfterLastStep.REPEAT),
            maxIntervalDays = one(5, 365, 36_500),
            retryPartialNextDay = random.nextBoolean(),
            balanceWorkload = random.nextBoolean(),
            // It stays as it was on the first day of a rehearsal.
            personalize = false,
            sameDayRepeat = one(SameDayRepeat.IGNORE, SameDayRepeat.FAILURES_ONLY),
            struggling = if (random.nextInt(3) == 0) Struggling(one(1, 2, 3), one(2, 7)) else null,
        )
        val places = names.associateWith { SyllabusItem(one(null, "s")) }
        return SmallCourse(mapOf(null to rules(), "s" to rules()), emptyMap(), places)
    }

    private class Recorded(syllabus: Syllabus) {
        val history = History("study")
        val calendar = ReviewCalendar(history, "c", syllabus)
        private var time = 0L

        fun record(fact: Fact, day: Int) {
            time = maxOf(time + 1000, day * DAY + 9 * 3_600_000)
            val event = if (fact is Fact.Setting && fact.name == Fact.Setting.DAILY_MINUTES) {
                calendar.update(history.add(null, listOf(history.whole.eventFor(fact, time, "d"))))
                return
            } else calendar.eventFor(fact, time, "d")
            calendar.update(history.add("c", listOf(event)))
        }
    }

    private fun KnownItem.text() =
        "due $due, mastered $isMastered, failing $isFailing, last $lastDay, first $firstSeen, $successes right, $lasts"

    @Test
    fun aRehearsedAnswerDoesTheSameAsARecordedOne() {
        for (seed in 1..300) {
            val random = Random(seed)
            val recorded = Recorded(courseOf(random))
            val minutes = List(7) { listOf(0, 10, 20, 30).random(random) }
            recorded.record(Fact.Setting.dailyMinutes(minutes), 1)
            fun result() = listOf(AnswerResult.INCORRECT, AnswerResult.PARTIAL, AnswerResult.EASY,
                AnswerResult.CORRECT, AnswerResult.CORRECT, AnswerResult.CORRECT).random(random)
            var day = 5
            fun answer(item: String, result: AnswerResult) =
                recorded.record(Fact.Answer(item, "$item-1", day, result), day)
            repeat(12) {
                day += random.nextInt(1, 6)
                for (item in names.take(20).shuffled(random).take(6)) answer(item, result())
            }
            val isLowered = random.nextInt(3) == 0
            val rehearsal = recorded.calendar.rehearsal(names, if (isLowered) { _ -> 0.75 } else null)
            if (isLowered) for (section in listOf(null, "s")) {
                recorded.record(Fact.Setting.targetRetention(0.75, section), day)
            }
            fun check(where: String) {
                for ((n, item) in names.withIndex()) {
                    val expected = recorded.calendar.known(item)?.takeIf { it.isAnswered }?.text()
                    val actual = rehearsal.known(n)?.takeIf { it.isAnswered }?.text()
                    assertEquals(expected, actual, "Seed $seed, $where, $item")
                }
            }
            check("before anything")
            val average = minutes.average()
            repeat(25) {
                day += random.nextInt(1, 9)
                for (item in names.shuffled(random).take(5)) {
                    val result = result()
                    rehearsal.answer(names.indexOf(item), day, result) { on, reviews ->
                        val own = minutes[(on + 3).mod(7)]
                        if (average == 0.0) reviews.toDouble()
                        else if (own == 0) Double.POSITIVE_INFINITY
                        else reviews * average / own
                    }
                    answer(item, result)
                }
                check("day $day")
            }
        }
    }

    @Test
    fun aNewFactorAppliesFromTheNextAnswer() {
        val places = names.associateWith { SyllabusItem("s") }
        val rules = ScheduleRules(balanceWorkload = false)
        val recorded = Recorded(SmallCourse(mapOf(null to rules), emptyMap(), places))
        for (day in listOf(1, 5)) recorded.record(Fact.Answer("i0", "i0-1", day, AnswerResult.CORRECT), day)
        fun rehearse(factor: Double): Pair<Int, Int> {
            val rehearsal = recorded.calendar.rehearsal(names)
            val section = rehearsal.sectionOf(0)
            assertEquals("s", rehearsal.sections[section])
            assertEquals(1.0, rehearsal.factorOf(section))
            assertEquals(true, rehearsal.isPersonal(section))
            rehearsal.setFactor(section, factor)
            val before = rehearsal.known(0)!!.due
            rehearsal.answer(0, 20, AnswerResult.CORRECT) { _, _ -> 0.0 }
            val known = rehearsal.known(0)!!
            assertEquals(factor, known.factor)
            return before to known.due - 20
        }
        val (usual, slow) = listOf(rehearse(1.0), rehearse(2.0))
        assertEquals(usual.first, slow.first, "Its date does not move until it is answered")
        assertEquals(true, slow.second in usual.second * 2 - 1..usual.second * 2 + 1, "$usual and $slow")
    }
}
