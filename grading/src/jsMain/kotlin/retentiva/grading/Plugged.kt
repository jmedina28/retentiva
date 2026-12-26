/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/. */

package retentiva.grading

import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import retentiva.course.Task
import retentiva.course.readCourse
import retentiva.course.validate

/* What an app writes in JavaScript, as the engine sees it. */

internal class PluggedLanguage(private val name: String, plugIn: LanguageOfAnApp?) : Language {
    // Its functions are called as its own, because it can be an object of a class.
    private val own: dynamic =
        plugIn.also { require(isObject(it)) { "The language plug-in \"$name\" must be an object" } }

    private fun has(name: String) = jsTypeOf(own[name]) == "function"

    override val decimalSign: Char? = signOf(own.decimalSign.unsafeCast<String?>())

    override fun areEquivalent(written: String, accepted: String, asked: Asked): Boolean =
        has("areEquivalent") && own.areEquivalent(written, accepted, plain(asked)) == true

    override fun isAnotherWord(slip: Slip, asked: Asked): Boolean {
        if (!has("isAnotherWord")) return false
        val plain = PlainSlip(
            slip.kinds.map { it.name }.toTypedArray(), slip.written, slip.expected, slip.writtenText, slip.expectedText,
        )
        return own.isAnotherWord(plain, plain(asked)) == true
    }

    override val gradesTexts: Boolean get() = has("gradeText")

    override fun gradeText(written: String, asked: Asked): TextGrading {
        val given = own.gradeText(written, plain(asked)).unsafeCast<Any?>()
        fun check(isRight: Boolean, what: String) =
            require(isRight) { "What the language plug-in \"$name\" gives when it grades a text $what" }
        check(kindOf(given) == "[object Object]", "must be an object with a result, and it is an ${kindOf(given)}")
        val grading = given.asDynamic()
        fun textOrNull(field: String): String? {
            val text = grading[field]
            check(text == null || jsTypeOf(text) == "string", "has a \"$field\" that is not a text")
            return if (text == null) null else text.unsafeCast<String>()
        }
        val parts = grading.parts
        check(parts == null || kindOf(parts) == "[object Array]", "has \"parts\" that are not a list")
        val results = if (parts == null) null else parts.unsafeCast<Array<Any?>>().map(::resultOf)
        return TextGrading(resultOf(grading.result), results, textOrNull("explanation"), textOrNull("solution"))
    }

    private fun plain(asked: Asked) = PlainAsked(
        asked.exercise, asked.question, asked.gap, asked.answerKind.name.lowercase(), asked.answers.toTypedArray(),
        asked.validButNotAsked.toTypedArray(), asked.trains,
    )
}

/**
 * The exercise that a generator made. It is read as if it were in a course, so that whoever writes the generator finds
 * out what is wrong with it.
 */
internal fun taskOf(made: Any): Task {
    require(isObject(made)) { "What a generator makes must be an object, with the type of the exercise" }
    val fields = kotlinx.serialization.json.Json.parseToJsonElement(JSON.stringify(made))
    require(fields is JsonObject) { "What a generator makes must be an object, with the type of the exercise" }
    fun text(value: String): JsonElement = JsonPrimitive(value)
    val common = mapOf("id" to text("made"), "item" to text("made"), "level" to text("recall"), "prompt" to text("?"))
    val course = buildJsonObject {
        put("format", JsonPrimitive(1))
        put("id", text("made"))
        put("name", text("made"))
        put("rules", buildJsonObject { put("grader", text("made")) })
        put("items", buildJsonArray { add(buildJsonObject { put("id", text("made")) }) })
        // It can be a whole exercise. What is asked is only what depends on its type.
        put("exercises", buildJsonArray { add(JsonObject(fields - "retired" + common)) })
    }
    val reading = readCourse(course.toString())
    val problem = validate(reading, forPublication = false).firstOrNull()
    require(problem == null) { "What the generator made has a problem. ${problem?.message}" }
    return reading.course!!.exercises.single().task
}
