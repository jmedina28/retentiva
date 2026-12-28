/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/. */

package retentiva.progress

import kotlinx.serialization.json.JsonPrimitive
import retentiva.textmap.TextMap
import retentiva.textmap.textMap

/** The latest order that is known of each thing, and what else has to be known of a log to go on from it. */
internal class LatestKnown {
    val items = textMap<Long>()
    val resets = textMap<Long>()
    val readings = textMap<Long>()
    val settings = textMap<Long>()

    /** The latest time of the prior answers of each item. An answer with the same time is the same answer. */
    val priorAnswers = textMap<Long>()

    /** The names of the memory models that decided something. */
    val models = textMap<Unit>()

    /** The latest time that a device said, or `null` if there is nothing recorded on a device. */
    var time: Long? = null

    private fun TextMap<Long>.raise(key: String, order: Long) {
        val known = get(key)
        if (known == null || known < order) set(key, order)
    }

    fun see(event: Event) {
        if (event.device != null) time = maxOf(time ?: event.time, event.time)
        val order = event.order
        when (val fact = event.fact) {
            // Whatever it is, what is recorded later about the item goes after it.
            is Fact.Unknown -> (fact.fields["item"] as? JsonPrimitive)?.takeIf { it.isString }
                ?.let { items.raise(it.content, order) }
            is Fact.Answer -> {
                items.raise(fact.item, order)
                fact.model?.let { models[it] = Unit }
            }
            is Fact.Introduction -> items.raise(fact.item, order)
            is Fact.Amendment -> items.raise(fact.item, order)
            is Fact.Exclusion -> items.raise(fact.item, order)
            is Fact.Advance -> items.raise(fact.item, order)
            is Fact.Baseline -> {
                // Its own order only says when the data was saved.
                items.raise(fact.item, maxOf(fact.through, fact.practiceThrough ?: fact.through))
                fact.model?.let { models[it] = Unit }
            }
            is Fact.PriorAnswer -> priorAnswers.raise(fact.item, event.time)
            is Fact.Reset -> for (item in fact.items) resets.raise(item, order)
            is Fact.Reading -> readings.raise(fact.reading, order)
            is Fact.Setting -> settings.raise(fact.name, order)
            else -> Unit
        }
    }

    /** The order after which something has to go, or `null` if its time is enough. */
    fun before(fact: Fact): Long? = when (fact) {
        is Fact.Answer -> ofItem(fact.item)
        is Fact.Introduction -> ofItem(fact.item)
        is Fact.Amendment -> ofItem(fact.item)
        is Fact.Exclusion -> ofItem(fact.item)
        is Fact.Advance -> ofItem(fact.item)
        is Fact.Reset -> fact.items.flatMap { listOfNotNull(items[it], resets[it]) }.maxOrNull()
        is Fact.Reading -> readings[fact.reading]
        is Fact.Setting -> if (fact.name in OF_THE_TARGET) OF_THE_TARGET.mapNotNull { settings[it] }.maxOrNull()
        else settings[fact.name]
        is Fact.Void -> when (val target = fact.target) {
            is VoidTarget.OneEvent -> target.event.order
            is VoidTarget.Range -> target.order.last
            is VoidTarget.WholeImport -> null
        }
        else -> null
    }

    private fun ofItem(item: String): Long? = items[item]

    private companion object {
        /** Which of the two came later decides whether there is a target to go back to. */
        val OF_THE_TARGET = listOf(Fact.Setting.TARGET_RETENTION, Fact.Setting.TARGET_AFTER_CATCHING_UP)
    }
}
