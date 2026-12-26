/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/. */

package retentiva.course

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.JsonUnquotedLiteral
import retentiva.textmap.textMap

/** The file is not well-formed JSON, and cannot be read any further. */
internal class MalformedJson(val line: Int, val says: String) : Exception(says)

/**
 * A place to look for while parsing. When the parser goes past it, it records the line and, if the object there has an
 * identifier, which one.
 */
internal class Bookmark {
    private val fields = textMap<Bookmark>()
    private val elements = mutableMapOf<Int, Bookmark>()
    var line: Int? = null
    var id: String? = null

    /** The one inside, for a field of an object or a position of a list. */
    operator fun get(step: Any): Bookmark? = if (step is Int) elements[step] else fields[step as String]

    fun add(step: Any): Bookmark = get(step) ?: Bookmark().also {
        if (step is Int) elements[step] = it else fields[step as String] = it
    }
}

/**
 * Parses JSON as strictly as a browser does. The parser of the serialization library is not used because it accepts
 * some things that are not JSON, such as `tru`, does not notice a field that appears twice, and explains errors by
 * quoting the text of the file.
 *
 * Numbers are kept as they were written, so that data nobody interprets is returned unchanged.
 */
internal class JsonParser(private val text: String, private val bookmarks: Bookmark? = null) {
    private var position = 0
    private var line = 1
    private var linesCountedUpTo = 0

    /**
     * Fields that appear twice in the same object, and the line of the second one. Only the last would count, so the
     * other would be lost.
     */
    val repeatedFields = mutableListOf<Pair<String, Int>>()

    fun parse(): JsonElement {
        if (text.startsWith(BYTE_ORDER_MARK)) position++
        skipSpaces()
        if (position == text.length) fail("The file is empty")
        val value = value(bookmarks, 0)
        skipSpaces()
        if (position < text.length) {
            fail("The course ends before this point, and this text is outside it. Is there an extra brace or bracket?")
        }
        return value
    }

    private fun value(bookmark: Bookmark?, depth: Int): JsonElement {
        if (depth > DEEPEST) fail("Too many objects and lists are nested inside one another")
        bookmark?.line = currentLine()
        return when (val character = character()) {
            '{' -> objectValue(bookmark, depth)
            '[' -> arrayValue(bookmark, depth)
            '"' -> JsonPrimitive(string())
            't' -> literal("true", JsonPrimitive(true))
            'f' -> literal("false", JsonPrimitive(false))
            'n' -> literal("null", JsonNull)
            '-', in '0'..'9' -> number()
            '}', ']' -> fail("A value is missing here, or there is an extra comma before it")
            ',' -> fail("There is an extra comma here")
            else -> notUnderstood(character)
        }
    }

    private fun objectValue(bookmark: Bookmark?, depth: Int): JsonElement {
        val fields = textMap<JsonElement>()
        position++
        skipSpaces()
        if (character() != '}') {
            while (true) {
                skipSpaces()
                if (character() == '}') fail("Remove the comma before this brace")
                if (character() != '"') fail("A field name is expected here, in straight quotation marks")
                val startsAt = currentLine()
                val field = string()
                if (fields[field] != null) repeatedFields += field to startsAt
                else if (fields.size == MOST_FIELDS) {
                    fail("An object cannot have more than $MOST_FIELDS fields. Use a list for anything that long")
                }
                skipSpaces()
                if (character() != ':') fail("A colon is missing after the field name")
                position++
                skipSpaces()
                fields[field] = value(bookmark?.get(field), depth + 1)
                if (!hasMore('}')) break
            }
        }
        position++
        bookmark?.id = fields["id"].asText
        return JsonObject(ByText(fields))
    }

    private fun arrayValue(bookmark: Bookmark?, depth: Int): JsonElement {
        val values = mutableListOf<JsonElement>()
        position++
        skipSpaces()
        if (character() != ']') {
            while (true) {
                skipSpaces()
                if (character() == ']') fail("Remove the comma before this bracket")
                values += value(bookmark?.get(values.size), depth + 1)
                if (!hasMore(']')) break
            }
        }
        position++
        return JsonArray(values)
    }

    /** After each value comes a comma and another value, or the end. */
    private fun hasMore(end: Char): Boolean {
        skipSpaces()
        return when (character()) {
            ',' -> { position++; true }
            end -> false
            '}', ']' -> fail("There is a ${character()} here, but what is open needs a $end to close it")
            else ->
                fail("A comma is missing before this, or a misplaced quotation mark has cut the text short")
        }
    }

