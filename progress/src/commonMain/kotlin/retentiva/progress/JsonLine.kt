/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/. */

package retentiva.progress

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.JsonUnquotedLiteral

/** No real event comes close. It keeps a hostile file from exhausting the stack. */
private const val DEEPEST = 200

/** No real object comes close either. An app can put these fields in a table that takes longer the more there are. */
internal const val MOST_FIELDS = 1000

private const val UNICODE_DIGITS = 4

/** The fields of a line. Each one is taken once, and what is left at the end is what nobody knows. */
internal class Fields {
    private val names = ArrayList<String>()
    private val values = ArrayList<JsonElement>()
    private var isTaken = BooleanArray(0)
    private var next = 0

    fun add(name: String, value: JsonElement) {
        names += name
        values += value
    }

    operator fun contains(name: String): Boolean = name in names

    /** Gives a field and marks it as known. They usually come in the order in which they are asked for. */
    fun take(name: String): JsonElement? {
        prepare()
        for (n in next until names.size) if (isHere(n, name)) return taken(n)
        for (n in 0 until next) if (isHere(n, name)) return taken(n)
        return null
    }

    private fun prepare() {
        if (isTaken.size < names.size) isTaken = isTaken.copyOf(names.size)
    }

    private fun isHere(n: Int, name: String) = !isTaken[n] && names[n] == name

    private fun taken(n: Int): JsonElement {
        isTaken[n] = true
        next = n + 1
        return values[n]
    }

    /** Marks as unknown the fields with these names, even if they were taken. */
    fun giveBack(which: (String) -> Boolean) {
        for (n in isTaken.indices) if (which(names[n])) isTaken[n] = false
    }

    fun haveRepeated(): Boolean = NamedValues.of(names, values) == null

    /** The fields that nobody has taken, in their order. `null` if any field of the line appears twice. */
    fun rest(): JsonObject? {
        prepare()
        // Each field was taken once, so none is repeated.
        if (isTaken.all { it }) return NO_FIELDS
        if (haveRepeated()) return null
        val left = names.indices.filter { !isTaken[it] }
        return NamedValues.of(left.map(names::get), left.map(values::get))?.let(::JsonObject)
    }
}

/**
 * Reads the JSON of one line, as strictly as a browser does. A log can have hundreds of thousands of lines, all of them
 * written by a program, so this only says whether a line is right and not what is wrong with it. Nothing here throws:
 * a file can be full of damaged lines, and an exception for each one would take too long.
 *
 * Numbers are kept as they were written, so that data nobody interprets is returned unchanged.
 */
internal class JsonLineReader(private val text: String) {
    private var position = 0
    private var end = 0

    /** The fields of the object between two positions of the text. `null` if it is not a well-formed object. */
    fun read(from: Int, to: Int): Fields? {
        position = from
        end = to
        skipSpaces()
        val fields = Fields()
        if (!objectFields(0) { name, value -> fields.add(name, value) }) return null
        skipSpaces()
        return fields.takeIf { position == end }
    }

    /** Goes through an object, from its brace. The same name can be passed twice. */
    private inline fun objectFields(depth: Int, use: (String, JsonElement) -> Unit): Boolean {
        if (!skip('{')) return false
        skipSpaces()
        if (skip('}')) return true
        var count = 0
        while (true) {
            skipSpaces()
            val name = string() ?: return false
            if (++count > MOST_FIELDS) return false
            skipSpaces()
            if (!skip(':')) return false
            use(name, value(depth + 1) ?: return false)
            skipSpaces()
            if (skip('}')) return true
            if (!skip(',')) return false
        }
    }

    private fun value(depth: Int): JsonElement? {
        if (depth > DEEPEST) return null
        skipSpaces()
        if (position == end) return null
        return when (text[position]) {
            '"' -> string()?.let(::JsonPrimitive)
            '{' -> objectValue(depth)
            '[' -> arrayValue(depth)
            't' -> literal("true", TRUE)
            'f' -> literal("false", FALSE)
            'n' -> literal("null", JsonNull)
            else -> number()
        }
    }

    private fun objectValue(depth: Int): JsonElement? {
        val names = ArrayList<String>()
        val values = ArrayList<JsonElement>()
        val isRight = objectFields(depth) { name, value -> names += name; values += value }
        return if (isRight) NamedValues.of(names, values)?.let(::JsonObject) else null
    }

    private fun arrayValue(depth: Int): JsonElement? {
        val values = ArrayList<JsonElement>()
        position++
        skipSpaces()
        if (skip(']')) return JsonArray(values)
        while (true) {
            values += value(depth + 1) ?: return null
            skipSpaces()
            if (skip(']')) return JsonArray(values)
            if (!skip(',')) return null
        }
    }

    private fun string(): String? {
        if (!skip('"')) return null
        val from = position
        while (position < end) {
            val character = text[position]
            when {
                character == '"' -> return text.substring(from, position++)
                character == '\\' || character.isSurrogate() -> return rarerString(from)
                character.isControl -> return null
            }
            position++
        }
        return null
    }

