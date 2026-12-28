/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/. */

package retentiva.grading

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import retentiva.progress.AnswerResult
import retentiva.progress.Fact
import retentiva.textmap.EngineInternal

/* From what an app gives in JavaScript to what the engine uses, and back. */

internal fun plain(value: JsonElement): Any? = JSON.parse(value.toString())

/** Through its text, so that what it has is what will be read back. */
private fun jsonOf(value: Any?, what: String): JsonElement? {
    if (value == null) return null
    val text = JSON.stringify(value).unsafeCast<String?>()
    val json = Json.parseToJsonElement(requireNotNull(text) { "$what cannot be written as JSON" })
    checkPlain(value, what)
    return json
}

/** Whether it has something, and is not a text or a number. */
internal fun isObject(value: Any?): Boolean = value != null && jsTypeOf(value) == "object"

/** `[object Map]`, for example. It works with what comes from another window too. */
internal fun kindOf(value: Any?): String = js("Object.prototype.toString.call(value)").unsafeCast<String>()

/** The text of a set, of a map or of a promise is `{}`, and an answer would seem to be blank. */
private fun checkPlain(value: Any?, what: String) {
    if (value == null || jsTypeOf(value) != "object") return
    val kind = kindOf(value)
    require(kind == "[object Object]" || kind == "[object Array]") {
        "$what can only have texts, numbers, booleans, lists and plain objects, and it has an $kind"
    }
    for (key in keysOf(value)) checkPlain(value.asDynamic()[key].unsafeCast<Any?>(), what)
}

/** What is misspelled would be ignored, and something else would be recorded. */
private fun checkFields(value: Any?, what: String, vararg known: String) {
    require(kindOf(value) == "[object Object]") { "$what must be an object" }
    val unknown = keysOf(value!!).firstOrNull { it !in known }
    require(unknown == null) { "$what has a field \"$unknown\", and it can only have ${known.joinToString()}" }
}

private fun booleanOf(value: Any?, name: String): Boolean {
    if (value == null) return false
    require(jsTypeOf(value) == "boolean") { "\"$name\" must be true or false" }
    return value.unsafeCast<Boolean>()
}

private fun hintsOf(value: Any?): Int {
    if (value == null) return 0
    require(js("Number.isSafeInteger(value)").unsafeCast<Boolean>()) { "\"hints\" must be a whole number" }
    return minOf(value.unsafeCast<Double>(), Int.MAX_VALUE.toDouble()).toInt()
}

/** What Kotlin takes for a missing argument becomes `null`. */
private fun <T : Any> T?.orNull(): T? = if (this == undefined) null else this

/** For the session, which receives the same. */
@EngineInternal
fun givenAttempt(own: AttemptOfAnApp): Attempt = attemptOf(own)

internal fun attemptOf(own: AttemptOfAnApp): Attempt {
    checkFields(
        own, "The attempt",
        "response", "blank", "hints", "doubtful", "lookedAtText", "assessment", "generated", "questions",
    )
    val questions = own.questions.orNull()
    require(questions == null || kindOf(questions) == "[object Object]") { "\"questions\" must be an object" }
    val ofQuestions = if (questions == null) emptyMap() else keysOf(questions).associateWith { id ->
        val supplied = questions.asDynamic()[id].unsafeCast<SuppliedByAnApp>()
        checkFields(supplied, "What goes with the question \"$id\"", "assessment", "generated")
        suppliedOf(supplied)
    }
    val (assessment, generated) = suppliedOf(own)
    return Attempt(
        jsonOf(own.response.orNull(), "The response"),
        booleanOf(own.blank.orNull(), "blank"),
        hintsOf(own.hints.orNull()),
        booleanOf(own.doubtful.orNull(), "doubtful"),
        booleanOf(own.lookedAtText.orNull(), "lookedAtText"),
        assessment,
        generated,
        ofQuestions,
    )
}

private fun keysOf(value: Any): Array<String> = js("Object.keys(value)").unsafeCast<Array<String>>()

private fun suppliedOf(own: SuppliedByAnApp): Supplied {
    val assessment = own.assessment.orNull()?.let { said ->
        checkFields(said, "The assessment", "knewIt", "effort")
        val effort = said.effort.orNull() ?: "normal"
        require(jsTypeOf(said.knewIt) == "boolean") { "The assessment must say whether the learner knew it" }
        SelfAssessment(
            said.knewIt,
            requireNotNull(Effort.entries.firstOrNull { it.name.lowercase() == effort }) {
                "The effort must be none, normal or hard"
            },
        )
    }
    return Supplied(assessment, own.generated.orNull()?.let(::taskOf))
}

internal fun generatorOf(generate: ((String, Any?, String?) -> Any?)?): Generator? = generate.orNull()?.let { make ->
    Generator { exercise, question, inputs ->
        make(exercise.id, inputs?.let(::plain), question).orNull()?.let(::taskOf)
    }
}

internal fun languagesOf(options: GraderOptions?): Map<String, Language> {
    if (options.orNull() != null) checkFields(options, "The options", "languages", "decimalSign")
    val languages = options.orNull()?.languages.orNull() ?: return emptyMap()
    require(kindOf(languages) == "[object Object]") { "\"languages\" must be an object, such as { fr: french }" }
    return keysOf(languages).associateWith { name ->
        PluggedLanguage(name, languages.asDynamic()[name].unsafeCast<LanguageOfAnApp?>())
    }
}

internal fun signOf(sign: String?): Char? = sign.orNull()?.let {
    require(sign == "," || sign == ".") { "The sign that goes before the decimals is a comma or a period" }
    sign[0]
}

/** An answer with the fields of the format, without those that have their default value. */
internal fun plain(grading: Grading): Any {
    val answer = grading.answerOn(day = 0)
    val plain = js("{}")
    plain.kind = "answer"
    plain.item = answer.item
    plain.exercise = answer.exercise
    plain.result = answer.result.written
    // A copy of what was graded, and not what the app gave: it can empty its form before saving.
    answer.response?.let { plain.response = plain(it) }
    if (answer.isBlank) plain.blank = true
    answer.parts?.let { parts ->
        plain.parts = js("{}")
        for ((name, result) in parts) plain.parts[name] = result.written
    }
    answer.assessment?.let { said ->
        plain.assessment = js("{}")
        plain.assessment.knewIt = said.knewIt
        if (said.effort != Effort.NORMAL) plain.assessment.effort = said.effort.name.lowercase()
    }
    if (answer.isDoubtful) plain.doubtful = true
    if (answer.hints > 0) plain.hints = answer.hints
    if (answer.lookedAtText) plain.lookedAtText = true
    return plain.unsafeCast<Any>()
}

internal fun plain(amendment: Fact.Amendment): Any {
    val plain = js("{}")
    plain.kind = "amendment"
    plain.item = amendment.item
    val answer = js("{}")
    answer.time = amendment.answer.time.toDouble()
    if (amendment.answer.order != amendment.answer.time) answer.order = amendment.answer.order.toDouble()
    if (amendment.answer.device != null) answer.device = amendment.answer.device
    plain.answer = answer
    plain.result = amendment.result.written
    if (amendment.by != null) plain.by = amendment.by
    amendment.parts?.let { plain.parts = it.toTypedArray() }
    return plain.unsafeCast<Any>()
}

internal fun resultOf(text: Any?): AnswerResult =
    requireNotNull(AnswerResult.entries.firstOrNull { it.written == text }) { "There is no result \"$text\"" }
