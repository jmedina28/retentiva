/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/. */

package retentiva.progress

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/*
 * What a history is made of. `docs/progress-format.md` explains each kind of event and each field, and
 * `FactShapes.kt` says how they are written.
 *
 * A time is in milliseconds since 1970 in UTC, and a day is a study day, in days since 1970. Both are given by the app:
 * nothing here looks at the clock.
 */

/** The day of something that does not have to come back. */
const val NEVER: Int = Int.MAX_VALUE

/** Something that happened. It never changes: what corrects it or undoes it is another event. */
data class Event(
    /** What the clock of the device said. It can be wrong. */
    val time: Long,
    val fact: Fact,
    /** Its position in the logical order. */
    val order: Long = time,
    /** Where it happened. `null` if it was converted from another program. */
    val device: String? = null,
    /** One of those in [DeviceType], or any other text. */
    val deviceType: String? = null,
    /** The imports that brought it, if it comes from another study. The first is the innermost. */
    val origin: List<String> = emptyList(),
    /** Whether a program that does not know this kind of event can ignore it. */
    val isSkippable: Boolean = false,
    /** Data that only the app understands. */
    val extra: JsonElement? = null,
    /** Fields that this version does not know. They are kept, and written again. */
    val unknownFields: JsonObject = NO_FIELDS,
)

/** The values of [Event.deviceType] that mean something. */
object DeviceType {
    /** Tablets included. */
    const val PHONE: String = "phone"
    const val COMPUTER: String = "computer"
}

/** What happened in an [Event]. */
sealed interface Fact {
    /** The learner answered. */
    data class Answer(
        val item: String,
        val exercise: String,
        val day: Int,
        val result: AnswerResult,
        /** The version of the course with which it was asked. */
        val version: String? = null,
        /** What the question was generated from, if it was. */
        val inputs: JsonElement? = null,
        /** What the learner answered. Its shape depends on the type of exercise. */
        val response: JsonElement? = null,
        val isBlank: Boolean = false,
        /** The result of each part, by its number or, in a question set, by the identifier of the question. */
        val parts: Map<String, AnswerResult>? = null,
        /** What the learner said in a `self-assessed` exercise, if the [result] does not say it. */
        val assessment: SelfAssessment? = null,
        val milliseconds: Long? = null,
        val session: SessionKind = SessionKind.DAILY,
        /** When that session began. */
        val sessionStart: Long? = null,
        /** In a mock exam, which one. */
        val exam: String? = null,
        /** It was asked again in the same session because it had been failed. */
        val isRepeat: Boolean = false,
        /** The learner marked it as doubtful. */
        val isDoubtful: Boolean = false,
        val hints: Int = 0,
        val lookedAtText: Boolean = false,
        /** `false` if it was agreed beforehand that it would not count. */
        val counts: Boolean = true,
        /** When the item comes back, or [NEVER]. */
        val due: Int? = null,
        /** The same day before workload balancing, if balancing moved it. */
        val unbalancedDue: Int? = null,
        /** The version of the engine that decided it. */
        val engine: String? = null,
        /** The memory model that decided it, with its version. */
        val model: String? = null,
        val targetRetention: Double? = null,
        val personalFactor: Double? = null,
        /** What the device knew about the item. */
        val fingerprint: String? = null,
        /**
         * The order of the latest change of target retention that the device knew, in any section, or 0 if it knew
         * none. With `null`, it is assumed that it knew those that sort before the answer.
         */
        val knownTargetChange: Long? = null,
        /** The order of the latest reset of the item that the device knew. */
        val knownReset: Long? = null,
    ) : Fact

    /** A new item was shown before being asked. */
    data class Introduction(
        val item: String,
        val day: Int,
        val version: String? = null,
        val milliseconds: Long? = null,
        val knownReset: Long? = null,
    ) : Fact

    /** The learner finished a reading. */
    data class Reading(
        val reading: String,
        val day: Int,
        val version: String? = null,
        val milliseconds: Long? = null,
        val knownReset: Long? = null,
    ) : Fact

    /** The learner spent time on something that the engine does not grade. */
    data class Activity(
        val activity: String,
        val day: Int,
        val exercise: String? = null,
        val milliseconds: Long? = null,
        /** The learner did not want to do it. It is not proposed again on that day, and is not done. */
        val isSkipped: Boolean = false,
    ) : Fact

    /** The result of an earlier answer was corrected. */
    data class Amendment(
        val item: String,
        val answer: AnswerReference,
        val result: AnswerResult,
        /** `learner`, `course`, or any other text. */
        val by: String? = null,
        /** The parts that the learner says are right, if some were named. */
        val parts: List<String>? = null,
        /** The version of the course with which it was recorded. */
        val version: String? = null,
        /** The version of the engine that recorded it. */
        val engine: String? = null,
    ) : Fact

    /** Something was undone. */
    data class Void(val target: VoidTarget) : Fact

    /** An exercise was faulty. It is not asked again, and its answers stop counting. */
    data class Withdrawal(val exercise: String, val reason: String? = null, val version: String? = null) : Fact

