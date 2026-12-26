/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/. */

package retentiva.progress

import retentiva.textmap.EngineInternal

/*
 * How a snapshot is written: lines with their fields separated by tabs. It is only for the device that wrote it, and
 * can always be thrown away, so it is not part of the format of a history.
 */

/** Writes the lines of a snapshot. */
@EngineInternal
class SnapshotWriter {
    private val text = StringBuilder()

    /** A `null` is an empty field. */
    fun line(vararg fields: Any?) {
        fields.forEachIndexed { n, field ->
            if (n > 0) text.append('\t')
            when (field) {
                null -> Unit
                is String -> append(field)
                is Boolean -> text.append(if (field) '1' else '0')
                else -> text.append(field.toString())
            }
        }
        text.append('\n')
    }

    private fun append(string: String) {
        if (string.none { it in ESCAPED }) {
            text.append(string)
            return
        }
        for (character in string) when (character) {
            '\\' -> text.append("\\\\")
            '\t' -> text.append("\\t")
            '\n' -> text.append("\\n")
            else -> text.append(character)
        }
    }

    /** Everything, with a line that serves to know whether it is all there. */
    fun finish(): String {
        val checksum = checksumOf(text, text.length)
        return text.append(checksum).toString()
    }
}

private const val ESCAPED = "\\\t\n"

private fun checksumOf(text: CharSequence, length: Int): String =
    Checksum().also { it.addLine(text.toString(), 0, length) }.toString()

/** The fields of a line of a snapshot. */
@EngineInternal
class SnapshotLine(private val fields: List<String>) {
    /** An empty one is `null`. */
    fun textOrNull(n: Int): String? = fields.getOrNull(n)?.takeIf { it.isNotEmpty() }?.let(::unescaped)
    fun text(n: Int): String = requireNotNull(fields.getOrNull(n)) { "The line is too short" }.let(::unescaped)
    fun numberOrNull(n: Int): Double? = fields.getOrNull(n)?.takeIf { it.isNotEmpty() }?.toDouble()
    fun number(n: Int): Double = requireNotNull(numberOrNull(n)) { "A number is missing" }
    fun whole(n: Int): Int = number(n).toInt()
    fun long(n: Int): Long = number(n).toLong()
    fun flag(n: Int): Boolean = text(n) == "1"
    val size: Int get() = fields.size

    private fun unescaped(field: String): String {
        if ('\\' !in field) return field
        return buildString {
            var n = 0
            while (n < field.length) {
                val character = field[n++]
                if (character != '\\' || n == field.length) append(character)
                else append(when (val next = field[n++]) { 't' -> '\t'; 'n' -> '\n'; else -> next })
            }
        }
    }
}

/** Reads the lines of a snapshot, one after another. */
@EngineInternal
class SnapshotReader(private val text: String) {
    private var from = 0
    private val end = text.lastIndexOf('\n') + 1

    /** Whether it is whole, as it was written. */
    val isWhole: Boolean get() = end > 0 && checksumOf(text, end) == text.substring(end)

    fun next(): SnapshotLine {
        require(from < end) { "A line is missing" }
        val feed = text.indexOf('\n', from)
        val fields = ArrayList<String>()
        for (n in from until feed) if (text[n] == '\t') {
            fields += text.substring(from, n)
            from = n + 1
        }
        fields += text.substring(from, feed)
        from = feed + 1
        return SnapshotLine(fields)
    }
}
