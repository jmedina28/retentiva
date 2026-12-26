/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/. */

package retentiva.progress

private class JvmTextMap<V : Any> : TextMap<V> {
    // With many texts in the same place, Java compares them instead of going through all of them.
    private val map = LinkedHashMap<String, V>()
    override val size: Int get() = map.size
    override fun get(key: String): V? = map[key]
    override fun set(key: String, value: V) { map[key] = value }
    override fun remove(key: String) { map.remove(key) }
    override fun forEach(use: (String, V) -> Unit) { for ((key, value) in map) use(key, value) }
}

@EngineInternal
actual fun <V : Any> textMap(): TextMap<V> = JvmTextMap()
