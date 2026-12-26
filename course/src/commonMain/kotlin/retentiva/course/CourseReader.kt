/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/. */

package retentiva.course

import kotlinx.serialization.descriptors.SerialDescriptor
import kotlinx.serialization.descriptors.elementNames
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/** The file that identifies the course, when the course is a folder. */
const val MAIN_FILE = "course.json"

/** Where images and audio go. */
const val MEDIA_FOLDER = "media"

/** The lists of a course that can be spread over the files of a folder with their name. */
private val LISTS_IN_FOLDERS = listOf("readings", "items", "exercises")

private const val JSON_EXTENSION = ".json"
private const val FORMAT = 1
private const val EXERCISES = "exercises"
private const val STUDY_PLAN = "studyPlan"

/** The lists of the study plan. They are read one element at a time, like those of the course. */
private val LISTS_IN_THE_PLAN = listOf("activities", "phases")

/** The lists of the course itself. */
private val LISTS = ONE_OF.keys - LISTS_IN_THE_PLAN.toSet()

private val json = Json {
    prettyPrint = true
    prettyPrintIndent = "  "
    classDiscriminator = TYPE
    explicitNulls = false
    // No field has a second name. Otherwise the library looks for one each time that a field is absent.
    useAlternativeNames = false
}

/**
 * Reads a course that is all in one file. [fileName] is only used to say where each problem is. [mediaFiles] are the
 * names of the images and recordings that exist, if they are known: those that are missing are then reported. They are
 * given from inside the folder `media/`, like in the course: `map.webp` and not `media/map.webp`.
 */
fun readCourse(text: String, fileName: String = MAIN_FILE, mediaFiles: Set<String>? = null): ReadResult =
    CourseReader(mapOf(fileName to text), fileName, mediaFiles).read()

/**
 * Reads a course spread over a folder. Each name includes the path from that folder, with `/`: `items/unit-1.json`.
 * Files are read in order, and `unit-2` comes before `unit-10`. Those that are not JSON are ignored, and a JSON file
 * that is out of place is a problem. In [unreadable] go the files whose text could not be obtained, each one with the
 * reason. The names in [mediaFiles] are the only ones that are given from inside `media/`: `map.webp`.
 */
fun readCourseFolder(
    files: Map<String, String>,
    mediaFiles: Set<String>? = null,
    unreadable: Map<String, String> = emptyMap(),
): ReadResult = CourseReader(files, MAIN_FILE, mediaFiles, unreadable).read()

/** Whether a file of the folder is one of those that hold the course, according to its path. */
fun isCourseFile(path: String): Boolean = path == MAIN_FILE || isInAListFolder(path) && isJson(path)

private fun isInAListFolder(path: String) = '/' in path && path.substringBefore('/') in LISTS_IN_FOLDERS

private fun isJson(path: String) = path.endsWith(JSON_EXTENSION, ignoreCase = true)

/** A course built by a program, read as if it came from a file. The same rules apply to it, but it has no lines. */
internal fun readBuilt(course: Course): ReadResult {
    val files = mapOf(NO_FILE to writeCourse(course))
    val locate = { places: List<Place> -> locate(places, files).map { it.copy(line = null) } }
    return CourseReader(files, NO_FILE, mediaFiles = null, locate = locate).read()
}

private const val NO_FILE = ""

/** The course as JSON, in a single text that [readCourse] can read. */
// Straight to text: a tree of the whole course takes longer to build than the text to write.
fun writeCourse(course: Course): String = json.encodeToString(Course.serializer(), course) + "\n"

private fun write(value: JsonElement): String = json.encodeToString(JsonElement.serializer(), value) + "\n"

/** The stretch of a list that is in one file. */
internal class Stretch(val file: String, val list: String, val size: Int)

/** Something without the right shape. It is kept in order not to report as well that it does not exist. */
internal class Broken(private val value: JsonElement, val place: Place) {
    fun text(field: String): String? = (value as? JsonObject)?.get(field).asText
}

