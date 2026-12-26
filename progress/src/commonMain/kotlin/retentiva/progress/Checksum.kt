/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/. */

package retentiva.progress

import retentiva.textmap.EngineInternal

/** The polynomial of gzip and PNG, with its bits reversed. */
private const val POLYNOMIAL = 0xEDB88320.toInt()
private const val BITS_OF_A_BYTE = 8
private const val HEXADECIMAL_DIGITS = 8

private val TABLE = IntArray(256) { byte ->
    var value = byte
    repeat(BITS_OF_A_BYTE) { value = if (value and 1 != 0) (value ushr 1) xor POLYNOMIAL else value ushr 1 }
    value
}

/**
 * The CRC-32 of some lines of text: that of their bytes in UTF-8, each line followed by a line feed. It is computed
 * from the characters, without converting the text first.
 */
@EngineInternal
class Checksum(
    /** Where it was left. It can go on from here later. */
    var state: Int = START,
) {

    /** Adds the line between two positions of a text, and a line feed. */
    fun addLine(text: String, from: Int = 0, to: Int = text.length) {
        var n = from
        while (n < to) {
            val character = text[n++]
            val code = character.code
            when {
                code < 0x80 -> add(code)
                code < 0x800 -> {
                    add(0xC0 or (code shr 6))
                    addContinuation(code)
                }
                character.isHighSurrogate() && n < to && text[n].isLowSurrogate() -> {
                    val whole = 0x10000 + ((code - 0xD800) shl 10) + (text[n++].code - 0xDC00)
                    add(0xF0 or (whole shr 18))
                    addContinuation(whole shr 12)
                    addContinuation(whole shr 6)
                    addContinuation(whole)
                }
                else -> {
                    // Half a character cannot be saved in a file, and this is what is saved in its place.
                    val saved = if (character.isSurrogate()) 0xFFFD else code
                    add(0xE0 or (saved shr 12))
                    addContinuation(saved shr 6)
                    addContinuation(saved)
                }
            }
        }
        add('\n'.code)
    }

    private fun addContinuation(bits: Int) = add(0x80 or (bits and 0x3F))

    private fun add(byte: Int) {
        state = TABLE[(state xor byte) and 0xFF] xor (state ushr BITS_OF_A_BYTE)
    }

    /** Eight hexadecimal digits in lowercase. */
    override fun toString(): String {
        val value = state.inv()
        return buildString(HEXADECIMAL_DIGITS) {
            for (n in HEXADECIMAL_DIGITS - 1 downTo 0) append("0123456789abcdef"[(value ushr (4 * n)) and 0xF])
        }
    }

    companion object {
        /** Before the first line. */
        const val START: Int = -1
    }
}
