/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/. */

package retentiva.course

/** Something that is wrong with a course. */
data class Problem(val kind: ProblemKind, val location: Location, val message: String)

/** Where something is, described so that a person can find it. */
data class Location(
    /** Empty if the course did not come from a file. */
    val file: String,
    /** In a spreadsheet, the row. */
    val line: Int?,
    /** What it is: "exercise", "item" and so on. Empty if it is about the course as a whole. */
    val part: String,
    val id: String?,
    /** The field and, if it is inside others, which ones: `citations #2, text`. */
    val field: String,
    /** The same, for a program: `exercises`, 12, `citations`, 1, `text`. */
    val path: List<Any>,
)

/**
 * The kinds of problem. Each description fits any course, so problems can be counted without revealing anything of its
 * content.
 */
enum class ProblemKind(val description: String) {
    FILE("a file cannot be read, is missing, or is out of place"),
    MALFORMED("a file has a misplaced comma, quotation mark or brace"),
    REPEATED_FIELD("a field appears twice in the same place"),
    MISSING_FIELD("a required field is missing"),
    UNKNOWN_FIELD("there is an unknown field"),
    WRONG_VALUE("a field has a wrong value"),
    UNKNOWN_TYPE("an exercise has an unknown type"),
    NEEDED_TO_PUBLISH("something that publishing requires is missing"),
    NO_DESCRIPTION("an image has no description"),
    NO_MEDIA_FILE("an image or a recording is not in the folder"),
    REPEATED_ID("an identifier is repeated"),
    DOES_NOT_EXIST("something that is mentioned does not exist"),
    INSIDE_ITSELF("a section is contained in itself"),
    NOT_RELEASED("a change belongs to a version that is not out yet"),
    NO_SUCH_PASSAGE("a passage that is mentioned does not exist"),
    MISQUOTED("a citation is not in its passage as written"),
    NO_CITATION("an exercise lacks the citation that the rules require"),
    NO_SUCH_CITATION("something points to a citation that the exercise does not have"),
    NO_EXERCISES("an item has no exercises"),
    UNANSWERABLE("an exercise cannot be answered or graded"),
    COLUMN("a column or a setting of the spreadsheet is not recognized"),
    ROW("a row of the spreadsheet cannot be used"),
    ANOTHER_COURSE("it is a different course from the published one"),
    DISAPPEARED("something that was published has disappeared"),
    CHANGED_OWNER("a published exercise now asks about another item"),
    UNRECORDED_CHANGE("a text is different and no change records it"),
    VERSION("the version does not fit the one that was published"),
    CHANGE_EDITED("a published change has been edited"),
    CHANGE_WITHOUT_EFFECT("a change is about a text that has not changed"),
    REUSED_ID("a published identifier now asks for something else"),
}

/**
 * A problem just found: what it is and how to get to it. Its line is looked up later, and only if there is any problem.
 */
internal class Finding(val kind: ProblemKind, val place: Place, val message: String)

/** The file that holds something and the path to it. The line is given only if it is already known. */
internal data class Place(val file: String, val path: List<Any> = emptyList(), val line: Int? = null) {
    operator fun plus(inside: List<Any>) = Place(file, path + inside)
    operator fun plus(inside: Any) = Place(file, path + inside)
}

/** What each element of a list is called. All of them are in the course itself, except the activities. */
internal val ONE_OF = mapOf(
    "sections" to "section",
    "readings" to "reading",
    "items" to "item",
    "exercises" to "exercise",
    "changes" to "change",
    "mockExams" to "mock exam",
    "activities" to "activity",
)

/**
 * Finds the line of each place, and the identifier of what is there. It parses the files again, but only those that are
 * needed.
 *
 * A missing field has no line. The line given is that of the object that lacks it.
 */
internal fun locate(places: List<Place>, texts: Map<String, String>): List<Location> {
    val roots = places.groupBy { it.file }.mapValues { (file, own) ->
        val root = Bookmark()
        for (place in own) {
            var bookmark = root
            for (step in place.path) bookmark = bookmark.inside.getOrPut(step) { Bookmark() }
        }
        texts[file]?.let { visit(it, root) }
        root
    }
    return places.map { location(it, roots.getValue(it.file)) }
}

/** Fills in the bookmarks. A malformed file is parsed as far as it makes sense. */
private fun visit(text: String, root: Bookmark) {
    try {
        JsonParser(text, root).parse()
    } catch (_: MalformedJson) {
        return
    }
}

/** The problems, in the order in which they appear in the files. */
internal fun ReadResult.problemsFrom(findings: List<Finding>): List<Problem> =
    locate(findings.map { it.place })
        .zip(findings) { location, finding -> Problem(finding.kind, location, finding.message) }
        .sortedWith(compareBy({ it.location.file }, { it.location.line ?: 0 }))

private fun location(place: Place, root: Bookmark): Location {
    val along = place.path.runningFold(root) { bookmark, step -> bookmark.inside.getValue(step) }.drop(1)
    // A file in `items/` is a list, and its folder says of what.
    val isList = place.path.firstOrNull() is Int
    val list = if (isList) place.file.substringBefore('/') else place.path.firstOrNull() as? String
    val index = if (isList) 0 else 1
    val part = ONE_OF[list]?.takeIf { place.path.getOrNull(index) is Int }
    val from = if (part == null) 0 else index + 1
    val field = StringBuilder()
    for (n in from until place.path.size) {
        when (val step = place.path[n]) {
            is Int -> field.append(along[n].id?.let { " \"$it\"" } ?: " #${step + 1}")
            else -> field.append(if (field.isEmpty()) "" else ", ").append(step)
        }
    }
    return Location(
        file = place.file,
        line = place.line ?: along.lastOrNull { it.line != null }?.line ?: root.line,
        part = part.orEmpty(),
        id = part?.let { along[from - 1].id ?: "#${place.path[from - 1] as Int + 1}" },
        field = field.toString(),
        path = place.path,
    )
}