    /** An item was set aside, or brought back. */
    data class Exclusion(val item: String, val isExcluded: Boolean, val knownReset: Long? = null) : Fact

    /** Something outside the engine brought a review closer. */
    data class Advance(
        val item: String,
        val due: Int,
        val reason: String? = null,
        val version: String? = null,
        val knownReset: Long? = null,
    ) : Fact

    /** The learner changed how they study. */
    data class Setting(
        val name: String,
        /** `null` to go back to what the course or the engine proposes. */
        val value: JsonElement?,
        /** `null` for the whole course, or the whole study. */
        val section: String? = null,
        /** The order of the latest change of this setting that the device knew, in any section. */
        val knownChange: Long? = null,
    ) : Fact {
        /** The value of [TARGET_RETENTION]. */
        val targetRetention: Double? get() = value?.takeIf { name == TARGET_RETENTION }?.let(TargetRetention::read)

        /** The value of [DAILY_MINUTES]: seven numbers, from Monday to Sunday. */
        val dailyMinutes: List<Int>? get() = value?.takeIf { name == DAILY_MINUTES }?.let(DailyMinutes::read)

        /** The value of [EXAM_DATE]: a study day. */
        val examDate: Int? get() = value?.takeIf { name == EXAM_DATE }?.let(SmallWhole.DAY::read)

        /** The value of [STUDIED]: whether the course, or a section, is in the plan. */
        val studied: Boolean? get() = value?.takeIf { name == STUDIED }?.let(Flag::read)

        /** The value of [LEAST_PRIORITY]: from 1 to 3. */
        val leastPriority: Int? get() = value?.takeIf { name == LEAST_PRIORITY }?.let(Priority::read)

        /** The value of [SECTION_ORDER]: some sections, in the order in which they are learned. */
        val sectionOrder: List<String>? get() = value?.takeIf { name == SECTION_ORDER }?.let(Identifiers::read)

        /** The value of [PLAN_CHANGES]: what changes in each activity of the study plan, by its identifier. */
        val planChanges: Map<String, ActivityChange>?
            get() = value?.takeIf { name == PLAN_CHANGES }?.let(PlanChanges::read)

        /** The value of [TARGET_AFTER_CATCHING_UP]: the target to go back to, once nothing is overdue. */
        val targetAfterCatchingUp: EarlierTarget?
            get() = value?.takeIf { name == TARGET_AFTER_CATCHING_UP }?.let(EarlierTargetValue::read)

        /** The value of [LIMIT_NEW_MATERIAL]: whether less is learned when much is failed. */
        val limitNewMaterial: Boolean? get() = value?.takeIf { name == LIMIT_NEW_MATERIAL }?.let(Flag::read)

        companion object {
            const val TARGET_RETENTION: String = "targetRetention"
            const val DAILY_MINUTES: String = "dailyMinutes"
            const val EXAM_DATE: String = "examDate"
            const val STUDIED: String = "studied"
            const val LEAST_PRIORITY: String = "leastPriority"
            const val SECTION_ORDER: String = "sectionOrder"
            const val PLAN_CHANGES: String = "planChanges"
            const val LIMIT_NEW_MATERIAL: String = "limitNewMaterial"
            const val TARGET_AFTER_CATCHING_UP: String = "targetAfterCatchingUp"

            /** With `null`, the target goes back to what the course proposes. */
            fun targetRetention(value: Double?, section: String? = null): Setting =
                Setting(TARGET_RETENTION, value?.let(TargetRetention::asJson), section)

            /** Seven numbers, from Monday to Sunday. With 0, that day is off. */
            fun dailyMinutes(minutes: List<Int>): Setting = Setting(DAILY_MINUTES, DailyMinutes.asJson(minutes))

            /** With `null`, there is no exam. */
            fun examDate(day: Int?): Setting = Setting(EXAM_DATE, day?.let(::JsonPrimitive))

            /** With `false`, a course or a section can be read and practiced, and is not in the plan. */
            fun studied(value: Boolean?, section: String? = null): Setting =
                Setting(STUDIED, value?.let(::JsonPrimitive), section)

            /** With `null`, every priority. */
            fun leastPriority(value: Int?): Setting = Setting(LEAST_PRIORITY, value?.let(::JsonPrimitive))

            /** Those that are missing go behind, in the order of the course. With `null`, that order. */
            fun sectionOrder(sections: List<String>?): Setting =
                Setting(SECTION_ORDER, sections?.let { JsonArray(it.map(::JsonPrimitive)) })

            /** With `null`, what the course says. */
            fun planChanges(changes: Map<String, ActivityChange>?): Setting =
                Setting(PLAN_CHANGES, changes?.let(PlanChanges::asJson))

            /** What the target was before it was lowered to catch up. With `null`, there is nothing to go back to. */
            fun targetAfterCatchingUp(value: EarlierTarget?, section: String? = null): Setting =
                Setting(TARGET_AFTER_CATCHING_UP, value?.let(EarlierTargetValue::asJson), section)

            fun limitNewMaterial(value: Boolean?): Setting =
                Setting(LIMIT_NEW_MATERIAL, value?.let(::JsonPrimitive))
        }
    }

