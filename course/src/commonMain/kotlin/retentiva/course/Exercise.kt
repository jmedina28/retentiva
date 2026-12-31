/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/. */

package retentiva.course

import kotlinx.serialization.KSerializer
import kotlinx.serialization.KeepGeneratedSerializer
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.Transient
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonTransformingSerializer
import kotlinx.serialization.json.buildJsonObject

/** One way of asking about an item. What differs from one type to another is in [task]. */
@Serializable(ExerciseSerializer::class)
@KeepGeneratedSerializer
data class Exercise(
    @NotBlank val id: String,
    val item: String,
    @ByType val task: Task,
    val level: Level,
    @NotBlank val prompt: String,
    val translation: String? = null,
    val context: String? = null,
    val explanation: String? = null,
    val citations: List<Citation>? = null,
    val speech: Speech? = null,
    val media: List<Media>? = null,
    /** They are shown with the correction. */
    val answerMedia: List<Media>? = null,
    val validFor: String? = null,
    val availableFrom: AvailableFrom? = null,
    /** The first time, the question appears in the middle of the reading, right after this passage. */
    val afterPassage: String? = null,
    val retired: Boolean? = null,
    val authoring: AnyValue = null,
    val extra: AnyValue = null,
)

/**
 * One of the questions of a set. It has no item, no level and nothing about when it is asked, because the set is
 * answered in one go.
 */
@Serializable(QuestionSerializer::class)
@KeepGeneratedSerializer
@InTheSet("item", "level", "availableFrom", "afterPassage", "retired")
data class Question(
    @NotBlank val id: String,
    // It must be possible to count it as right or wrong, so it is neither another set nor something that the engine
    // does not grade.
    @ByType("question-set", "external") val task: Task,
    @NotBlank val prompt: String,
    val translation: String? = null,
    val context: String? = null,
    val explanation: String? = null,
    val citations: List<Citation>? = null,
    val speech: Speech? = null,
    val media: List<Media>? = null,
    /** They are shown with the correction. */
    val answerMedia: List<Media>? = null,
    val validFor: String? = null,
    val marks: Decimal? = null,
    val authoring: AnyValue = null,
    val extra: AnyValue = null,
)

@Serializable
enum class Level {
    @SerialName("recognize") RECOGNIZE,
    @SerialName("complete") COMPLETE,
    @SerialName("recall") RECALL,
    @SerialName("apply") APPLY,
}

@Serializable
enum class AvailableFrom { @SerialName("mastered") MASTERED }

/** The literal text that supports what is asked. */
@Serializable
data class Citation(
    val reading: String,
    val passage: String,
    val text: String,
    /** The words that give the answer, for highlighting. */
    val keywords: List<String>? = null,
    val role: Role? = null,
    /** The version of the reading against which it was checked. */
    @IsoDate(yearIsEnough = true) val version: String? = null,
    val extra: AnyValue = null,
)

@Serializable
enum class Role { @SerialName("supports") SUPPORTS, @SerialName("refutes") REFUTES, @SerialName("context") CONTEXT }

/** What is asked for. In every type, `citation` is a position in the citations of the exercise, counting from 0. */
@Serializable
sealed interface Task {
    @Serializable
    @SerialName("choice")
    data class Choice(
        @NotEmpty val options: List<Option>,
        val correct: Whole? = null,
        val correctOptions: List<Whole>? = null,
        /** Options are shown in random order. This is for those whose order matters, such as `All of the above`. */
        val keepOrder: Boolean? = null,
    ) : Task

    @Serializable
    @SerialName("true-false")
    data class TrueFalse(
        @NotBlank val statement: String,
        val isTrue: Boolean,
        val wrongWords: String? = null,
        val correctWords: String? = null,
    ) : Task

    /** The [text] marks its gaps as `[[1]]`, `[[2]]` and so on. [gaps] holds what each one accepts. */
    @Serializable
    @SerialName("gap-fill")
    data class GapFill(
        val text: String,
        @NotEmpty val gaps: List<List<String>>,
        val distractors: List<String>? = null,
        @NotEmpty val gapOptions: List<List<String>>? = null,
        val given: String? = null,
        val nearMisses: List<String>? = null,
    ) : Task

    @Serializable
    @SerialName("short-answer")
    data class ShortAnswer(
        val answerKind: AnswerKind? = null,
        val answers: List<String>,
        val validButNotAsked: List<String>? = null,
        val trains: String? = null,
        val unit: String? = null,
        val confusables: List<Confusable>? = null,
    ) : Task

