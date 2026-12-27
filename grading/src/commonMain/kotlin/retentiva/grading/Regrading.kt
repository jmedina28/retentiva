/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/. */

package retentiva.grading

import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonPrimitive
import retentiva.memory.ENGINE_VERSION
import retentiva.memory.Effect
import retentiva.memory.ReviewCalendar
import retentiva.progress.AnswerReference
import retentiva.progress.AnswerResult
import retentiva.progress.Event
import retentiva.progress.Fact
import retentiva.progress.LogHistory
import retentiva.progress.VoidTarget
import retentiva.textmap.TextMap
import retentiva.textmap.getOrPut
import retentiva.textmap.textMap

/** Who corrected a result, as it is stored in an amendment. */
internal const val BY_LEARNER = "learner"
internal const val BY_COURSE = "course"

internal val Event.answerReference get() = AnswerReference(time, order, device)

/** Two answers that only have their day, as those converted from another program, can differ only in their item. */
private fun AnswerReference.keyIn(item: String) = "${item.length} $item $time $order ${device ?: ""}"

/** What comes of grading the history again. */
class Regrading internal constructor(
    /** What has to be recorded: the results that are better now. Ask for the event of each one, save it and add it. */
    val amendments: List<Fact.Amendment>,
    /**
     * How many answers that were not right could not be graded again. They stay as they were. If the app has not given
     * a language plug-in that the course asks for, those that need it are among them.
     */
    val notGraded: Int,
)

/**
 * Grades again what the learner got wrong, or almost right, with what the course and the engine say now. It is for when
 * the course changes. Results only get better: what is accepted now counts for the answers of before, and what is no
 * longer accepted counts from now on.
 *
 * It leaves alone what the learner appealed, what the learner undid, what was graded or amended with a newer course or
 * engine, and what does not count: withdrawn exercises, earlier versions of a revised text and items that were started
 * over. Doing it twice, or on two devices, gives nothing new. It needs the whole history.
 */
fun Grader.regrade(calendar: ReviewCalendar, generate: Generator? = null): Regrading {
    requireSameVersion(calendar)
    val log = calendar.history.log(calendar.course)
    val amendments = AmendmentsByAnswer(log)
    val found = mutableListOf<Fact.Amendment>()
    var notGraded = 0
    for (item in itemsAnsweredIn(log)) for (one in calendar.historyOf(item)) {
        val fact = one.event.fact as? Fact.Answer ?: continue
        if (one.effect in WITHOUT_EFFECT || !fact.counts || fact.isRepeat || fact.isBlank) continue
        val reference = one.event.answerReference
        val own = amendments.of(item, reference)
        val now = own.lastOrNull()?.result ?: fact.result
        if (now == AnswerResult.CORRECT || now == AnswerResult.EASY) continue
        // One of another device that did not know it, and that is worth less, may hold now.
        val better = own.lastOrNull { isBetter(it.result, than = now) }
        // Who records it again says with what.
        if (better != null) { found += better.copy(version = null, engine = null); continue }
        // Somebody decided it.
        if (own.any { it.by != BY_COURSE }) continue
        if (isNewer(fact) || own.any { isNewer(it) }) continue
        val result = gradeAgain(fact, generate, keepsWhatWasRight = true)?.result
        if (result == null) notGraded++
        else if (isBetter(result, than = now) && !amendments.wasUndone(item, reference, result)) {
            found += Fact.Amendment(item, reference, result, BY_COURSE)
        }
    }
    return Regrading(found, notGraded)
}

/** What was recorded about an answer that is in one of these cases changes nothing. */
private val WITHOUT_EFFECT = setOf(
    Effect.NOT_IN_THE_COURSE, Effect.WITHDRAWN, Effect.REVISED, Effect.STARTED_OVER, Effect.IN_THE_BASELINE,
)

/** Whether another device graded it with a newer course, or a newer engine, which can ask for more than this one. */
internal fun Grader.isNewer(answer: Fact.Answer): Boolean = isNewer(answer.version, answer.engine)

private fun Grader.isNewer(amendment: Fact.Amendment): Boolean = isNewer(amendment.version, amendment.engine)