/** The outcome of reading a course: the course itself if it is well written and, if not, what is wrong. */
class ReadResult internal constructor(
    /** What was understood. If something is wrong it is incomplete, and only good for finding more problems. */
    internal val understood: Course,
    internal val findings: List<Finding>,
    /** Where each element of each list came from. */
    internal val places: Map<String, List<Place>>,
    internal val broken: Map<String, List<Broken>>,
    /** Whether the file that identifies the course could be read, and its format is known. */
    internal val isIdentified: Boolean,
    /** Whether every file could be read. If not, what seems to be missing may be in one that could not. */
    internal val isWhole: Boolean,
    internal val mediaFiles: Set<String>?,
    /** The file that identifies the course. Empty if it did not come from a file. */
    internal val mainFile: String,
    private val stretches: List<Stretch>,
    internal val locate: (List<Place>) -> List<Location>,
    /** What was noticed while reading, and is not a problem. */
    internal val earlyWarnings: List<Warning> = emptyList(),
    /** Whether it was a spreadsheet, where some things are done in another way. */
    internal val isSpreadsheet: Boolean = false,
) {
    /**
     * `null` if something does not have the right shape. Having it does not mean that everything is consistent:
     * [validate] says so.
     */
    val course: Course? get() = understood.takeIf { findings.isEmpty() }

    /** What does not have the right shape. */
    val problems: List<Problem> by lazy { problemsFrom(findings) }

    internal fun place(list: String, index: Int): Place =
        places[list]?.getOrNull(index) ?: Place(mainFile, listOf(list, index))

    /**
     * The course in its files again, each element in its own. A spreadsheet cannot be written back like this: use
     * [writeCourse] to get the course as JSON, and [addIdentifiers] to get the sheet with its identifiers.
     */
    fun write(): Map<String, String> {
        check(!isSpreadsheet) { "This course came from a spreadsheet. Use writeCourse to get it as JSON" }
        val understood = checkNotNull(course) { "A course that was not fully understood cannot be written" }
        val whole = json.encodeToJsonElement(Course.serializer(), understood) as JsonObject
        val main = whole.toMutableMap()
        val files = mutableListOf<Pair<String, String>>()
        for (list in stretches.map { it.list }.toSet()) {
            var from = 0
            val elements = whole[list] as? JsonArray ?: JsonArray(emptyList())
            main -= list
            for (stretch in stretches.filter { it.list == list }) {
                val own = JsonArray(elements.subList(from, from + stretch.size))
                from += stretch.size
                if (stretch.file == mainFile) main[list] = own else files += stretch.file to write(own)
            }
        }
        val inOrder = Course.serializer().descriptor.elementNames.filter { it in main }.associateWith(main::getValue)
        val all = listOf(mainFile to write(JsonObject(inOrder))) + files
        return all.associateByText({ it.first }) { it.second }
    }
}