    /** A section or some items were started over. */
    data class Reset(
        /** For a section, all the items that it has at that moment. */
        val items: List<String>,
        /** The section, if a whole one was started over. It is only informative. */
        val section: String? = null,
        /** The order of the latest reset of any of those items that the device knew. */
        val knownReset: Long? = null,
    ) : Fact

    /** A file was brought in. */
    data class Import(
        /** A different one for each import, even of the same file. */
        val id: String,
        val day: Int,
        val name: String? = null,
        /** The study from which it comes. */
        val study: String? = null,
        /** How many events of each kind it brought. */
        val events: Map<String, Int>? = null,
    ) : Fact

    /** The starting point of an item whose earlier answers are not in the log. */
    data class Baseline(
        val item: String,
        /** The day of its last review. */
        val day: Int,
        /** The order of the last answer that it already reflects. */
        val through: Long,
        /** When it was due, or [NEVER]. */
        val due: Int,
        val version: String? = null,
        /** The same for what was not incorrect in optional practice, if it is reflected up to a later point. */
        val practiceThrough: Long? = null,
        val stability: Double? = null,
        val difficulty: Double? = null,
        val model: String? = null,
        val targetRetention: Double? = null,
        val personalFactor: Double? = null,
        /** In a fixed schedule, the step on which it is. The first is 1. */
        val step: Int? = null,
        val isMastered: Boolean = false,
        /** Its last failure has not been followed by a correct answer. */
        val isFailing: Boolean = false,
        val successes: Int = 0,
        val failures: Int = 0,
        val firstSeen: Int? = null,
    ) : Fact

    /** An answer that a baseline already reflects. */
    data class PriorAnswer(
        val item: String,
        val day: Int,
        val result: AnswerResult,
        val exercise: String? = null,
        val milliseconds: Long? = null,
        /** The probability of recall that the model gave just before, without the personal factor. */
        val predictedRecall: Double? = null,
    ) : Fact

    /** Totals for a period whose events are not in the log. */
    data class Summary(
        val from: Int,
        /** The last day, which is included. */
        val to: Int,
        val daysStudied: Int? = null,
        val milliseconds: Long? = null,
        val answers: Int? = null,
        val successes: Int? = null,
        val failures: Int? = null,
    ) : Fact

    /**
     * Something that this version does not understand, because its kind is new or because it has a value that is. It is
     * written again as it was. Unless the event is skippable, the dates computed without it may be wrong.
     */
    data class Unknown(
        val kind: String,
        /** All its fields, except those that every event has. */
        val fields: JsonObject,
    ) : Fact
}

/** The target retention that the learner had chosen before lowering it, or `null` if there was none. */
data class EarlierTarget(val target: Double?)

/**
 * What a learner changes in an activity of the study plan of a course. What is `null` stays as the course says. Each
 * field is that of the course format.
 */
data class ActivityChange(
    /** `review`, `learn`, `practice` or `external`. */
    val action: String? = null,
    val from: List<String>? = null,
    val count: Int? = null,
    val minutes: Int? = null,
    val perWeek: Int? = null,
    val fixed: Boolean? = null,
)

/** The result of an answer. `docs/grading.md` says what each one means. */
enum class AnswerResult(
    /** As it is in the files. */
    val written: String,
) {
    CORRECT("correct"),
    PARTIAL("partial"),
    INCORRECT("incorrect"),
    EASY("easy"),

    /** It is right, but it is not what was asked for. It never counts. */
    NOT_ASKED("not-asked"),
}

/** The session in which something was asked. */
enum class SessionKind(internal val written: String) {
    DAILY("daily"),
    MOCK_EXAM("mock-exam"),
    OPTIONAL_PRACTICE("optional-practice"),
}

/** Which answer of an item, together with the item. */
data class AnswerReference(
    val time: Long,
    val order: Long = time,
    val device: String? = null,
    /**
     * What the answer said, if it has no [device]: two of those can have the same time and the same order. The history
     * puts it when the amendment is recorded.
     */
    val checksum: String? = null,
) {
    /** Whether it is that of this event, without looking at what it said. */
    fun isOf(event: Event): Boolean = time == event.time && order == event.order && device == event.device
}

/** What a void undoes. */
sealed interface VoidTarget {
    data class OneEvent(val event: EventReference) : VoidTarget

    /** What a device recorded, if both its order and its time are in these ranges. */
    data class Range(val device: String?, val order: LongRange, val time: LongRange) : VoidTarget

    /** Everything that an import brought, in every log of the study. It goes in the log of the whole study. */
    data class WholeImport(val id: String) : VoidTarget
}

/** The name that other events give to one. */
data class EventReference(
    val kind: String,
    val time: Long,
    val order: Long = time,
    val device: String? = null,
    /** The fields that say what it is about, such as the item. */
    val subject: JsonObject = NO_FIELDS,
)

internal val NO_FIELDS = JsonObject(emptyMap())
