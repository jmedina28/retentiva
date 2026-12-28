/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/. */

package retentiva.session

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import retentiva.progress.AnswerResult
import retentiva.progress.Effort
import retentiva.progress.Event

/*
 * What is saved of a session. It is not part of the history, and only the version that wrote it reads it. What a
 * learner knows is never here: it is asked to the calendar each time.
 */

private const val SESSION_VERSION = 1

/** What the learner is doing. */
enum class SessionType { DAILY, PRACTICE, EXAM }

/** An item of a course. */
@Serializable
internal data class ItemOf(val course: String, val item: String)

@Serializable
internal data class ActivityOf(val course: String, val activity: String)

/** Something that has yet to come. */
@Serializable
internal sealed interface Pending {
    val course: String

    /** The activity of the study plan that asks for it, if any does. */
    val activity: String?

    @Serializable
    @SerialName("ask")
    data class Ask(
        override val course: String,
        val item: String,
        override val activity: String? = null,
        val isReview: Boolean = true,
        /** It fills the minutes that are left. */
        val isLeftover: Boolean = false,
        /** It was failed. It waits until the session has this many questions. */
        val afterQuestions: Int? = null,
        /** It was shown. It waits until this many things have been done. */
        val afterThings: Int = 0,
        /** It comes now, before anything else: in the middle of a reading, or because the learner tries first. */
        val isNow: Boolean = false,
        /** The learner tries before it is shown. */
        val isTry: Boolean = false,
        /** The exercise, if it has to be a certain one. */
        val exercise: String? = null,
        /** How long it is expected to take. */
        val milliseconds: Long = 0,
        /** Its answer was undone, so it goes before everything else. */
        val isBack: Boolean = false,
    ) : Pending {
        val isRepeat: Boolean get() = afterQuestions != null
    }

    /** A reading, or the introduction of an item. */
    @Serializable
    @SerialName("show")
    data class Show(
        override val course: String,
        override val activity: String? = null,
        val reading: String? = null,
        val items: List<String> = emptyList(),
        /** The passages of the reading that are shown now, from the first to the last, which is not included. */
        val from: Int = 0,
        /** `null` in the last piece, which goes to the end of the reading. */
        val to: Int? = null,
        val isNow: Boolean = false,
        val milliseconds: Long = 0,
        /** It is one of the pieces in which a reading was cut, and is not cut again. */
        val isPiece: Boolean = false,
        /** What has to be asked again after it was undone, and has to be shown first. */
        val isBack: Boolean = false,
    ) : Pending {
        val isLast: Boolean get() = to == null
    }

    @Serializable
    @SerialName("do")
    data class Do(
        override val course: String,
        override val activity: String,
        val exercise: String? = null,
        val milliseconds: Long = 0,
    ) : Pending

    /** Two items that the learner confuses. */
    @Serializable
    @SerialName("compare")
    data class Compare(override val course: String, val item: String, val other: String) : Pending {
        override val activity: String? get() = null
    }
}

/** One answer of the session, as its event says. */
@Serializable
internal data class Given(
    val exercise: String,
    val result: String,
    val time: Long,
    val order: Long,
    val isRepeat: Boolean = false,
    /** A try that did not count. */
    val isTry: Boolean = false,
) {
    val isAsked: Boolean get() = result != AnswerResult.NOT_ASKED.written
    val isWrong: Boolean get() = result == AnswerResult.INCORRECT.written
    val isFailedTry: Boolean get() = isTry && isWrong

    /** It answers for the item. A repetition only follows one that does. */
    val settles: Boolean get() = isAsked && !isRepeat && !isFailedTry

    fun isOf(event: Event): Boolean = time == event.time && order == event.order
    fun isSame(other: Given): Boolean = time == other.time && order == other.order
}

/** What has been asked of an item in the session. */
@Serializable
internal data class AskedItem(
    val course: String,
    val item: String,
    /** How it was asked the first time, to ask it so again if what was answered is undone. */
    val ask: Pending.Ask? = null,
    /** Every answer that was recorded, in order, also those that were not what was asked for. */
    val given: List<Given> = emptyList(),
) {
    /** The exercises, in order. One can be several times. */
    val exercises: List<String> get() = given.filter { it.isAsked }.map { it.exercise }
    val failures: Int get() = given.count { it.isWrong && !it.isTry }

    /** The result of the first one that answers for the item. */
    val first: String? get() = given.firstOrNull { it.settles }?.result
}