private fun Grader.isNewer(version: String?, engine: String?): Boolean {
    if (version != null && (course.version == null || version > course.version!!)) return true
    val own = ENGINE_VERSION.split('.').map { it.toInt() }
    val its = engine?.split('.')?.map { it.toIntOrNull() ?: return false } ?: return false
    for (n in 0 until maxOf(own.size, its.size)) {
        val difference = (its.getOrNull(n) ?: 0) compareTo (own.getOrNull(n) ?: 0)
        if (difference != 0) return difference > 0
    }
    return false
}

private fun itemsAnsweredIn(log: LogHistory): List<String> {
    val items = textMap<Unit>()
    for (event in log.valid) (event.fact as? Fact.Answer)?.let { items[it.item] = Unit }
    return buildList { items.forEach { item, _ -> add(item) } }
}

/** The amendments of a log, by the answer that they correct. */
private class AmendmentsByAnswer(log: LogHistory) {
    private val holding = textMap<MutableList<Fact.Amendment>>()

    /** Those of the course that the learner undid, one by one. */
    private val undone = textMap<MutableList<Fact.Amendment>>()

    init {
        val voided = textMap<Unit>()
        for (event in log.valid) when (val fact = event.fact) {
            is Fact.Amendment -> holding.getOrPut(fact.answer.keyIn(fact.item)) { mutableListOf() } += fact
            is Fact.Void -> (fact.target as? VoidTarget.OneEvent)?.event?.let {
                val item = (it.subject["item"] as? JsonPrimitive)?.content ?: return@let
                voided[AnswerReference(it.time, it.order, it.device).keyIn(item)] = Unit
            }
            else -> Unit
        }
        for (event in log.events) {
            val fact = event.fact as? Fact.Amendment ?: continue
            if (fact.by == BY_COURSE && voided[event.answerReference.keyIn(fact.item)] != null) {
                undone.getOrPut(fact.answer.keyIn(fact.item)) { mutableListOf() } += fact
            }
        }
    }

    fun of(item: String, answer: AnswerReference): List<Fact.Amendment> = holding[answer.keyIn(item)].orEmpty()

    fun wasUndone(item: String, answer: AnswerReference, result: AnswerResult): Boolean =
        undone[answer.keyIn(item)].orEmpty().any { it.result == result }
}

/** An answer that the learner says is right and the course did not accept, for whoever writes the course to look at. */
class Appeal internal constructor(
    val item: String,
    val exercise: String,
    val response: JsonElement,
    /** In an exercise with several parts, all those that had not been right, whatever the learner appealed. */
    val parts: List<String>,
    /** How many times it was given and appealed. */
    val times: Int,
    /** When it was appealed for the last time. */
    val lastTime: Long,
    /** The version of the course with which it was asked the last time. */
    val version: String?,
    /** Whether the course accepts it now. */
    val isAcceptedNow: Boolean,
)

/** What the learner has appealed in a course, the most frequent first. It has what the learner wrote. */
fun Grader.appeals(log: LogHistory, generate: Generator? = null): List<Appeal> {
    val answers = textMap<Event>()
    for (event in log.valid) (event.fact as? Fact.Answer)?.let { answers[event.answerReference.keyIn(it.item)] = event }
    val groups: TextMap<MutableList<Pair<Event, Long>>> = textMap()
    val seen = textMap<Unit>()
    for (event in log.valid) {
        val fact = (event.fact as? Fact.Amendment)?.takeIf { it.by == BY_LEARNER } ?: continue
        val key = fact.answer.keyIn(fact.item)
        val answer = answers[key] ?: continue
        val given = answer.fact as Fact.Answer
        if (given.response == null) continue
        // The same answer can have been appealed on two devices.
        val isKnown = seen[key] != null
        seen[key] = Unit
        val group = groups.getOrPut("${given.exercise.length} ${given.exercise} ${given.response}") { mutableListOf() }
        if (isKnown) group[group.indexOfFirst { it.first === answer }] = answer to event.time
        else group += answer to event.time
    }
    return buildList {
        groups.forEach { _, group ->
            val answer = group.last().first.fact as Fact.Answer
            val wrong = answer.parts.orEmpty()
                .filter { it.value != AnswerResult.CORRECT && it.value != AnswerResult.EASY }
            val verdict = gradeAgain(answer, generate)?.verdict
            add(Appeal(
                answer.item, answer.exercise, answer.response!!, wrong.keys.toList(), group.size,
                group.maxOf { it.second }, answer.version, verdict?.result == AnswerResult.CORRECT,
            ))
        }
    }.sortedWith(compareByDescending<Appeal> { it.times }.thenBy { it.exercise })
}
