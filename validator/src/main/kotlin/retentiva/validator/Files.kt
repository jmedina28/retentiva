/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/. */

package retentiva.validator

import retentiva.course.DecodedText
import retentiva.course.MAIN_FILE
import retentiva.course.MEDIA_FOLDER
import retentiva.course.ReadResult
import retentiva.course.decodeText
import retentiva.course.isCourseFile
import retentiva.course.readCourse
import retentiva.course.readCourseFolder
import retentiva.course.readSpreadsheet
import java.io.File
import java.io.IOException
import java.io.InputStream

/**
 * Something that prevents the program from even starting: a file that does not exist or cannot be read, or an
 * incomplete command.
 */
internal class CannotStart(message: String) : Exception(message)

/** What was opened, and what the person should know about it even if it is not a problem. */
internal class Opened(val result: ReadResult, val name: String, val spreadsheet: String?, val remark: String?)

internal const val DASH = "-"
private const val UTF_8 = "UTF-8"

/** Opens a course in any of its forms: a file, a folder, a spreadsheet or the standard input. */
internal fun open(path: String, input: InputStream): Opened {
    if (path == DASH) return fromBytes(input.readBytes(), "standard input", mediaFiles = null)
    // With its full path, so that `.` has a name.
    val file = File(path).absoluteFile.normalize()
    return when {
        !file.exists() -> throw CannotStart("\"$path\" does not exist")
        file.isDirectory -> Opened(readFolder(file), file.name, null, null)
        file.extension.lowercase() in listOf("xlsx", "xls", "ods") ->
            throw CannotStart(
                "\"${file.name}\" must be saved as CSV first. " +
                    "In Excel: File, Save As, and the type \"CSV UTF-8 (Comma delimited)\"",
            )
        else -> {
            val bytes = readOrNull(file) ?: throw CannotStart("\"$path\": $CANNOT_BE_READ")
            // A course in a single file may have its images anywhere. They are looked for only if there is a folder for
            // them next to it.
            val hasMedia = File(file.parentFile, MEDIA_FOLDER).isDirectory
            fromBytes(bytes, file.name, if (hasMedia) mediaFiles(file.parentFile) else null)
        }
    }
}

/** What a file has, or `null` if the system does not let it be read. */
private fun readOrNull(file: File): ByteArray? = try {
    file.readBytes()
} catch (_: IOException) {
    null
}

private const val CANNOT_BE_READ = "It cannot be read. Is it open in another program?"

private fun fromBytes(bytes: ByteArray, name: String, mediaFiles: Set<String>?): Opened {
    val decoded = decodeText(bytes) ?: throw CannotStart("\"$name\" is not a text file")
    // A course starts with a brace. Anything else is a spreadsheet.
    val extension = name.substringAfterLast('.', "").lowercase()
    val start = decoded.text.trimStart('\uFEFF', ' ', '\n', '\r', '\t').firstOrNull()
    val isCourse = extension == "json" || extension !in listOf("csv", "tsv", "txt") && start in listOf('{', '[')
    if (isCourse) return Opened(readCourse(requireUtf8(decoded, name), name, mediaFiles), name, null, null)
    val remark =
        if (decoded.encoding == UTF_8) null
        else "It was saved as ${decoded.encoding}. If an accent looks wrong, save it as \"CSV UTF-8\""
    return Opened(readSpreadsheet(decoded.text, name), name, decoded.text, remark)
}

private fun requireUtf8(decoded: DecodedText, name: String): String {
    if (decoded.encoding != UTF_8) throw CannotStart("\"$name\": ${notUtf8(decoded)}")
    return decoded.text
}

private fun notUtf8(decoded: DecodedText) =
    "It is saved as ${decoded.encoding}, and it must be UTF-8. In Notepad: File, Save as, and Encoding, UTF-8"

/** Only the JSON files. Whatever else is there, such as drafts or a `README`, has nothing to do with the course. */
private fun readFolder(folder: File): ReadResult {
    val files = folder.walk()
        .onEnter { it == folder || !it.name.startsWith(".") && it != File(folder, MEDIA_FOLDER) }
        .filter { it.isFile && !it.name.startsWith(".") && it.extension.equals("json", ignoreCase = true) }
    val texts = mutableMapOf<String, String>()
    val unreadable = mutableMapOf<String, String>()
    for (file in files) {
        val name = file.relativeTo(folder).invariantSeparatorsPath
        if (!isCourseFile(name)) {
            // It is out of place, and that is all there is to say about it.
            texts[name] = ""
            continue
        }
        val bytes = readOrNull(file)
        val decoded = bytes?.let(::decodeText)
        when {
            bytes == null -> unreadable[name] = CANNOT_BE_READ
            decoded == null -> unreadable[name] = "It is not a text file"
            decoded.encoding != UTF_8 -> unreadable[name] = notUtf8(decoded)
            else -> texts[name] = decoded.text
        }
    }
    if (texts.isEmpty() && unreadable.isEmpty()) {
        throw CannotStart("There is no course in \"${folder.name}\": \"$MAIN_FILE\" is missing")
    }
    return readCourseFolder(texts, mediaFiles(folder), unreadable)
}

private fun mediaFiles(folder: File): Set<String> {
    val media = File(folder, MEDIA_FOLDER)
    return media.walk().filter { it.isFile }.map { it.relativeTo(media).invariantSeparatorsPath }.toSet()
}
