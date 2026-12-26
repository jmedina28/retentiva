/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/. */

package retentiva.progress

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlin.test.assertEquals

/*
 * The cases are data, in `src/commonTest/cases`, and the same ones run on the JVM and in JavaScript. That is how a
 * difference between the two shows.
 */

/** A file of the project, with its path from the root. */
internal expect fun readProjectFile(path: String): String

internal fun readCaseFile(name: String) = readProjectFile("progress/src/commonTest/cases/$name")

/** A file with every kind of event, every field and every value of each closed list. */
internal val COMPLETE: String by lazy { readCaseFile("complete.jsonl") }

/**
 * The first half of a character that takes two places. It cannot be written in the source: when only part of the tests
 * is compiled again, the compiler for JavaScript loses it.
 */
internal val HALF_A_CHARACTER: String = buildString { append(Char(0xD83D)) }

internal val JsonElement?.asText: String? get() = (this as? JsonPrimitive)?.takeIf { it.isString }?.content
internal fun JsonObject.text(field: String): String = getValue(field).asText!!
internal fun JsonObject.texts(field: String): List<String> = (getValue(field) as JsonArray).map { it.asText!! }
internal fun JsonObject.isTrue(field: String): Boolean = (getValue(field) as JsonPrimitive).content == "true"

/** Runs every case of a file and reports all those that fail, not only the first one. */
internal fun runCases(file: String, test: (JsonObject) -> Unit) {
    val cases = (Json.parseToJsonElement(readCaseFile(file)) as JsonArray).map { it as JsonObject }
    val failures = cases.mapNotNull { case ->
        val failure = runCatching { test(case) }.exceptionOrNull() ?: return@mapNotNull null
        "- ${case.text("name")}\n    ${failure.message?.replace("\n", "\n    ") ?: failure}"
    }
    assertEquals("", failures.joinToString("\n"), "${failures.size} of the ${cases.size} cases in $file fail")
}
