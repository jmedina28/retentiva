/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/. */

package retentiva.forecast

import retentiva.memory.Prediction
import retentiva.memory.ReviewCalendar
import retentiva.textmap.TextMap
import retentiva.textmap.getOrPut
import retentiva.textmap.textMap
import retentiva.textmap.textSet

/** An item that is failed more than the rest are, by more than luck explains. */
class Resistance(
    val item: String,
    /** The answers that say how well it is recalled, and how many of them were failed. */
    val answers: Int,
    val failures: Int,
    /** How many failures were expected of this learner. */
    val expected: Double,
    /** The probability that this learner fails it as many times or more by luck. */
    val chance: Double,
)

/** The items that resist the learner, the most unlikely first. Empty if there is nothing to show. */
fun keepsFailing(calendar: ReviewCalendar): List<Resistance> {
    val byItem = textMap<MutableList<Prediction>>()
    for (one in calendar.predictions()) byItem.getOrPut(one.item) { mutableListOf() } += one
    // If the engine is wrong with this learner in general, items with nothing special are failed more than it says.
    // So the list is made a second time, with how often the learner fails compared with what was expected.
    val first = resisting(byItem, times = 1.0)
    return resisting(byItem, timesAsOften(byItem, first)).filter { isWorthShowing(it, calendar) }
}

/**
 * How many times more than expected the learner fails what is not in [first], and 1 at least. What is in it is left out
 * because what really resists would raise the number, and so hide itself and others. Those that are not shown are left
 * out too: an item that was set aside, retired, mastered or failed once can resist as much, and would hide them as
 * well.
 */
private fun timesAsOften(byItem: TextMap<MutableList<Prediction>>, first: List<Resistance>): Double {
    val leftOut = textSet(first.map { it.item })
    var failures = 0
    var expected = 0.0
    byItem.forEach { item, answers ->
        if (leftOut[item] == null) for (answer in answers) {
            if (!answer.isRecalled) failures++
            expected += 1 - answer.expected
        }
    }
    // With 10 more of each, so that a few answers do not decide. A design choice.
    return maxOf(1.0, (failures + 10) / (expected + 10))
}

/** All that resist a learner who fails [times] as often as the engine expects, worth showing or not. */
private fun resisting(byItem: TextMap<MutableList<Prediction>>, times: Double): List<Resistance> {
    val all = mutableListOf<Resistance>()
    byItem.forEach { item, own -> all += resistanceOf(item, own, times) }
    all.sortWith(compareBy<Resistance>({ it.chance }, { it.item }))
    // With many items, some are failed a lot by luck. The procedure of Benjamini and Hochberg keeps the part of the
    // list that is there by luck at 0.05 on average, which is a design choice. All the items take part in it.
    val count = all.indices.lastOrNull { all[it].chance <= 0.05 * (it + 1) / all.size }?.plus(1) ?: 0
    return all.take(count)
}

private fun isWorthShowing(resistance: Resistance, calendar: ReviewCalendar): Boolean {
    val state = calendar.state(resistance.item)!!
    // A single failure is not something that keeps happening. A design choice.
    if (resistance.failures < 2) return false
    // There is nothing to do with these.
    return !state.isRetired && !state.isExcluded && !state.isMastered
}

private fun resistanceOf(item: String, answers: List<Prediction>, times: Double): Resistance {
    val failures = answers.count { !it.isRecalled }
    // The probability of failing each answer.
    val failing = answers.map { minOf(1.0, (1 - it.expected) * times) }
    return Resistance(item, answers.size, failures, failing.sum(), chanceOf(failures, failing))
}

/** The probability of [failures] or more, if each answer is failed with the probability that [failing] gives. */
private fun chanceOf(failures: Int, failing: List<Double>): Double {
    // The probability of each number of failures. The last one is that of [failures] or more.
    val of = DoubleArray(failures + 1)
    of[0] = 1.0
    for (failed in failing) {
        for (n in failures downTo 1) {
            val stays = if (n == failures) of[n] else of[n] * (1 - failed)
            of[n] = stays + of[n - 1] * failed
        }
        if (failures > 0) of[0] *= 1 - failed
    }
    return of[failures]
}
