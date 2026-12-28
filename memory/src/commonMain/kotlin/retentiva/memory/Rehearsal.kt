/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/. */

package retentiva.memory

import retentiva.progress.AnswerResult
import retentiva.progress.NEVER
import retentiva.textmap.EngineInternal
import retentiva.textmap.textMap

/**
 * What would be known of the items of a course if some answers were given. It starts from what a calendar knows, uses
 * the same rules and changes nothing of it. Nothing is recorded, so it is much faster than doing it for real.
 *
 * The personal factor of each section stays as it is on the first day, unless [setFactor] changes it.
 */
@EngineInternal
class Rehearsal internal constructor(
    private val calendar: ReviewCalendar,
    private val context: Context,
    private val items: List<String>,
    /** The target of each section, in place of the one that is in force. */
    targetOf: ((section: String?) -> Double)?,
) {
    private val places = items.map { calendar.syllabus.find(it) }
    private val rules = places.map { calendar.syllabus.rulesOf(it?.section) }
    private val targets = sectionValues { targetOf?.invoke(it) ?: calendar.targetRetentionOf(it) }
    private val tracks = arrayOfNulls<Track>(items.size)

    /** The sections that have items, with `null` for what is in none. */
    val sections: List<String?> = places.map { it?.section }.distinct()
    private val numbers = sections.withIndex().associate { (n, section) -> (section ?: "") to n }
    private val sectionOf = IntArray(items.size) { numbers.getValue(places[it]?.section ?: "") }
    private val factors = DoubleArray(sections.size) { calendar.personalFactorOf(sections[it]) }

    /** Whether each one is already a copy, and can change. */
    private val isOwn = BooleanArray(items.size)

    private lateinit var reviews: ReviewsByDay

    init {
        for (n in items.indices) tracks[n] = calendar.known(items[n]) as Track?
        if (targetOf != null) for (n in items.indices) lower(n)
        reviews = ReviewsByDay(tracks.mapNotNull { it?.lastDay }.maxOrNull() ?: 0)
        for (n in items.indices) count(n, 1)
    }

    private fun sectionValues(of: (String?) -> Double): DoubleArray {
        val known = textMap<Double>()
        return DoubleArray(items.size) { n ->
            val section = places[n]?.section
            known[section ?: ""] ?: of(section).also { known[section ?: ""] = it }
        }
    }

    /** A lower target applies to everything at once. A higher one, from the next answer. */
    private fun lower(n: Int) {
        val track = tracks[n] ?: return
        val own = calendar.targetRetentionOf(places[n]?.section)
        val decision = track.decision ?: return
        if (targets[n] >= own || !track.isAnswered || decision.isFixed) return
        val changed = own(n)
        val before = decision.daysWith(rules[n], decision.target ?: own, calendar.model)
        val after = decision.daysWith(rules[n], targets[n], calendar.model)
        if (after > before) changed.due = maxOf(changed.due, minOf(decision.limit, later(decision.day, after)))
    }

    private fun own(n: Int): Track {
        val known = tracks[n]
        if (known != null && isOwn[n]) return known
        isOwn[n] = true
        return (known?.copy() ?: Track(items[n])).also { tracks[n] = it }
    }

    private fun count(n: Int, sign: Int) {
        val track = tracks[n] ?: return
        val isAsked = track.isKnown && !track.isExcluded && places[n]?.isRetired == false && track.due != NEVER
        if (isAsked) reviews.add(track.due, sign)
    }

    fun known(n: Int): KnownItem? = tracks[n]

    /** In which of the [sections] an item is. */
    fun sectionOf(n: Int): Int = sectionOf[n]
    fun factorOf(section: Int): Double = factors[section]

    /** Whether the factor of a section changes with what is answered. */
    fun isPersonal(section: Int): Boolean = calendar.rulesOf(sections[section]).run { personalize && steps == null }
    fun estimateOf(section: Int): FactorEstimate = calendar.factorEstimateOf(sections[section])

    /** From the next answer on, as when there is a new one for real. */
    fun setFactor(section: Int, factor: Double) {
        factors[section] = factor
    }

    /** How many reviews there are on a day. */
    fun reviewsOn(day: Int): Int = reviews.on(day)

    /** What comes of an answer on a day. [busy] says how much a day already has, from how many reviews it has. */
    fun answer(n: Int, day: Int, result: AnswerResult, busy: (day: Int, reviews: Int) -> Double) {
        val place = places[n] ?: return
        count(n, -1)
        val track = own(n)
        val before = track.decision
        Replay(context, items[n], place).rehearse(track, day, result, factors[sectionOf[n]], targets[n])
        val decision = track.decision!!
        if (decision !== before) track.due = when {
            decision.isFinished -> NEVER
            rules[n].balanceWorkload -> calendar.balanced(track, rules[n], targets[n]) { busy(it, reviewsOn(it)) }
            else -> minOf(decision.limit, later(decision.day, decision.daysWith(rules[n], targets[n], calendar.model)))
        }
        track.due = maxOf(minOf(track.due, track.broughtTo), later(track.lastDay, 1))
        track.lasts = lastsOf(track, rules[n])
        count(n, 1)
    }
}

/** How many reviews there are on each day. Those of the next years are looked up all the time, so they are at hand. */
private class ReviewsByDay(private val first: Int) {
    private val near = IntArray(DAYS_AT_HAND)
    private val far = HashMap<Int, Int>()

    fun on(day: Int): Int = if (isNear(day)) near[day - first] else far[day] ?: 0

    fun add(day: Int, count: Int) {
        if (isNear(day)) near[day - first] += count else far[day] = on(day) + count
    }

    private fun isNear(day: Int) = day >= first && day - first < DAYS_AT_HAND

    private companion object {
        const val DAYS_AT_HAND = 16_384
    }
}
