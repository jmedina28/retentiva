/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/. */

package retentiva.course

/** A text file already decoded, and how it was encoded, in case the person needs to know. */
class DecodedText(val text: String, val encoding: String)

/**
 * Decodes a text file when nobody says how it was encoded. A spreadsheet program can save the same sheet as
 * Windows-1252, UTF-8 or UTF-16. A text with accents in Windows-1252 is almost never valid UTF-8, so the two are not
 * confused.
 *
 * `null` if it is none of the three.
 */
fun decodeText(bytes: ByteArray): DecodedText? = when {
    bytes.startsWith(0xFF, 0xFE) -> DecodedText(fromUtf16(bytes, lowByte = 0), "UTF-16")
    bytes.startsWith(0xFE, 0xFF) -> DecodedText(fromUtf16(bytes, lowByte = 1), "UTF-16")
    else -> try {
        val start = if (bytes.startsWith(0xEF, 0xBB, 0xBF)) 3 else 0
        DecodedText(bytes.decodeToString(start, bytes.size, throwOnInvalidSequence = true), "UTF-8")
    } catch (_: CharacterCodingException) {
        fromWindows1252(bytes)?.let { DecodedText(it, "Windows-1252") }
    }
}

private fun ByteArray.startsWith(vararg bytes: Int) =
    size >= bytes.size && bytes.indices.all { this[it].toInt() and 0xFF == bytes[it] }

private fun fromUtf16(bytes: ByteArray, lowByte: Int): String = buildString(bytes.size / 2) {
    for (n in 2 until bytes.size - 1 step 2) {
        val low = bytes[n + lowByte].toInt() and 0xFF
        val high = bytes[n + 1 - lowByte].toInt() and 0xFF
        append((low or (high shl 8)).toChar())
    }
}

private fun fromWindows1252(bytes: ByteArray): String? {
    val text = StringBuilder(bytes.size)
    for (byte in bytes) {
        val code = byte.toInt() and 0xFF
        // Five codes are not a character. If one of them appears, the file is something else.
        if (code in UNDEFINED) return null
        text.append(if (code in 0x80..0x9F) FROM_80_TO_9F[code - 0x80] else code.toChar())
    }
    return text.toString()
}

private val UNDEFINED = listOf(0x81, 0x8D, 0x8F, 0x90, 0x9D)

/**
 * What Windows-1252 has from 0x80 to 0x9F, with a question mark for [UNDEFINED]. The rest matches the first 256
 * characters of Unicode.
 */
private const val FROM_80_TO_9F = "€?‚ƒ„…†‡ˆ‰Š‹Œ?Ž??‘’“”•–—˜™š›œ?žŸ"
