/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/. */

package retentiva.progress

/** With fewer names than these, looking at all of them is the fastest way to find one. */
private const val FEW = 9

/**
 * The fields of an object, in their order. A table by hash would be slow with names chosen on purpose to be stored in
 * the same place, which is easy in JavaScript. This one compares the names themselves.
 */
internal class NamedValues<V> private constructor(private val names: List<String>, private val own: List<V>) :
    AbstractMap<String, V>() {
    /** The positions of the names, from the lowest name to the highest. Empty if there are few. */
    private val sorted: List<Int> = if (names.size < FEW) emptyList() else names.indices.sortedBy { names[it] }

    override val size: Int get() = names.size

    override val entries: Set<Map.Entry<String, V>> = object : AbstractSet<Map.Entry<String, V>>() {
        override val size: Int get() = names.size
        override fun iterator() = names.indices.asSequence().map { Entry(names[it], own[it]) }.iterator()
    }

    override fun containsKey(key: String): Boolean = find(key) >= 0

    override fun get(key: String): V? = find(key).let { if (it < 0) null else own[it] }

    private fun find(name: String): Int {
        if (sorted.isEmpty()) return names.indexOf(name)
        val n = sorted.binarySearch { names[it].compareTo(name) }
        return if (n < 0) -1 else sorted[n]
    }

    private fun hasRepeated(): Boolean =
        if (sorted.isEmpty()) names.indices.any { n -> names.indexOf(names[n]) < n }
        else sorted.zipWithNext().any { (one, next) -> names[one] == names[next] }

    private class Entry<V>(override val key: String, override val value: V) : Map.Entry<String, V> {
        override fun equals(other: Any?) = other is Map.Entry<*, *> && key == other.key && value == other.value
        override fun hashCode() = key.hashCode() xor value.hashCode()
        override fun toString() = "$key=$value"
    }

    companion object {
        /** `null` if a name is repeated. */
        fun <V> of(names: List<String>, values: List<V>): Map<String, V>? =
            NamedValues(names, values).takeUnless { it.hasRepeated() }
    }
}
