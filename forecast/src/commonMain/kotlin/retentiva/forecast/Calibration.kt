/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/. */

package retentiva.forecast

import retentiva.memory.Prediction
import retentiva.memory.ReviewCalendar
import retentiva.memory.ln
import retentiva.memory.pow

/*
 * When the engine is clearly worse than a rival: with this many answers at least, losing by more than this many times
 * the error of the difference, and by more than this much in each answer. They are design choices.
 */
private const val SURE_OF_IT = 4.0
private const val ENOUGH_TO_MATTER = 0.005
private const val FEWEST_ANSWERS = 200

/** What was expected of the answers of a learner, and what happened. */
class Calibration internal constructor(
    val answers: Int,
    /** The average of what was expected, and the part that was recalled. Both are 0 if there are no answers. */
    val expected: Double,
    val recalled: Double,
    /** Only those that have some answer. */
    val bands: List<Band>,
    /** The engine without the personal factor, over the answers in which the two say something else. */
    val withoutFactor: Rival,
    /** The part that the learner had recalled on earlier days, with one success and one failure more. */
    val ownRate: Rival,
)

/** The answers in which what was expected was from [from] up to [to], which is in the next band if there is one. */
class Band(val from: Double, val to: Double, val answers: Int, val expected: Double, val recalled: Double)

/** A simpler way of predicting, and how it did against the engine in the same answers. The less loss, the better. */
class Rival(val answers: Int, val loss: Double, val lossOfTheEngine: Double, val outcome: Outcome)

/** Whether the engine does worse than a rival. */
enum class Outcome { TOO_FEW, NOT_WORSE, CLEARLY_WORSE }

/** Of all the courses together: it is the same learner. */
fun calibrationOf(calendars: List<ReviewCalendar>): Calibration {
    // By course first, so that what nothing else tells apart does not depend on the order of the list.
    val answers = calendars.sortedBy { it.course }.flatMap { it.predictions() }
        .sortedWith(compareBy<Prediction>({ it.place }, { it.item }, { it.isRecalled }))
    val withoutFactor = answers.filter { it.withoutFactor != it.expected }.map { it to it.withoutFactor }
    return Calibration(
        answers.size,
        expectedOf(answers),
        recalledOf(answers),
        bandsOf(answers),
        rivalOf(withoutFactor),
        rivalOf(againstOwnRate(answers)),
    )
}

private fun average(numbers: List<Double>): Double = if (numbers.isEmpty()) 0.0 else numbers.sum() / numbers.size

private fun expectedOf(answers: List<Prediction>) = average(answers.map { it.expected })

private fun recalledOf(answers: List<Prediction>) = average(answers.map { if (it.isRecalled) 1.0 else 0.0 })

private fun bandsOf(answers: List<Prediction>): List<Band> {
    // Narrower where the targets usually are. A design choice.
    val limits = doubleArrayOf(0.0, 0.5, 0.6, 0.7, 0.8, 0.85, 0.9, 0.95, 1.0)
    return (1..limits.lastIndex).mapNotNull { n ->
        val from = limits[n - 1]
        val to = limits[n]
        // What is certain has no band above, and goes to the last one.
        val own = answers.filter { it.expected >= from && (it.expected < to || n == limits.lastIndex) }
        if (own.isEmpty()) null else Band(from, to, own.size, expectedOf(own), recalledOf(own))
    }
}

/** Each answer of a day that has enough before it, with the part that had been recalled until the day before. */
private fun againstOwnRate(answers: List<Prediction>): List<Pair<Prediction, Double>> {
    val against = mutableListOf<Pair<Prediction, Double>>()
    var before = 0
    var recalled = 0
    // By day and not by place: with a clock that was wrong, the two orders are not the same.
    val byDay = answers.sortedBy { it.day }
    var first = 0
    while (first < byDay.size) {
        var next = first
        while (next < byDay.size && byDay[next].day == byDay[first].day) next++
        val ofTheDay = byDay.subList(first, next)
        // With fewer, the rate says little. With one success and one failure more, it is never all or nothing, which
        // a single answer would make cost without measure. Design choices.
        if (before >= 20) for (answer in ofTheDay) against += answer to (recalled + 1.0) / (before + 2)
        before += ofTheDay.size
        recalled += ofTheDay.count { it.isRecalled }
        first = next
    }
    return against
}

/** The logarithmic loss. What was said to be certain and did not happen does not count without end: a design choice. */
private fun lossOf(said: Double, isRecalled: Boolean): Double {
    val probability = said.coerceIn(0.001, 0.999)
    return -ln(if (isRecalled) probability else 1 - probability)
}

/** [answers] has each one with what the rival said of it. */
private fun rivalOf(answers: List<Pair<Prediction, Double>>): Rival {
    val ofTheEngine = answers.map { (answer, _) -> lossOf(answer.expected, answer.isRecalled) }
    val ofTheRival = answers.map { (answer, said) -> lossOf(said, answer.isRecalled) }
    val differences = ofTheEngine.indices.map { ofTheEngine[it] - ofTheRival[it] }
    return Rival(answers.size, average(ofTheRival), average(ofTheEngine), outcomeOf(differences))
}

/** From how much more the engine lost than the rival in each answer. */
private fun outcomeOf(differences: List<Double>): Outcome {
    if (differences.size < FEWEST_ANSWERS) return Outcome.TOO_FEW
    val mean = average(differences)
    val variance = average(differences.map { (it - mean) * (it - mean) })
    // The power is computed with a logarithm, and there is none of 0.
    val deviation = if (variance > 0) pow(variance, 0.5) else 0.0
    val error = deviation / pow(differences.size.toDouble(), 0.5)
    val isClear = mean > ENOUGH_TO_MATTER && mean > SURE_OF_IT * error
    return if (isClear) Outcome.CLEARLY_WORSE else Outcome.NOT_WORSE
}