/** A `SelfAssessment`, as it is saved. */
@Serializable
internal data class Assessed(val knewIt: Boolean, val effort: Effort = Effort.NORMAL)

/** A question of an exam, and what the learner has answered so far. */
@Serializable
internal data class ExamQuestion(
    val course: String,
    val item: String,
    val exercise: String,
    val response: JsonElement? = null,
    val inputs: JsonElement? = null,
    /** How it was answered. It lowers the result, and the correction may come much later. */
    val hints: Int = 0,
    val isDoubtful: Boolean = false,
    val lookedAtText: Boolean = false,
    /** What the generator made, as in a course. */
    val generated: JsonElement? = null,
    /** The same for the questions of a set, by their identifiers. */
    val generatedOfQuestions: Map<String, JsonElement> = emptyMap(),
    /** What the learner said, in what was generated for them to judge. */
    val assessment: Assessed? = null,
    /** The same for the questions of a set, by their identifiers. */
    val assessmentOfQuestions: Map<String, Assessed> = emptyMap(),
    val milliseconds: Long = 0,
    /** The app did not say that it was left blank. */
    val isAnswered: Boolean = false,
    /** The history says that it is blank. It does so also of a response with nothing written in it. */
    val isBlank: Boolean = false,
    /** Nobody had shown it when it was answered. If the corrections come at the end, it may be graded much later. */
    val hadToBeShown: Boolean = false,
    /** Its answer as it will be recorded, if the corrections come at the end: with its day, its time and its place. */
    val event: String? = null,
    /** Its result once it is graded, if the corrections are immediate. */
    val result: String? = null,
    /** The results of its parts, by the identifiers of the questions of a set. */
    val parts: Map<String, String> = emptyMap(),
)

/** Everything that a session knows. It never changes: each step gives another one. */
@Serializable
internal data class SessionState(
    val type: SessionType,
    /** When it began. It is also where chance comes from. */
    val start: Long,
    val day: Int,
    val device: String,
    /** How long it lasts, in milliseconds, or `null` without a limit. */
    val limit: Long? = null,
    val used: Long = 0,
    val pending: List<Pending> = emptyList(),
    /** What can be put in between, if there is nothing else. */
    val others: List<Pending.Ask> = emptyList(),
    /** What is on the screen. Its exercise is already chosen. */
    val current: Pending? = null,
    val asked: List<AskedItem> = emptyList(),
    val things: Int = 0,
    val questions: Int = 0,
    /** The last item that was asked. */
    val last: ItemOf? = null,
    /** How long the reading on the screen has taken, if it is shown in several pieces. */
    val reading: Long = 0,
    val compared: List<Pending.Compare> = emptyList(),
    /** The activities of the plan that are done once there is nothing of them left. */
    val open: List<ActivityOf> = emptyList(),
    /** Whether the answers of a practice count. */
    val counts: Boolean = true,
    val exam: String? = null,
    val exams: List<ExamQuestion> = emptyList(),
    val isEnded: Boolean = false,
)

private val format = Json { encodeDefaults = false }

internal fun SessionState.write(): String =
    "$SESSION_VERSION\n" + format.encodeToString(SessionState.serializer(), this)

/** `null` if it cannot be understood, or if another version wrote it. */
internal fun readState(text: String): SessionState? {
    if (text.substringBefore('\n') != "$SESSION_VERSION") return null
    return try {
        format.decodeFromString(SessionState.serializer(), text.substringAfter('\n'))
    } catch (_: SerializationException) {
        null
    } catch (_: IllegalArgumentException) {
        null
    }
}

/** How a session is going. */
class SessionSummary internal constructor(
    /** How many items were asked. */
    val asked: Int,
    /** How many of them were right the first time, or nearly. */
    val right: Int,
    /** Those that were not, by their course. They come back the next day, except in a practice that does not count. */
    val failed: List<Pair<String, String>>,
    /** How long it has taken, without the time with the app closed. */
    val milliseconds: Long,
    /** How many reviews of the plan, and how many new items, are left. */
    val reviewsLeft: Int,
    val newLeft: Int,
)
