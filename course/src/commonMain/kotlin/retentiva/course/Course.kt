/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/. */

package retentiva.course

import kotlinx.serialization.KSerializer
import kotlinx.serialization.KeepGeneratedSerializer
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.Transient
import kotlinx.serialization.descriptors.SerialDescriptor
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonDecoder
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.double

/*
 * The course format, field by field. `docs/course-format.md` explains it.
 *
 * These classes are both what the engine uses and what the validator checks: they define which fields exist, which are
 * required and what each one accepts. There is no second list that could disagree.
 *
 * A field that is absent from the file is `null`, not an empty list or a default chosen here, so that a course is
 * written back exactly as it was read. Fields are written in the order in which they are declared.
 */

/** What there is to know, and how to ask about it. */
@Serializable
data class Course(
    val format: Whole,
    @NotBlank val id: String,
    @NotBlank val name: String,
    val language: String? = null,
    /** The language that the course teaches, if it teaches one. */
    val teaches: String? = null,
    /** Stored with every answer, to know which text it was given against. */
    @IsoDate val version: String? = null,
    val license: String? = null,
    val attribution: String? = null,
    val rules: Rules? = null,
    val sections: List<Section>? = null,
    val readings: List<Reading>? = null,
    val items: List<Item>,
    @NotEmpty val exercises: List<Exercise>,
    val changes: List<Change>? = null,
    val mockExams: List<MockExam>? = null,
    val studyPlan: StudyPlan? = null,
    val extra: AnyValue = null,
)

/**
 * What differs from one subject to another. A section inherits the rules of the section that contains it, and finally
 * those of the course.
 */
@Serializable
data class Rules(
    val citations: CitationsRule? = null,
    val introduceFirst: Boolean? = null,
    val retryPartialNextDay: Boolean? = null,
    @Probability val targetRetention: Decimal? = null,
    @ScheduleValue val schedule: Schedule? = null,
    val afterLastStep: AfterLastStep? = null,
    @Between(1) val maxIntervalDays: Whole? = null,
    val grader: String? = null,
    val balanceWorkload: Boolean? = null,
    val personalize: Boolean? = null,
    val onTargetIncrease: OnTargetIncrease? = null,
    val sameDayRepeat: SameDayRepeat? = null,
    val optionalPractice: OptionalPractice? = null,
    val struggling: Struggling? = null,
)

@Serializable
enum class CitationsRule { @SerialName("optional") OPTIONAL, @SerialName("required") REQUIRED }

@Serializable
enum class AfterLastStep { @SerialName("repeat") REPEAT, @SerialName("stop") STOP }

@Serializable
enum class OnTargetIncrease { @SerialName("keep-dates") KEEP_DATES, @SerialName("reschedule") RESCHEDULE }

@Serializable
enum class SameDayRepeat {
    @SerialName("failures-only") FAILURES_ONLY,
    @SerialName("count") COUNT,
    @SerialName("ignore") IGNORE,
}

@Serializable
enum class OptionalPractice { @SerialName("count") COUNT, @SerialName("failures-only") FAILURES_ONLY }

@Serializable
data class Struggling(@Between(1) val failures: Whole, @Between(1) val days: Whole)

/** When items come back. */
@Serializable(ScheduleSerializer::class)
sealed interface Schedule {
    /** When the memory model says. */
    data object Adaptive : Schedule

    /** After a fixed number of days, each step longer than the one before. */
    data class Steps(val days: List<Int>) : Schedule
}

internal object ScheduleSerializer : KSerializer<Schedule> {
    const val ADAPTIVE = "adaptive"
    override val descriptor: SerialDescriptor = JsonElement.serializer().descriptor

    override fun deserialize(decoder: Decoder): Schedule =
        when (val value = (decoder as JsonDecoder).decodeJsonElement()) {
        is JsonArray -> Schedule.Steps(value.map { (it as JsonPrimitive).double.toInt() })
        else -> Schedule.Adaptive
    }

    override fun serialize(encoder: Encoder, value: Schedule) {
        val written = when (value) {
            Schedule.Adaptive -> JsonPrimitive(ADAPTIVE)
            is Schedule.Steps -> JsonArray(value.days.map(::JsonPrimitive))
        }
        encoder.encodeSerializableValue(JsonElement.serializer(), written)
    }
}

@Serializable
data class Section(
    @NotBlank val id: String,
    val name: String,
    val parent: String? = null,
    val rules: Rules? = null,
    val extra: AnyValue = null,
)

/** What the learner reads, hears or looks at in one go. */
@Serializable
data class Reading(
    @NotBlank val id: String,
    val title: String,
    val section: String? = null,
    val reference: String? = null,
    val context: String? = null,
    val translation: String? = null,
    /** With 0 it is only read: nothing is asked about it. */
    @Between(0, 3) val priority: Whole? = null,
    /** The date of this text. For a book, the year is enough. */
    @IsoDate(yearIsEnough = true) val version: String? = null,
    val validFor: String? = null,
    @Between(1) val maxPlays: Whole? = null,
    val passages: List<Passage>,
    val media: List<Media>? = null,
    val notices: List<Notice>? = null,
    val extra: AnyValue = null,
)

@Serializable
data class Passage(
    @NotBlank val id: String,
    val text: String,
    val title: String? = null,
    val kind: String? = null,
    @Between(0) val indent: Whole? = null,
    val date: String? = null,
    val translation: String? = null,
    val speech: Speech? = null,
    val show: Show? = null,
    @NotEmpty val examples: List<Example>? = null,
    val remark: String? = null,
    val extra: AnyValue = null,
)