    @Serializable
    @SerialName("spot-error")
    data class SpotError(val text: String, val wrongWord: String, val correctWord: String) : Task

    @Serializable
    @SerialName("match")
    data class Match(
        val pairs: List<MatchPair>? = null,
        val categories: List<String>? = null,
        val entries: List<Entry>? = null,
    ) : Task

    @Serializable
    @SerialName("order")
    data class Order(val criterion: String? = null, @NotEmpty val steps: List<Step>) : Task

    /** The learner judges the attempt. Without an [answer], the answer is the citation. */
    @Serializable
    @SerialName("self-assessed")
    data class SelfAssessed(val answer: String? = null, val verbatim: Boolean? = null) : Task

    /** Several questions about the same text. They count as a single answer. */
    @Serializable
    @SerialName("question-set")
    data class QuestionSet(
        val reading: String,
        val passMark: Whole,
        @Between(1) val nearPassMark: Whole? = null,
        @NotEmpty val questions: List<Question>,
    ) : Task

    /** Something that the engine does not grade: an essay, a conversation. */
    @Serializable
    @SerialName("external")
    data class External(val kind: String, val reading: String? = null, @Between(1) val minutes: Whole? = null) : Task

    /** Created on the spot by a generator that the host app supplies. */
    @Serializable
    @SerialName("generated")
    data class Generated(val generator: String, val parameters: JsonElement) : Task
}

@Serializable
enum class AnswerKind {
    @SerialName("word") WORD,
    @SerialName("sentence") SENTENCE,
    @SerialName("dictation") DICTATION,
    @SerialName("number") NUMBER,
    @SerialName("exact") EXACT,
}

@Serializable(OptionSerializer::class)
@KeepGeneratedSerializer
@OrPlainText
data class Option(
    @NotBlank val text: String,
    val rationale: String? = null,
    val citation: Whole? = null,
    val translation: String? = null,
) {
    @Transient
    internal var isObject: Boolean = false
}

internal object OptionSerializer :
    PlainTextOrObject<Option>(Option.generatedSerializer(), { Option(it) }, { it.isObject }, { it.isObject = true })

@Serializable(StepSerializer::class)
@KeepGeneratedSerializer
@OrPlainText
data class Step(val text: String, val date: String? = null, val citation: Whole? = null) {
    @Transient
    internal var isObject: Boolean = false
}

internal object StepSerializer :
    PlainTextOrObject<Step>(Step.generatedSerializer(), { Step(it) }, { it.isObject }, { it.isObject = true })

/** A value that is easily confused with the answer, and its [meaning]. */
@Serializable
data class Confusable(val value: String, val meaning: String, val citation: Whole? = null)

@Serializable
data class MatchPair(val left: String, val right: String, val citation: Whole? = null)

@Serializable
data class Entry(val text: String, val category: Whole, val citation: Whole? = null)

internal const val TYPE = "type"
private const val TASK = "task"
private const val PROMPT = "prompt"

/**
 * In the file, the fields of each type sit next to the common ones. They are gathered in `task` when reading and spread
 * out when writing.
 */
internal abstract class SpreadTask<T : Any>(whole: KSerializer<T>) : JsonTransformingSerializer<T>(whole) {
    private val common: Set<String> =
        (0 until whole.descriptor.elementsCount).map(whole.descriptor::getElementName).toSet() - TASK

    override fun transformDeserialize(element: JsonElement): JsonElement {
        val shared = LinkedHashMap<String, JsonElement>()
        val own = LinkedHashMap<String, JsonElement>()
        for ((field, value) in element as JsonObject) (if (field in common) shared else own)[field] = value
        shared[TASK] = JsonObject(own)
        return JsonObject(shared)
    }

    /** First what is asked and then the rest, which is the order that reads best. */
    override fun transformSerialize(element: JsonElement): JsonElement = buildJsonObject {
        val own = (element as JsonObject).getValue(TASK) as JsonObject
        for ((field, value) in element) {
            if (field == TASK) put(TYPE, own.getValue(TYPE)) else put(field, value)
            if (field == PROMPT) for ((ownField, ownValue) in own) if (ownField != TYPE) put(ownField, ownValue)
        }
    }
}

internal object ExerciseSerializer : SpreadTask<Exercise>(Exercise.generatedSerializer())
internal object QuestionSerializer : SpreadTask<Question>(Question.generatedSerializer())