private class CourseReader(
    private val files: Map<String, String>,
    private val mainFile: String,
    private val mediaFiles: Set<String>?,
    private val unreadable: Map<String, String> = emptyMap(),
    private val locate: (List<Place>) -> List<Location> = { locate(it, files) },
) {
    private val findings = mutableListOf<Finding>()
    private val shape: SerialDescriptor = Course.serializer().descriptor
    private val good = mutableMapOf<String, MutableList<JsonElement>>()
    private val places = mutableMapOf<String, MutableList<Place>>()
    private val broken = mutableMapOf<String, MutableList<Broken>>()
    private val stretches = mutableListOf<Stretch>()
    private val otherFields = mutableMapOf<String, JsonElement>()
    private var isIdentified = false
    private var isWhole = true
    private var newerFormat: Int? = null

    fun read(): ReadResult {
        for ((file, reason) in unreadable) {
            isWhole = false
            report(ProblemKind.FILE, Place(file), reason)
        }
        if (mainFile in files) open(mainFile)?.let(::readMain)
        else if (mainFile !in unreadable) {
            isWhole = false
            val message = "\"$mainFile\" is missing. It is the file that identifies the course"
            report(ProblemKind.FILE, Place(mainFile), message)
        }
        for (file in files.keys.filter { it != mainFile }.sortedWith(NaturalOrder)) partFile(file)
        // Nothing else is said about a newer format: what looks like a problem here may be something not known yet.
        newerFormat?.let {
            isIdentified = false
            isWhole = false
            good.clear()
            broken.clear()
            otherFields.clear()
            val message = "It uses format $it, which is newer than this program. Update the program to read it"
            return result(listOf(Finding(ProblemKind.WRONG_VALUE, Place(mainFile, listOf("format")), message)))
        }
        for (list in LISTS) requireList(list)
        return result(findings)
    }

    private fun requireList(list: String) {
        val place = Place(mainFile, listOf(list))
        if (list !in good) {
            if (isWhole && !shape.isElementOptional(shape.getElementIndex(list))) {
                report(ProblemKind.MISSING_FIELD, place, "\"$list\" is required, and it is missing")
            }
        } else if (list == EXERCISES && good.getValue(list).isEmpty() && list !in broken) {
            report(ProblemKind.WRONG_VALUE, place, "The list cannot be empty")
        }
    }

    private fun result(findings: List<Finding>): ReadResult {
        val nothing = JsonArray(emptyList())
        val defaults = mapOf(
            "format" to JsonPrimitive(FORMAT),
            "id" to JsonPrimitive(""),
            "name" to JsonPrimitive(""),
            "items" to nothing,
            EXERCISES to nothing,
        )
        val fields = defaults + otherFields + good.mapValues { JsonArray(it.value) }
        val understood = json.decodeFromJsonElement(Course.serializer(), JsonObject(fields))
        return ReadResult(
            understood, findings, places, broken, isIdentified, isWhole, mediaFiles, mainFile, stretches, locate,
        )
    }

    private fun report(kind: ProblemKind, place: Place, message: String) {
        findings += Finding(kind, place, message)
    }

    private fun open(file: String): JsonElement? {
        val parser = JsonParser(files.getValue(file))
        return try {
            parser.parse().also {
                for ((field, line) in parser.repeatedFields) {
                    report(
                        ProblemKind.REPEATED_FIELD,
                        Place(file, line = line),
                        "\"$field\" appears twice. Only the last one would count, and the other would be lost",
                    )
                }
            }
        } catch (e: MalformedJson) {
            isWhole = false
            report(ProblemKind.MALFORMED, Place(file, line = e.line), e.says)
            null
        }
    }

    private fun readMain(value: JsonElement) {
        if (value !is JsonObject) {
            isWhole = false
            return report(
                ProblemKind.WRONG_VALUE,
                Place(mainFile),
                "A course must be an object, so it starts with a brace",
            )
        }
        isIdentified = true
        val checker = ShapeChecker { kind, path, message -> report(kind, Place(mainFile, path), message) }
        checker.reportUnknownFields(value, shape, emptyList(), "A course")
        for (n in 0 until shape.elementsCount) {
            val field = shape.getElementName(n)
            val own = value[field]
            when {
                field in LISTS -> if (own != null) list(mainFile, field, listOf(field), own)
                field == STUDY_PLAN -> if (own != null) otherFields[field] = studyPlan(own, checker)
                own == null ->
                    if (!shape.isElementOptional(n)) {
                        report(
                            ProblemKind.MISSING_FIELD,
                            Place(mainFile, listOf(field)),
                            "\"$field\" is required, and it is missing",
                        )
                    }
                checker.fits(own, shape.getElementDescriptor(n), listOf(field), shape.getElementAnnotations(n)) ->
                    otherFields[field] = own
            }
        }
        val format = otherFields["format"]?.asWhole ?: return
        if (format > FORMAT) newerFormat = format
        if (format < FORMAT) {
            report(
                ProblemKind.WRONG_VALUE,
                Place(mainFile, listOf("format")),
                "Must be $FORMAT, the only format there is",
            )
        }
    }

    /** The part of the plan that is right. What is wrong in an activity does not hide what is wrong in the others. */
    private fun studyPlan(value: JsonElement, checker: ShapeChecker): JsonElement {
        val plan = shape.getElementDescriptor(shape.getElementIndex(STUDY_PLAN))
        if (value !is JsonObject) {
            checker.fits(value, plan, listOf(STUDY_PLAN))
            // Nobody knows which activities there are.
            broken.getOrPut("activities") { mutableListOf() } += Broken(value, Place(mainFile, listOf(STUDY_PLAN)))
            return JsonObject(emptyMap())
        }
        checker.reportUnknownFields(value, plan, listOf(STUDY_PLAN), "The study plan")
        val lists = LISTS_IN_THE_PLAN.filter { it in value }.associateWith { list ->
            val path = listOf(STUDY_PLAN, list)
            val shapeOfList = plan.getElementDescriptor(plan.getElementIndex(list))
            val own = value.getValue(list)
            if (own is JsonArray) JsonArray(elements(mainFile, list, path, own, shapeOfList.getElementDescriptor(0)))
            else {
                checker.fits(own, shapeOfList, path)
                broken.getOrPut(list) { mutableListOf() } += Broken(own, Place(mainFile, path))
                JsonArray(emptyList())
            }
        }
        return JsonObject(lists)
    }

    /** A file in one of the folders, such as `items/unit-1.json`. It holds a list, and its folder says of what. */
    private fun partFile(file: String) {
        when {
            // Drafts, scripts and images are not part of the course.
            !isJson(file) || file.startsWith("$MEDIA_FOLDER/") -> return
            isInAListFolder(file) -> {
                val list = file.substringBefore('/')
                open(file)?.let { list(file, list, emptyList(), it) }
            }
            else -> {
                // It may be a folder with a typo in its name. What it holds is not reported as missing too.
                isWhole = false
                val folders = LISTS_IN_FOLDERS.dropLast(1).joinToString() + " and " + LISTS_IN_FOLDERS.last()
                val message =
                    "This JSON file is out of place. A course keeps its JSON in \"$mainFile\" and in the " +
                        "folders $folders"
                report(ProblemKind.FILE, Place(file), message)
            }
        }
    }

    private fun list(file: String, list: String, path: List<Any>, value: JsonElement) {
        if (value !is JsonArray) {
            isWhole = false
            return report(ProblemKind.WRONG_VALUE, Place(file, path), "Must be a list of $list, in brackets")
        }
        val element = shape.getElementDescriptor(shape.getElementIndex(list)).getElementDescriptor(0)
        good.getOrPut(list) { mutableListOf() } += elements(file, list, path, value, element)
        stretches += Stretch(file, list, value.size)
    }

    /** The elements with the right [shape]. It records where each one is, and which ones are wrong. */
    private fun elements(
        file: String,
        list: String,
        path: List<Any>,
        value: JsonArray,
        shape: SerialDescriptor,
    ): List<JsonElement> {
        val checker = ShapeChecker { kind, at, message -> report(kind, Place(file, at), message) }
        return value.filterIndexed { n, one ->
            val place = Place(file, path + n)
            val isRight = checker.fits(one, shape, place.path)
            if (isRight) places.getOrPut(list) { mutableListOf() } += place
            else broken.getOrPut(list) { mutableListOf() } += Broken(one, place)
            isRight
        }
    }
}

/** Compares names as a person would: `unit-2` comes before `unit-10`. */
internal object NaturalOrder : Comparator<String> {
    override fun compare(a: String, b: String): Int {
        var i = 0
        var j = 0
        while (i < a.length && j < b.length) {
            if (a[i] in '0'..'9' && b[j] in '0'..'9') {
                val one = digits(a, i)
                val other = digits(b, j)
                i += one.length
                j += other.length
                val order = compareValuesBy(one.trimStart('0'), other.trimStart('0'), { it.length }, { it })
                if (order != 0) return order
            } else {
                val order = weight(a[i++]).compareTo(weight(b[j++]))
                if (order != 0) return order
            }
        }
        return (a.length - i).compareTo(b.length - j).takeIf { it != 0 } ?: a.compareTo(b)
    }

    private fun digits(text: String, from: Int) = text.substring(from).takeWhile { it in '0'..'9' }

    /** The contents of a folder come before whatever starts like its name. */
    private fun weight(character: Char) = if (character == '/') ' ' else character.lowercaseChar()
}
