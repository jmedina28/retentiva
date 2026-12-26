/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/. */

package retentiva.progress

/** The table of the browser, which mixes the texts with a number that nobody knows. */
@JsName("Map")
private external class NativeMap<V> {
    val size: Int
    fun get(key: String): V?
    fun set(key: String, value: V)
    fun delete(key: String): Boolean
    fun forEach(use: (V, String) -> Unit)
}

private class JsTextMap<V : Any> : TextMap<V> {
    private val map = NativeMap<V>()
    override val size: Int get() = map.size

    /** Never `undefined`, which Kotlin takes as an argument that was not given, and puts its default instead. */
    override fun get(key: String): V? {
        val value = map.get(key)
        return if (value == undefined) null else value
    }
    override fun set(key: String, value: V) = map.set(key, value)
    override fun remove(key: String) { map.delete(key) }
    override fun forEach(use: (String, V) -> Unit) = map.forEach { value, key -> use(key, value) }
}

@EngineInternal
actual fun <V : Any> textMap(): TextMap<V> = JsTextMap()
