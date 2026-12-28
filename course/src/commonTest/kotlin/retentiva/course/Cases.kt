/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/. */

package retentiva.course

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlin.test.assertEquals

/*
 * The cases are data, in `src/commonTest/cases`, and the same ones run on the JVM and in JavaScript. That is how a
 * difference between the two shows.
 */

/** A file of the project, with its path from the root. */
internal expect fun readProjectFile(path: String): String

/** Whether there is a file or a folder with that path from the root of the project. */
internal expect fun existsInProject(path: String): Boolean

/** The text with its accents joined to their letters (`NFC`) or following them (`NFD`), as the platform does it. */
internal expect fun normalize(text: String, form: String): String

/**
 * The first half of a character that takes two places. It cannot be written in the source: when only part of the tests
 * is compiled again, the compiler for JavaScript loses it.
 */
internal val HALF_A_CHARACTER: String = buildString { append(Char(0xD83D)) }

private fun readCaseFile(name: String) = readProjectFile("course/src/commonTest/cases/$name")

/** The courses that the cases start from. */
internal val SAMPLES: Map<String, String> by lazy {
    mapOf(
        "complete" to readCaseFile("complete.json"),
        "constitution" to readProjectFile("examples/us-constitution/course.json"),
    )
}

internal fun readCases(file: String): List<JsonObject> =
    (Json.parseToJsonElement(readCaseFile(file)) as JsonArray).map { it as JsonObject }

internal fun JsonObject.text(field: String): String = getValue(field).asText!!
internal fun JsonObject.texts(field: String): List<String>? = (this[field] as? JsonArray)?.map { it.asText!! }
internal fun JsonObject.isTrue(field: String): Boolean = (this[field] as? JsonPrimitive)?.contentOrNull == "true"

/** Runs every case of a file and reports all those that fail, not only the first one. */
internal fun runCases(file: String, test: (JsonObject) -> Unit) {
    val cases = readCases(file)
    val failures = cases.mapNotNull { case ->
        val failure = runCatching { test(case) }.exceptionOrNull() ?: return@mapNotNull null
        "- ${case.text("name")}\n    ${failure.message?.replace("\n", "\n    ") ?: failure}"
    }
    assertEquals("", failures.joinToString("\n"), "${failures.size} of the ${cases.size} cases in $file fail")
}

/** The course that a case starts from, with its edits: `set`, `remove` or `append`, and the path to follow. */
internal fun edited(sample: String, edits: JsonElement?): String =
    (edits as? JsonArray).orEmpty().fold(Json.parseToJsonElement(SAMPLES.getValue(sample))) { course, edit ->
        val (action, path) = edit as JsonArray
        apply(course, path.asText!!.split('/'), action.asText!!, edit.getOrElse(2) { JsonNull })
    }.toString()

private fun apply(inside: JsonElement, path: List<String>, action: String, value: JsonElement): JsonElement {
    if (path.isEmpty()) return JsonArray((inside as JsonArray) + value)
    val step = path.first()
    val isHere = path.size == 1 && action != "append"
    fun next(one: JsonElement) = if (isHere) value else apply(one, path.drop(1), action, value)
    return when (inside) {
        is JsonObject ->
            JsonObject(
                if (isHere && action == "remove") inside - step else inside + (step to next(inside[step] ?: JsonNull)),
            )
        is JsonArray -> JsonArray(
            inside.flatMapIndexed { n, one ->
                when {
                    n != step.toInt() -> listOf(one)
                    isHere && action == "remove" -> emptyList()
                    else -> listOf(next(one))
                }
            },
        )
        else -> error("There is nothing inside $step")
    }
}

/** A problem in one line: its kind, what it is about and the field. */
internal fun Problem.inOneLine(): String {
    val where = if (location.part == "row") "row ${location.line}" else location.id.orEmpty()
    return listOf(kind.name, where, location.field).filter { it.isNotEmpty() }.joinToString(" ")
}

/** Checks that the problems are those of the case and no others, and that one of them says what it should. */
internal fun assertProblems(
    case: JsonObject,
    problems: List<Problem>,
    inOneLine: (Problem) -> String = Problem::inOneLine,
) {
    val actual = problems.map(inOneLine).sorted()
    val expected = case.texts("problems").orEmpty().sorted()
    // Some edits also break other things, which are not what the case is about.
    assertEquals(expected, if (case.isTrue("amongOthers")) actual.filter { it in expected } else actual)
    val says = case["says"].asText
    if (says != null) {
        check(problems.any { says in it.message }) { "None says \"$says\": ${problems.map { it.message }}" }
    }
}

/** With where it happens, unless it is almost everywhere. */
internal fun Warning.inOneLine(): String {
    // What is inside the study plan is of the course, and only its field says where.
    fun nameOf(one: Location) = one.id ?: if (one.part.isEmpty()) one.field else "row ${one.line}"
    val where = if (isWidespread) emptyList() else locations.map(::nameOf)
    return (listOf(kind.name, "$count/$outOf") + where).joinToString(" ")
}
