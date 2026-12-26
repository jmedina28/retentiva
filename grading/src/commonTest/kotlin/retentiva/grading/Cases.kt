/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/. */

package retentiva.grading

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import retentiva.course.Course
import retentiva.course.ProblemKind
import retentiva.course.readCourse
import retentiva.course.validate
import kotlin.test.assertEquals

/*
 * The cases are data, in `src/commonTest/cases`, and the same ones run on the JVM and in JavaScript. That is how a
 * difference between the two shows.
 */

/** A file of the project, with its path from the root. */
internal expect fun readProjectFile(path: String): String

internal fun readCases(name: String): JsonElement =
    Json.parseToJsonElement(readProjectFile("grading/src/commonTest/cases/$name"))

internal val JsonElement?.asText: String? get() = (this as? JsonPrimitive)?.takeIf { it.isString }?.content
internal val JsonElement.asInt: Int get() = (this as JsonPrimitive).content.toInt()
internal val JsonElement?.asList: List<JsonElement> get() = (this as? JsonArray).orEmpty()

/** Runs every case of a file and reports all those that fail, not only the first one. */
internal fun runCases(file: String, test: (JsonObject) -> Unit) {
    val cases = readCases(file).asList.map { it as JsonObject }
    val failures = cases.mapNotNull { case ->
        val failure = runCatching { test(case) }.exceptionOrNull() ?: return@mapNotNull null
        "- ${case["name"].asText}\n    ${failure.message?.replace("\n", "\n    ") ?: failure}"
    }
    assertEquals("", failures.joinToString("\n"), "${failures.size} of the ${cases.size} cases in $file fail")
}

/** The JSON of a text, to write the tests more easily. */
internal fun json(text: String): JsonElement = Json.parseToJsonElement(text)

/** A small course with one exercise, called `x`, and whatever else is given. It has to be one without errors. */
internal fun courseWith(exercise: JsonObject, more: JsonObject? = null): Course {
    val own = mapOf(
        "id" to JsonPrimitive("x"), "item" to JsonPrimitive("x"), "level" to JsonPrimitive("recall"),
        "prompt" to JsonPrimitive("?"),
    ) + exercise
    val fields = mapOf(
        "format" to JsonPrimitive(1), "id" to JsonPrimitive("c"), "name" to JsonPrimitive("C"),
        "items" to json("""[{ "id": "x" }]"""),
    ) + more.orEmpty() + mapOf("exercises" to JsonArray(listOf(JsonObject(own)) + more?.get("exercises").asList))
    return readAndCheck(JsonObject(fields).toString())
}

internal fun readAndCheck(text: String): Course {
    val reading = readCourse(text)
    val problems = validate(reading, forPublication = false).filter { it.kind != ProblemKind.NO_EXERCISES }
    check(problems.isEmpty()) { "The course of the test has problems: ${problems.map { it.message }}" }
    return reading.course!!
}

/** A course with an exercise that is answered by writing. */
internal fun courseAsking(vararg answers: String, more: String = "", course: String? = null): Course {
    val accepted = JsonArray(answers.map(::JsonPrimitive))
    return courseWith(
        json("""{ "type": "short-answer", "answers": $accepted $more }""") as JsonObject,
        course?.let { json(it) as JsonObject },
    )
}

/**
 * The first half of a character. The compiler for JavaScript sometimes loses it if it is in the text of the program, or
 * if it can compute it.
 */
internal val HALF = charArrayOf(Char(listOf(0xD83D).first())).concatToString()

internal fun Grader.write(text: String): Grading = grade("x", Attempt(JsonPrimitive(text)))