/** When a passage is visible with respect to the questions. */
@Serializable
enum class Show { @SerialName("before") BEFORE, @SerialName("during") DURING, @SerialName("after") AFTER }

/** What the learner should know about the text itself: that it was repealed, that it changes next year. */
@Serializable
data class Notice(val kind: String, val text: String, val passages: List<String>? = null, val extra: AnyValue = null)

/** Spoken by the device. Without [text], what is spoken is the text that it goes with. */
@Serializable
data class Speech(val text: String? = null, val language: String)

@Serializable
data class Media(val file: String, val description: String? = null, val extra: AnyValue = null)

@Serializable(ExampleSerializer::class)
@KeepGeneratedSerializer
@OrPlainText
data class Example(val text: String, val translation: String? = null, val extra: AnyValue = null) {
    @Transient
    internal var isObject: Boolean = false
}

internal object ExampleSerializer :
    PlainTextOrObject<Example>(Example.generatedSerializer(), { Example(it) }, { it.isObject }, { it.isObject = true })

/**
 * The smallest thing that is learned and reviewed: memory is tracked per item. Its [id] is permanent, because progress
 * is tied to it.
 */
@Serializable
data class Item(
    @NotBlank val id: String,
    val section: String? = null,
    val alsoIn: List<String>? = null,
    val reading: String? = null,
    val passages: List<String>? = null,
    /** What the learner must know, in one line. It is meant for whoever writes the exercises. */
    val objective: String? = null,
    @Between(1, 3) val priority: Whole? = null,
    /** Items with the same group give each other away, and are not asked one right after the other. */
    val group: String? = null,
    val introduction: Introduction? = null,
    val tags: List<String>? = null,
    val retired: Boolean? = null,
    val replacedBy: List<String>? = null,
    val extra: AnyValue = null,
) {
    /** An empty list says no more than the absence of the field. */
    val comesFromTheWholeReading: Boolean get() = passages.isNullOrEmpty()
}

/** What is shown the first time, if there is no reading. */
@Serializable
data class Introduction(
    val text: String,
    val translation: String? = null,
    val example: Example? = null,
    val remark: String? = null,
    val media: List<Media>? = null,
)

/** What changed in a published text. The author says it: a program cannot tell a fixed typo from an amended law. */
@Serializable
data class Change(
    @NotBlank val id: String,
    val kind: ChangeKind,
    /** The first version of the course with the new text. */
    @IsoDate val since: String,
    val reading: String,
    /** The version of the reading: the day on which the text itself changed. */
    @IsoDate(yearIsEnough = true) val version: String? = null,
    val passages: List<EarlierText>,
    val extra: AnyValue = null,
)

@Serializable
enum class ChangeKind { @SerialName("correction") CORRECTION, @SerialName("revision") REVISION }

@Serializable
data class EarlierText(@NotBlank val id: String, val before: String, val extra: AnyValue = null)

@Serializable
data class MockExam(
    @NotBlank val id: String,
    val name: String,
    val from: List<ExamPart>,
    @Between(1) val minutes: Whole? = null,
    val marks: Marks? = null,
    val passMark: Decimal? = null,
    val feedback: Feedback? = null,
)

@Serializable
data class ExamPart(val section: String, @Between(1) val count: Whole)

@Serializable
data class Marks(val correct: Decimal, val wrong: Decimal, val blank: Decimal)

@Serializable
enum class Feedback { @SerialName("at-end") AT_END, @SerialName("immediate") IMMEDIATE }

@Serializable
data class StudyPlan(val activities: List<Activity>? = null, val phases: List<Phase>? = null)

@Serializable
data class Activity(
    @NotBlank val id: String,
    val action: Action,
    val from: List<String>? = null,
    @Between(1) val count: Whole? = null,
    @Between(1) val minutes: Whole? = null,
    /** With 0, it is not done. */
    @Between(0) val perWeek: Whole? = null,
    val fixed: Boolean? = null,
)

/**
 * What there is to do in a course: its activities and, if none of them reviews or none of them learns, one that does it
 * every day in the whole course, called `review` or `learn`. If the course uses that name for something else, there is
 * none.
 */
@CourseInternal
fun activitiesOf(course: Course): List<Activity> {
    val own = course.studyPlan?.activities.orEmpty()
    val usual = usualActions.map { (id, action) -> Activity(id, action) }
    return own + usual.filter { one -> own.none { it.action == one.action || it.id == one.id } }
}

/** What there is although the course does not say so, by its name. */
internal val usualActions = linkedMapOf("review" to Action.REVIEW, "learn" to Action.LEARN)

@Serializable
enum class Action {
    @SerialName("review") REVIEW,
    @SerialName("learn") LEARN,
    @SerialName("practice") PRACTICE,
    @SerialName("external") EXTERNAL,
}

@Serializable
data class Phase(
    val name: String,
    @Between(0) val weeksBefore: Whole,
    /** What changes in each activity, named by its identifier. */
    val overrides: @Serializable(OverridesSerializer::class) Map<String, ActivityOverride>,
)

@Serializable
data class ActivityOverride(
    val action: Action? = null,
    val from: List<String>? = null,
    @Between(1) val count: Whole? = null,
    @Between(1) val minutes: Whole? = null,
    @Between(0) val perWeek: Whole? = null,
    val fixed: Boolean? = null,
)