    /** A string with something escaped, or with characters that take two places. */
    private fun rarerString(from: Int): String? {
        val string = StringBuilder().append(text, from, position)
        while (position < end) {
            val character = text[position++]
            when {
                character == '"' -> return string.toString().takeIf { it.hasWholeCharacters() }
                character == '\\' -> string.append(escaped() ?: return null)
                character.isControl -> return null
                else -> string.append(character)
            }
        }
        return null
    }

    private fun escaped(): Char? {
        if (position == end) return null
        return when (val character = text[position++]) {
            '"', '\\', '/' -> character
            'n' -> '\n'
            't' -> '\t'
            'r' -> '\r'
            'b' -> '\b'
            'f' -> '\u000C'
            'u' -> unicode()
            else -> null
        }
    }

    private fun unicode(): Char? {
        if (end - position < UNICODE_DIGITS) return null
        var code = 0
        repeat(UNICODE_DIGITS) {
            val digit = when (val character = text[position++]) {
                in '0'..'9' -> character - '0'
                in 'a'..'f' -> character - 'a' + 10
                in 'A'..'F' -> character - 'A' + 10
                else -> return null
            }
            code = code * 16 + digit
        }
        return code.toChar()
    }

    private fun number(): JsonElement? {
        val to = endOfNumber(text, position, end)
        if (to < 0) return null
        return JsonUnquotedLiteral(text.substring(position, to)).also { position = to }
    }

    private fun literal(name: String, value: JsonElement): JsonElement? {
        if (end - position < name.length || !text.startsWith(name, position)) return null
        position += name.length
        return value
    }

    private fun skip(character: Char): Boolean {
        if (position == end || text[position] != character) return false
        position++
        return true
    }

    private fun skipSpaces() {
        while (position < end) {
            val character = text[position]
            if (character != ' ' && character != '\t' && character != '\r') return
            position++
        }
    }

    private companion object {
        val TRUE = JsonPrimitive(true)
        val FALSE = JsonPrimitive(false)
    }
}

/** What has to be escaped inside a text. */
private val Char.isControl: Boolean get() = this < ' '

/** Where the JSON number that starts at a position ends, or -1 if there is none. */
private fun endOfNumber(text: String, from: Int, end: Int): Int {
    var n = from
    fun digits(): Boolean {
        val first = n
        while (n < end && text[n] in '0'..'9') n++
        return n > first
    }
    if (n < end && text[n] == '-') n++
    if (n < end && text[n] == '0') n++ else if (!digits()) return -1
    if (n < end && text[n] == '.') { n++; if (!digits()) return -1 }
    if (n < end && (text[n] == 'e' || text[n] == 'E')) {
        n++
        if (n < end && (text[n] == '+' || text[n] == '-')) n++
        if (!digits()) return -1
    }
    return n
}

/** Some characters take two places. Whether both halves of each one are there. */
internal fun String.hasWholeCharacters(): Boolean = indices.none { isHalfACharacter(it) }

private fun String.isHalfACharacter(n: Int): Boolean {
    val character = this[n]
    return when {
        !character.isSurrogate() -> false
        character.isHighSurrogate() -> n + 1 == length || !this[n + 1].isLowSurrogate()
        else -> n == 0 || !this[n - 1].isHighSurrogate()
    }
}

/** Writes a string in quotation marks. What cannot be saved in a file, half a character, is replaced. */
internal fun StringBuilder.appendQuoted(string: String) {
    append('"')
    var from = 0
    for (n in string.indices) {
        val character = string[n]
        // Nearly all of them are written as they are.
        if (!character.isControl && character != '"' && character != '\\' && !character.isSurrogate()) continue
        val replacement = when {
            character == '"' -> "\\\""
            character == '\\' -> "\\\\"
            character == '\n' -> "\\n"
            character == '\r' -> "\\r"
            character == '\t' -> "\\t"
            character == '\b' -> "\\b"
            character == '\u000C' -> "\\f"
            character.isControl -> "\\u" + character.code.toString(16).padStart(UNICODE_DIGITS, '0')
            string.isHalfACharacter(n) -> "\uFFFD"
            else -> continue
        }
        append(string, from, n).append(replacement)
        from = n + 1
    }
    append(string, from, string.length).append('"')
}

/** Writes any JSON value in one line. */
internal fun StringBuilder.appendJson(value: JsonElement) {
    when (value) {
        is JsonObject -> {
            append('{')
            value.entries.forEachIndexed { n, (name, own) ->
                if (n > 0) append(',')
                appendQuoted(name)
                append(':')
                appendJson(own)
            }
            append('}')
        }
        is JsonArray -> {
            append('[')
            value.forEachIndexed { n, own ->
                if (n > 0) append(',')
                appendJson(own)
            }
            append(']')
        }
        is JsonPrimitive -> if (value.isString) appendQuoted(value.content) else append(value.content)
    }
}

/** Whether a value built by a program can be written and read again. [depth] is how many others contain it. */
internal fun JsonElement.canBeRead(depth: Int): Boolean = depth <= DEEPEST && when (this) {
    is JsonObject -> size <= MOST_FIELDS && all { (name, own) -> name.hasWholeCharacters() && own.canBeRead(depth + 1) }
    is JsonArray -> all { it.canBeRead(depth + 1) }
    is JsonPrimitive -> isString || content == "true" || content == "false" || content == "null" ||
        content.isNotEmpty() && endOfNumber(content, 0, content.length) == content.length
}
