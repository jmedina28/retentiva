/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/. */

package retentiva.course

import retentiva.textmap.TextMap
import retentiva.textmap.getOrPut
import retentiva.textmap.textMap
import retentiva.textmap.textSet

/*
 * The tables and sets whose keys come from a file or from the names of its files, as collections of Kotlin. [TextMap]
 * says why those of Kotlin will not do.
 */

/** A table of Kotlin over one by text, in the same order. It is not changed through it. */
internal class ByText<V : Any>(private val table: TextMap<V>) : AbstractMap<String, V>() {
    override val size: Int get() = table.size
    override fun get(key: String): V? = table[key]
    override fun containsKey(key: String): Boolean = table[key] != null

    override val entries: Set<Map.Entry<String, V>>
        get() = object : AbstractSet<Map.Entry<String, V>>() {
            override val size: Int get() = table.size

            override fun iterator(): Iterator<Map.Entry<String, V>> {
                val all = ArrayList<Map.Entry<String, V>>(table.size)
                table.forEach { key, value -> all.add(Entry(key, value)) }
                return all.iterator()
            }
        }

    /** Equal to an entry of any other table, and with its hash code, so that the tables are too. */
    private class Entry<V>(override val key: String, override val value: V) : Map.Entry<String, V> {
        override fun equals(other: Any?) = other is Map.Entry<*, *> && other.key == key && other.value == value
        override fun hashCode() = key.hashCode() xor value.hashCode()
    }
}

/** A set of texts, in the order in which they were added. */
internal class TextSet(texts: Iterable<String> = emptyList()) : AbstractSet<String>() {
    private val table = textSet(texts)
    override val size: Int get() = table.size
    override fun contains(element: String): Boolean = table[element] != null

    override fun iterator(): Iterator<String> {
        val all = ArrayList<String>(table.size)
        table.forEach { text, _ -> all.add(text) }
        return all.iterator()
    }

    /** Whether it was not there. */
    fun add(text: String): Boolean = (text !in this).also { table[text] = Unit }

    operator fun plusAssign(text: String) {
        add(text)
    }

    operator fun plusAssign(texts: Iterable<String>) = texts.forEach { add(it) }
}

internal fun Iterable<String>.toTextSet() = TextSet(this)

/** As `associateBy`: of two with the same key, the last one stays. */
@CourseInternal
fun <T, V : Any> Iterable<T>.associateByText(key: (T) -> String, value: (T) -> V): Map<String, V> {
    val table = textMap<V>()
    for (one in this) table[key(one)] = value(one)
    return ByText(table)
}

@CourseInternal
fun <T : Any> Iterable<T>.associateByText(key: (T) -> String): Map<String, T> = associateByText(key) { it }

/** As `groupBy`. */
internal fun <T, V> Iterable<T>.groupByText(key: (T) -> String, value: (T) -> V): Map<String, List<V>> {
    val table = textMap<MutableList<V>>()
    for (one in this) table.getOrPut(key(one)) { mutableListOf() } += value(one)
    return ByText(table)
}

/**
 * Several texts as one, different if any of them is. Java can compare it, so it is not slowed down by many that fall in
 * the same place, as it is with a `Pair` or a list.
 */
internal fun keyOf(vararg parts: String): String = parts.joinToString("") { "${it.length}:$it" }
