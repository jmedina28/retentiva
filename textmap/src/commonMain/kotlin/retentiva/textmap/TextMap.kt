/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/. */

package retentiva.textmap

/** What only the modules of the engine use. It can change without notice. */
@RequiresOptIn("It is only for the modules of the engine, and can change without notice")
@Retention(AnnotationRetention.BINARY)
annotation class EngineInternal

/**
 * A table by text, in the order in which the texts were added.
 *
 * The identifiers and the names of a file can be chosen on purpose so that a table of Kotlin for JavaScript puts all of
 * them in the same place, which would stop a page for minutes. The tables of the platforms do not have that problem.
 * That of Java does with keys that cannot be compared, so a key of several parts is written as a single text.
 */
@EngineInternal
interface TextMap<V : Any> {
    val size: Int
    operator fun get(key: String): V?
    operator fun set(key: String, value: V)
    fun remove(key: String)
    fun forEach(use: (String, V) -> Unit)
}

@EngineInternal
expect fun <V : Any> textMap(): TextMap<V>

@EngineInternal
inline fun <V : Any> TextMap<V>.getOrPut(key: String, make: () -> V): V = get(key) ?: make().also { set(key, it) }

@EngineInternal
fun textSet(texts: Iterable<String> = emptyList()): TextMap<Unit> =
    textMap<Unit>().also { set -> for (text in texts) set[text] = Unit }
