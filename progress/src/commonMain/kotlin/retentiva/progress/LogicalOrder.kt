/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/. */

package retentiva.progress

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import retentiva.textmap.EngineInternal
import kotlin.jvm.JvmField

/*
 * The logical order of the events, and when two of them are the same. `docs/progress-format.md` explains both.
 */

/** An event of a history, with what is asked most often about it. */
@EngineInternal
class Entry internal constructor(@JvmField val event: Event) {
    /**
     * Its place in the logical order. It is a whole number, always exact, and in JavaScript a `Double` is compared much
     * faster than a `Long`.
     */
    @JvmField
    val place: Double = ((event.fact as? Fact.Baseline)?.through ?: event.order).toDouble()

    @JvmField
    internal val order: Double = event.order.toDouble()

    private var written: String? = null

    /** The whole event without its origin, always written in the same way whatever the order of its fields. */
    internal val text: String get() = written ?: sortedText(event).also { written = it }

    internal fun isSameAs(other: Entry): Boolean {
        val one = event
        val another = other.event
        return one.time == another.time && one.order == another.order && one.fact == another.fact &&
            one.device == another.device && one.deviceType == another.deviceType &&
            one.isSkippable == another.isSkippable && one.extra == another.extra &&
            one.unknownFields == another.unknownFields
    }
}

private fun sortedText(event: Event): String {
    val line = writeEvent(event.copy(origin = emptyList()))
    return buildString { appendSorted(JsonObject(JsonLineReader(line).read(0, line.length)!!.rest()!!)) }
}

/** Writes any JSON value with the fields of each object sorted by name. */
internal fun StringBuilder.appendSorted(value: JsonElement) {
    when (value) {
        is JsonObject -> {
            append('{')
            value.keys.sorted().forEachIndexed { n, name ->
                if (n > 0) append(',')
                appendQuoted(name)
                append(':')
                appendSorted(value.getValue(name))
            }
            append('}')
        }
        is JsonArray -> {
            append('[')
            value.forEachIndexed { n, own ->
                if (n > 0) append(',')
                appendSorted(own)
            }
            append(']')
        }
        else -> appendJson(value)
    }
}

private fun compareDevices(one: String?, other: String?): Int = when {
    one == other -> 0
    one == null -> -1
    other == null -> 1
    else -> one.compareTo(other)
}

/** Events with the same place: those of each device together, then by time, and then by what they say. */
private fun compareInPlace(one: Entry, other: Entry): Int {
    val byDevice = compareDevices(one.event.device, other.event.device)
    if (byDevice != 0) return byDevice
    val byTime = one.event.time.compareTo(other.event.time)
    if (byTime != 0) return byTime
    val byKind = one.event.fact.kind.compareTo(other.event.fact.kind)
    if (byKind != 0) return byKind
    // Nearly always they are the same event, and writing them would take much longer than comparing them.
    return if (one.isSameAs(other)) 0 else one.text.compareTo(other.text)
}

/** The logical order. Copies of the same event are equal in it. */
@EngineInternal
object ByPlace : Comparator<Entry> {
    override fun compare(a: Entry, b: Entry): Int {
        val byPlace = a.place.compareTo(b.place)
        return if (byPlace != 0) byPlace else compareInPlace(a, b)
    }
}

/** The same with the order that each event has written. Only for the baselines is it another one. */
internal object ByOwnOrder : Comparator<Entry> {
    override fun compare(a: Entry, b: Entry): Int {
        val byOrder = a.order.compareTo(b.order)
        return if (byOrder != 0) byOrder else compareInPlace(a, b)
    }
}

/** Copies of an event, by the imports that brought them. The one that no import brought goes first. */
internal object ByOrigin : Comparator<Entry> {
    override fun compare(a: Entry, b: Entry): Int {
        val one = a.event.origin
        val other = b.event.origin
        for (n in 0 until minOf(one.size, other.size)) {
            val byImport = one[n].compareTo(other[n])
            if (byImport != 0) return byImport
        }
        return one.size.compareTo(other.size)
    }
}

/**
 * The name of an event for the ones that refer to it, in one text. Only the fields that say what it is about count, so
 * that a program that knows less can name it too. The checksum is not one of them.
 */
internal fun keyOf(reference: EventReference): String {
    val subject = SHAPES[reference.kind]?.let { shape ->
        val names = shape.subject.map { it.name }
        JsonObject(reference.subject.filterKeys { it in names })
    } ?: reference.subject
    return buildString {
        appendQuoted(reference.kind)
        append(reference.time).append(' ').append(reference.order)
        reference.device?.let(::appendQuoted)
        appendSorted(subject)
    }
}
