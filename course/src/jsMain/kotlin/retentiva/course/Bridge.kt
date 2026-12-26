/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/. */

@file:JsExport

package retentiva.course

/*
 * What a JavaScript program sees. Kotlin lists and enums would reach it as classes of their own, so here they become
 * arrays and strings.
 *
 * Reading takes a time proportional to the size of the course, also when its names were chosen on purpose to slow it
 * down. Writing back `extra` and `overrides` with such names costs more, though no more than the limit of fields of an
 * object allows. Whoever opens courses made by strangers should still do it in a worker, which can be stopped.
 */

/** A file of a course: its path from the folder of the course, such as `items/unit-1.json`, and its text. */
external interface CourseFile {
    val name: String
    val text: String
}

/** A file whose text could not be obtained, and why. */
external interface UnreadableFile {
    val name: String
    val reason: String
}

class PlainProblem internal constructor(
    val kind: String,
    val file: String,
    val line: Int?,
    val part: String,
    val id: String?,
    val field: String,
    val path: Array<Any>,
    val message: String,
)

/** Where something happens. In a spreadsheet, [part] is `row` and [line] is its number. */
class PlainPlace internal constructor(
    val file: String,
    val line: Int?,
    val part: String,
    val id: String?,
    val field: String,
)

/** The three texts are in English. An app in another language can write its own from [kind]. */
class PlainWarning internal constructor(
    val kind: String,
    val description: String,
    val reason: String,
    val support: String,
    val count: Int,
    val outOf: Int,
    val isWidespread: Boolean,
    val places: Array<PlainPlace>,
)

/** A course that has been read, with or without problems. */
class CourseSource private constructor(private val result: ReadResult) {
    /** The course itself, for the other modules. `null` if part of it could not be understood. */
    @JsExport.Ignore
    val course: Course? get() = result.course

    fun validate(forPublication: Boolean): Array<PlainProblem> = plain(validate(result, forPublication))

    fun compareWith(published: CourseSource): Array<PlainProblem> {
        val before = requireNotNull(published.result.course) { "The published course has problems" }
        return plain(compareWithPublished(result, before))
    }

    /** With the [published] version, it also warns about answers that seem to have moved to another row. */
    fun warnings(published: CourseSource? = null): Array<PlainWarning> =
        findWarnings(result, published?.result?.course).map { warning ->
            PlainWarning(
                warning.kind.name,
                warning.kind.description,
                warning.kind.reason,
                warning.kind.support,
                warning.count,
                warning.outOf,
                warning.isWidespread,
                warning.locations.map { PlainPlace(it.file, it.line, it.part, it.id, it.field) }.toTypedArray(),
            )
        }.toTypedArray()

    /** The course in a single JSON text. */
    fun write(): String =
        writeCourse(requireNotNull(result.course) { "The course has problems, and cannot be written" })

    companion object {
        /**
         * Reads a course that is all in one file. [mediaFiles] are the names of its images and recordings, if known.
         * They are given from inside the folder `media/`: `map.webp`.
         */
        @JsStatic
        fun fromFile(text: String, mediaFiles: Array<String>? = null): CourseSource =
            CourseSource(readCourse(requireText(text, "The course"), mediaFiles = names(mediaFiles)))

        /**
         * Reads a course spread over the files of a folder: `[{ name: "course.json", text: "..." }]`. The names in
         * [mediaFiles] are the only ones that are given from inside `media/`: `map.webp`.
         */
        @JsStatic
        fun fromFolder(
            files: Array<CourseFile>,
            mediaFiles: Array<String>? = null,
            unreadable: Array<UnreadableFile>? = null,
        ): CourseSource {
            val texts = byName(files, "files") { it.name to it.text }
            val reasons = byName(unreadable ?: emptyArray(), "unreadable") { it.name to it.reason }
            return CourseSource(readCourseFolder(texts, names(mediaFiles), reasons))
        }

        /** Reads a spreadsheet saved as CSV. [fileName] names the course if the sheet does not. */
        @JsStatic
        fun fromSpreadsheet(text: String, fileName: String): CourseSource =
            CourseSource(
                readSpreadsheet(requireText(text, "The sheet"), requireText(fileName, "The name of the sheet")),
            )
    }
}

/** The same sheet with an identifier for every question, or `null` if it has a problem that must be fixed first. */
@JsName("addIdentifiers")
fun addIdentifiersToSheet(text: String, fileName: String): String? =
    addIdentifiers(requireText(text, "The sheet"), requireText(fileName, "The name of the sheet"))

private fun names(mediaFiles: Array<String>?): Set<String>? {
    if (mediaFiles == null) return null
    require(isArray(mediaFiles)) { "\"mediaFiles\" must be an array of names" }
    return mediaFiles.mapIndexed { n, name -> requireText(name, "The name at position $n of \"mediaFiles\"") }
        .toTextSet()
}

private fun isArray(value: dynamic): Boolean = js("Array.isArray(value)") as Boolean

/** JavaScript does not check what a function receives, and a file that is lost in silence looks like a wrong course. */
private fun <T> byName(files: Array<T>, what: String, nameAndText: (T) -> Pair<String, String>): Map<String, String> {
    require(isArray(files)) { "\"$what\" must be an array of objects" }
    val pairs = files.mapIndexed { n, file ->
        requireNotNull(file) { "\"$what\" has nothing at position $n" }
        val (name, text) = nameAndText(file)
        requireText(name, "The name at position $n of \"$what\"") to requireText(text, "What goes with \"$name\"")
    }
    val repeated = pairs.map { it.first }.repeated().firstOrNull()
    require(repeated == null) { "\"${pairs[repeated!!].first}\" is twice in \"$what\"" }
    return pairs.associateByText({ it.first }) { it.second }
}

private fun requireText(value: String, what: String): String {
    require(jsTypeOf(value) == "string") { "$what must be a string" }
    return value
}

private fun plain(problems: List<Problem>) = problems.map { (kind, location, message) ->
    PlainProblem(
        kind.name,
        location.file,
        location.line,
        location.part,
        location.id,
        location.field,
        location.path.toTypedArray(),
        message,
    )
}.toTypedArray()