    private fun string(): String {
        position++
        var from = position
        var pieces: StringBuilder? = null
        var hasHalves = false
        while (true) {
            val character = if (position < text.length) text[position] else fail("A closing quotation mark is missing")
            when {
                character == '"' -> {
                    val rest = text.substring(from, position++)
                    val whole = pieces?.append(rest)?.toString() ?: rest
                    if (pieces != null || hasHalves) requireWholeCharacters(whole)
                    return whole
                }
                character == '\\' -> {
                    val soFar = (pieces ?: StringBuilder().also { pieces = it }).append(text, from, position)
                    position++
                    soFar.append(escaped())
                    from = position
                }
                character == '\n' || character == '\r' ->
                    fail("The line ends before the closing quotation mark. Inside text, write a line break as \\n")
                character < ' ' ->
                    fail("There is an invisible character inside text, such as a tab. Write a tab as \\t")
                else -> { hasHalves = hasHalves || character.isSurrogate(); position++ }
            }
        }
    }

    /**
     * Some characters are written as two numbers. With only one of them, there is nothing that can be saved in a file.
     */
    private fun requireWholeCharacters(string: String) {
        for (n in string.indices) {
            val isAlone =
                if (string[n].isHighSurrogate()) string.getOrNull(n + 1)?.isLowSurrogate() != true
                else string[n].isLowSurrogate() && string.getOrNull(n - 1)?.isHighSurrogate() != true
            if (isAlone) {
                fail(
                    "There is only half of a character here. Add the other half, or type the character itself",
                )
            }
        }
    }

    private fun escaped(): Char {
        val character = if (position < text.length) text[position++] else fail("A closing quotation mark is missing")
        return when (character) {
            '"', '\\', '/' -> character
            'n' -> '\n'
            't' -> '\t'
            'r' -> '\r'
            'b' -> '\b'
            'f' -> '\u000C'
            'u' -> {
                val digits = text.substring(position, minOf(position + UNICODE_DIGITS, text.length))
                val isRight = digits.length == UNICODE_DIGITS &&
                    digits.all { it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' }
                if (!isRight) fail("\\u must be followed by four hexadecimal digits")
                position += UNICODE_DIGITS
                digits.toInt(16).toChar()
            }
            else ->
                fail(
                    "Only these characters can follow a backslash: \" \\ / n t r b f u. " +
                        "To write a backslash, type it twice",
                )
        }
    }

    private fun number(): JsonElement {
        val from = position
        fun digits() {
            if (position >= text.length || text[position] !in '0'..'9') fail("This number is not written correctly")
            while (position < text.length && text[position] in '0'..'9') position++
        }
        if (text[position] == '-') position++
        if (position < text.length && text[position] == '0') position++ else digits()
        if (position < text.length && text[position] in '0'..'9') {
            fail("A number cannot start with 0. If it is a code, put it in quotation marks")
        }
        if (position < text.length && text[position] == '.') { position++; digits() }
        if (position < text.length && (text[position] == 'e' || text[position] == 'E')) {
            position++
            if (position < text.length && (text[position] == '+' || text[position] == '-')) position++
            digits()
        }
        return JsonUnquotedLiteral(text.substring(from, position))
    }

    private fun literal(name: String, value: JsonElement): JsonElement {
        if (!text.startsWith(name, position)) notUnderstood(character())
        position += name.length
        return value
    }

    private fun skipSpaces() {
        while (position < text.length && text[position] in SPACES) position++
    }

    private fun character(): Char =
        if (position < text.length) text[position]
        else fail("The file ends too soon: a brace or bracket was never closed")

    private fun notUnderstood(character: Char): Nothing = fail(
        when (character) {
            '“', '”', '«', '»', '\'' -> "Use straight quotation marks, like this one: \""
            '/', '#' -> "A course cannot contain comments"
            else -> "This cannot be understood. If it is text, put it in quotation marks"
        },
    )

    /** Lines are counted only when they are needed. */
    private fun currentLine(): Int {
        while (linesCountedUpTo < position) if (text[linesCountedUpTo++] == '\n') line++
        return line
    }

    private fun fail(says: String): Nothing = throw MalformedJson(currentLine(), says)

    private companion object {
        const val BYTE_ORDER_MARK = "\uFEFF"
        const val UNICODE_DIGITS = 4
        const val SPACES = " \n\r\t"

        /** No real course comes close. It keeps a hostile file from exhausting the stack. */
        const val DEEPEST = 200

        /**
         * The reader is not slowed down by names chosen on purpose to be stored in the same place, but writing a course
         * back builds tables of Kotlin, which in JavaScript are. With this limit that only makes it a little slower.
         * Besides, the limit is part of the format.
         */
        const val MOST_FIELDS = 1000
    }
}

internal val JsonElement?.asText: String? get() = (this as? JsonPrimitive)?.takeIf { it.isString }?.content
