/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/. */

package retentiva.simulator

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

internal fun readCases(name: String): JsonElement =
    Json.parseToJsonElement(readProjectFile("simulator/src/commonTest/cases/$name"))

internal val JsonElement?.asText: String? get() = (this as? JsonPrimitive)?.takeIf { it.isString }?.content
internal val JsonElement.asNumber: Double get() = (this as JsonPrimitive).content.toDouble()
internal val JsonElement.asInt: Int get() = (this as JsonPrimitive).content.toInt()
internal val JsonElement.asBoolean: Boolean get() = (this as JsonPrimitive).content.toBooleanStrict()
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
