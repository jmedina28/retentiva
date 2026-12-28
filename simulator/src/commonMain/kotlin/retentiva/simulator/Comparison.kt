/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/. */

package retentiva.simulator

/** An average of several people, and its standard error: with another group, it would change about that much. */
data class Average(
    val mean: Double,
    /** Infinite with a single person, because then nobody knows it. */
    val error: Double,
)

internal fun averageOf(numbers: List<Double>): Average {
    val mean = numbers.sum() / numbers.size
    if (numbers.size < 2) return Average(mean, Double.POSITIVE_INFINITY)
    val squares = numbers.map { (it - mean) * (it - mean) }.sum()
    return Average(mean, root(squares / numbers.size / (numbers.size - 1)))
}

/** How much more each person remembers than in another way, in percent, on average. The lists have the same people. */
internal fun advantageOf(some: List<Outcome>, others: List<Outcome>): Average =
    averageOf(some.indices.map { percentMore(some[it].remembered, others[it].remembered) })

private fun percentMore(one: Double, other: Double) = if (one == other) 0.0 else (one / other - 1) * 100

/** The average of each measure. */
fun averagesOf(outcomes: List<Outcome>): Outcome {
    require(outcomes.isNotEmpty()) { "There is no average of nobody" }
    fun mean(measure: (Outcome) -> Double) = outcomes.map(measure).sum() / outcomes.size
    val recalled = outcomes.mapNotNull { it.recalled }
    return Outcome(
        remembered = mean { it.remembered },
        afterAMonth = mean { it.afterAMonth },
        perMinute = mean { it.perMinute },
        shaky = mean { it.shaky },
        recalled = if (recalled.isEmpty()) null else recalled.sum() / recalled.size,
        daysThatDidNotFit = mean { it.daysThatDidNotFit },
        busiestDay = mean { it.busiestDay },
        seen = mean { it.seen },
        minutes = mean { it.minutes },
    )
}

/** What the same people get out of two ways of studying, person by person and in the same order. */
class Comparison internal constructor(
    val first: List<Outcome>,
    val second: List<Outcome>,
    /** The same two with the rule that is wrong on purpose. */
    val firstMistaken: List<Outcome>,
    val secondMistaken: List<Outcome>,
) {
    /** How much more is remembered in the second way than in the first, in percent. */
    val advantage: Average = advantageOf(second, first)

    /** What the rule that is wrong on purpose adds to the first way, in percent. It should be negative. */
    val mistakeInFirst: Average = advantageOf(firstMistaken, first)

    /** The same in the second way. */
    val mistakeInSecond: Average = advantageOf(secondMistaken, second)

    /**
     * Whether the [advantage] can be trusted: a rule that is known to be bad loses clearly in both ways. It does not
     * always, because to somebody who forgets very slowly any rule that reviews less looks good, and to somebody with
     * time to spare all of them do.
     */
    val counts: Boolean get() = losesClearly(mistakeInFirst) && losesClearly(mistakeInSecond)

    /** At least 1%, and more than twice the error. Both numbers are a design choice. */
    private fun losesClearly(mistake: Average) = mistake.mean <= -1 && mistake.mean + 2 * mistake.error < 0
}

/** The same people study a course with that many [items] for some [days] in two ways. */
fun compare(first: Way, second: Way, people: List<Person>, days: Int, items: Int): Comparison {
    require(people.isNotEmpty()) { "Somebody has to study" }
    val ways = listOf(first, second, first.copy(isMistaken = true), second.copy(isMistaken = true))
    val all = inParallel(people.size * ways.size) { n ->
        study(people[n / ways.size], ways[n % ways.size], days, items).outcome
    }
    fun of(way: Int) = people.indices.map { all[it * ways.size + way] }
    return Comparison(of(0), of(1), of(2), of(3))
}

/** Gives what comes of each number from 0 on, in order, with several at the same time if the platform can. */
internal expect fun <T> inParallel(count: Int, work: (Int) -> T): List<T>
