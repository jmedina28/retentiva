/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/. */

package retentiva.memory

import retentiva.textmap.TextMap
import retentiva.textmap.getOrPut
import retentiva.textmap.textMap


/**
 * The last answers of each section, from which the personal factor comes. They are the last ones in the logical order,
 * of any of its items.
 */
internal class RecentAnswers {
    /** Two numbers for each answer, as in [Samples]. */
    private class Section(val numbers: MutableList<Double>) {
        var factor: Double? = null
    }

    private val sections = textMap<Section>()

    fun forget(section: String) = sections.remove(section)

    /** Adds what one more answer says, in its place among the last ones, if they are known. */
    fun add(section: String, place: Double, value: Double) {
        val known = sections[section] ?: return
        val numbers = known.numbers
        var n = numbers.size
        while (n > 0 && isAfter(numbers[n - 2], numbers[n - 1], place, value)) n -= 2
        val isFull = numbers.size == 2 * RECENT_ANSWERS
        if (isFull && n == 0) return
        numbers.add(n, place)
        numbers.add(n + 1, value)
        if (isFull) repeat(2) { numbers.removeAt(0) }
        known.factor = null
    }

    private fun isAfter(place: Double, value: Double, otherPlace: Double, otherValue: Double) =
        place > otherPlace || place == otherPlace && value.compareTo(otherValue) > 0

    fun factorOf(section: String, model: MemoryModel, tracks: () -> List<Track>): Double {
        val known = sections.getOrPut(section) { Section(lastOf(tracks())) }
        return known.factor ?: personalFactor(samplesOf(known.numbers), model).also { known.factor = it }
    }

    fun estimateOf(section: String, model: MemoryModel, tracks: () -> List<Track>): FactorEstimate =
        estimateFactor(samplesOf(sections.getOrPut(section) { Section(lastOf(tracks())) }.numbers), model)

    private fun samplesOf(numbers: List<Double>): List<Sample> = buildList {
        for (n in 1 until numbers.size step 2) {
            val value = numbers[n]
            if (!value.isNaN()) add(Sample(if (value < 0) -value else value, value > 0))
        }
    }

    private fun lastOf(tracks: List<Track>): MutableList<Double> {
        // Only the places are looked at first, because there can be hundreds of thousands.
        val total = tracks.sumOf { it.samples.size }
        val places = DoubleArray(total)
        var n = 0
        for (track in tracks) for (m in 0 until track.samples.size) places[n++] = track.samples.placeAt(m)
        places.sort()
        val from = if (total > RECENT_ANSWERS) places[total - RECENT_ANSWERS] else Double.NEGATIVE_INFINITY
        val last = mutableListOf<Pair<Double, Double>>()
        for (track in tracks) for (m in 0 until track.samples.size) {
            val place = track.samples.placeAt(m)
            if (place >= from) last += place to track.samples.valueAt(m)
        }
        // With the same place, by what they say, so that every device adds them up in the same order.
        last.sortWith(compareBy({ it.first }, { it.second }))
        return last.takeLast(RECENT_ANSWERS).flatMapTo(mutableListOf()) { listOf(it.first, it.second) }
    }

    /** Two numbers for each of the last answers of a section, to keep them in a snapshot. */
    fun numbersOf(section: String, tracks: () -> List<Track>): List<Double> =
        sections.getOrPut(section) { Section(lastOf(tracks())) }.numbers

    fun put(section: String, numbers: List<Double>) {
        sections[section] = Section(numbers.toMutableList())
    }
}
