/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/. */

package retentiva.memory

import retentiva.course.AfterLastStep
import retentiva.course.OptionalPractice
import retentiva.course.SameDayRepeat
import retentiva.progress.AnswerResult
import retentiva.progress.ByPlace
import retentiva.progress.Checksum
import retentiva.progress.Entry
import retentiva.progress.Event
import retentiva.progress.Fact
import retentiva.progress.NEVER
import retentiva.progress.SessionKind
import retentiva.progress.decimalText
import retentiva.textmap.EngineInternal
import retentiva.textmap.TextMap
import retentiva.textmap.textMap
import kotlin.math.abs

/** The memory span with which an item is mastered. */
internal const val MASTERED_DAYS = 16

/** The last day that the format can write. */
private const val LAST_DAY = 100_000_000

/** What an event changed in what is known about its item, or why it changed nothing. */
enum class Effect(val description: String) {
    CHANGED("it changed what is known about the item"),
    NOT_IN_THE_COURSE("the course does not have the item"),
    WITHDRAWN("the exercise was faulty"),
    REVISED("the text has been revised since then"),
    STARTED_OVER("the item was started over later"),
    IN_THE_BASELINE("the baseline of the item already reflects it"),
    ANOTHER_BASELINE("another baseline of the item holds"),
    ALREADY_KNOWN("something was already known about the item"),
    NOT_COUNTED("it was not going to count"),
    SAME_DAY("the item had already been answered that day"),
}

/** One of the events of an item, and what came of it. */
class ItemEvent internal constructor(
    val event: Event,
    val effect: Effect,
    /** What was known about the item just before it. */
    val fingerprint: String,
)

/** What was expected of an answer before it was given, and what came of it. */
@EngineInternal
class Prediction(
    val item: String,
    val day: Int,
    /** Where it goes in the logical order. */
    val place: Double,
    /** What the engine gave for that day before the answer, as `recallOn` does: with the factor of its last date. */
    val expected: Double,
    /** The same without the personal factor. */
    val withoutFactor: Double,
    val isRecalled: Boolean,
)

/** The answers of an item that serve to compare what was expected with what was recalled, in the logical order. */
internal class Samples(private var numbers: DoubleArray = DoubleArray(0), size: Int = 0) {
    var size = size
        private set

    /**
     * [recall] is the probability that the model gave, or `null` if the answer says nothing about it. It takes its
     * place among the last ones all the same.
     */
    fun add(place: Double, recall: Double?, isRecalled: Boolean) {
        if (2 * size == numbers.size) numbers = numbers.copyOf(maxOf(4, 4 * size))
        numbers[2 * size] = place
        numbers[2 * size + 1] = if (recall == null) Double.NaN else if (isRecalled) recall else -recall
        size++
    }

    fun placeAt(n: Int): Double = numbers[2 * n]

    /** Not a number if it says nothing, and negative if it was not recalled. */
    fun valueAt(n: Int): Double = numbers[2 * n + 1]

    fun copy() = Samples(numbers.copyOf(), size)
}

/** How the date of an item was decided for the last time, to decide it again if the target changes. */
internal data class Decision(
    val day: Int,
    /** It comes back the next day whatever the model says. */
    val isTomorrow: Boolean = false,
    /** It does not have to come back. */
    val isFinished: Boolean = false,
    /** What the model, or the step of a fixed schedule, says. */
    val stability: Double = 0.0,
    val factor: Double = 1.0,
    val step: Int = 0,
    /** Its place, and the changes of the target that its device knew. */
    val place: Double = 0.0,
    val known: Double? = null,
    val target: Double? = null,
    /** The one that was stored, if it still holds. */
    val date: Int? = null,
    /** That of an item that keeps failing cannot be later than this. */
    val limit: Int = NEVER,
    /** The date is the one that is stored, whatever the target. */
    val isFixed: Boolean = false,
) {
    fun due(rules: ScheduleRules, targets: Targets, timeline: Timeline, model: MemoryModel): Int {
        if (isFixed) return date!!
        // That it does not come back is only true while the schedule ends there. The course may have another one now.
        val date = date.takeUnless { it == NEVER }
        // In a fixed schedule the target plays no part, and a course that now ends does not take back a date.
        if (date != null && rules.steps != null) return date
        if (isFinished) return NEVER
        val upTo = if (known == null) place else targets.knownUpTo(known)
        val used = target ?: timeline.at(upTo)
        val isFromUndone = known != null && timeline.isFromUndone(used, known)
        val target = timeline.targetFor(upTo, target.takeIf { !isFromUndone })
        fun dayAfter(days: Int) = minOf(limit, later(day, days))
        val days = daysWith(rules, target, model)
        val usedDays = daysWith(rules, used, model)
        // If the interval is the same, because of its limit or its result, there is no reason to lose the day chosen.
        // And lowering the target never brings an item closer because of a limit that the course did not have then.
        val isSame = target == used || days == usedDays || days > usedDays && dayAfter(days) == dayAfter(usedDays)
        if (date != null && isSame) return date
        return dayAfter(days)
    }

    /** The days until it comes back with a target, without looking at anything else. */
    fun daysWith(rules: ScheduleRules, target: Double, model: MemoryModel): Int = when {
        isTomorrow -> 1
        rules.steps != null -> rules.steps[(step - 1).coerceIn(rules.steps.indices)]
        else -> model.interval(stability * factor, target, rules.maxIntervalDays)
    }

    /**
     * The intervals that serve almost as well as the best one, which is among them: those with which the item would be
     * recalled almost the same.
     */
    fun daysLike(best: Int, rules: ScheduleRules, target: Double, model: MemoryModel): IntRange {
        if (isTomorrow) return best..best
        // No model says how well something would be recalled in a fixed schedule.
        if (rules.steps != null) return best - best / PARTS_OF_A_STEP..best + best / PARTS_OF_A_STEP
        val lasts = stability * factor
        // Nor has the model decided an interval that is at its limit. Something very well known would be recalled the
        // same tomorrow, and there is no reason to ask it so often.
        val isAtItsLimit = model.interval(lasts, target, Int.MAX_VALUE) > rules.maxIntervalDays
        if (isAtItsLimit) return best - best / PARTS_OF_A_STEP..best
        val recall = model.recall(lasts, best)
        fun isAlmostTheSame(days: Int) = abs(model.recall(lasts, days) - recall) <= ALMOST_THE_SAME
        // The same reason, with a target so high that nearly any day would do.
        val most = rules.maxIntervalDays
        val sooner = (lasts * model.timesUntil(minOf(1.0, recall + ALMOST_THE_SAME))).toInt() + 1
        val later = (lasts * model.timesUntil(recall - ALMOST_THE_SAME)).toInt()
        val first = maxOf(farthest(best, 1, near = sooner, ::isAlmostTheSame), (best + 1) / 2)
        return first..farthest(best, most, near = later, ::isAlmostTheSame)
    }
}

/** How much the probability of recall can differ between two days that serve almost equally well. */
private const val ALMOST_THE_SAME = 0.015

/** What the model does not decide can move by one of these parts. */
private const val PARTS_OF_A_STEP = 10

/**
 * The farthest number between two for which something holds. It does for the first, and up to some point, which should
 * be [near] or next to it.
 */
private fun farthest(from: Int, to: Int, near: Int, holds: (Int) -> Boolean): Int {
    if (holds(to)) return to
    var inside = from
    var outside = to
    val step = if (to > from) 1 else -1
    for (guess in listOf(near, near + step)) if (guess in minOf(from, to)..maxOf(from, to)) {
        if (holds(guess)) inside = guess else outside = guess
        if (outside == guess) break
    }
    // By halves, because there can be thousands of days between them.
    while (abs(outside - inside) > 1) {
        val middle = inside + (outside - inside) / 2
        if (holds(middle)) inside = middle else outside = middle
    }
    return inside
}

/** Without going beyond the last day that can be written. */
internal fun later(day: Int, days: Int): Int =
    // The sum of two numbers so far apart might not fit in 32 bits, and with 64 JavaScript takes much longer.
    if (day > 0 && days > LAST_DAY - day) LAST_DAY else if (days > LAST_DAY) sumWithinDays(day, days) else day + days

private fun sumWithinDays(day: Int, days: Int): Int = minOf(day.toLong() + days, LAST_DAY.toLong()).toInt()

/** What is known of an item once its events have been gone through. */
internal class Track(val item: String) : KnownItem {
    var memory: MemoryState? = null

    /** In a fixed schedule, the step on which it is, from 1 on. */
    var step = 0

    /** Whether it comes back the next day because of its result, and not because of its step. */
    var isBackForItsResult = false
    override var isAnswered = false
    override var lastDay = 0

    /** The highest day that was reached, if the clock has gone back since then. */
    var highestDay = 0

    /**
     * The days that have gone by on a day. With a clock that was behind, the last day goes back. Once it is right
     * again, they are counted from the last real one, and not from that one.
     */
    override fun daysSince(day: Int): Int =
        maxOf(0L, day.toLong() - (if (day >= highestDay) highestDay else lastDay)).toInt()
    override var firstSeen = 0
    override var successes = 0
    var failures = 0
    override var isMastered = false
    override var isFailing = false
    override var isExcluded = false

    /** With the rules that its section has now. It is set with the date. */
    override var lasts = 0.0
    override val factor: Double get() = decision?.factor ?: 1.0
    var fingerprint = Checksum.START
    var decision: Decision? = null

    /** The day to which something brought it closer after its date was decided. */
    var broughtTo = NEVER
    var samples = Samples()

    /** The baseline that holds. What it reflects is not counted again. */
    var through = Double.NEGATIVE_INFINITY
    var practiceThrough = Double.NEGATIVE_INFINITY

    /** When it comes back. It is computed again if a target changes. */
    override var due = NEVER

    /** Whether something is known about it. */
    override val isKnown: Boolean get() = decision != null

    fun copy() = Track(item).also {
        it.memory = memory
        it.step = step
        it.isBackForItsResult = isBackForItsResult
        it.isAnswered = isAnswered
        it.lastDay = lastDay
        it.highestDay = highestDay
        it.firstSeen = firstSeen
        it.successes = successes
        it.failures = failures
        it.isMastered = isMastered
        it.isFailing = isFailing
        it.isExcluded = isExcluded
        it.fingerprint = fingerprint
        it.decision = decision
        it.broughtTo = broughtTo
        it.samples = samples.copy()
        it.through = through
        it.practiceThrough = practiceThrough
        it.due = due
        it.lasts = lasts
    }

    fun addLine(line: String) {
        fingerprint = Checksum(fingerprint).also { it.addLine(line) }.state
    }
}

/** What does not depend on a single item, to go through its events. */
internal class Context(
    val syllabus: Syllabus,
    val model: MemoryModel,
    val targets: Targets,
    val resets: Resets,
    val withdrawn: TextMap<Unit>,
)

/** Goes through the events of an item. The same steps serve to compute it from the beginning and to add one more. */
internal class Replay(
    private val context: Context,
    private val item: String,
    private val place: SyllabusItem,
    /** Where what was expected of each usable answer is added, if anyone asks. */
    private val predictions: MutableList<Prediction>? = null,
) {
    private val rules = context.syllabus.rulesOf(place.section)
    private val reset = context.resets.latestOf(item)

    /** From the beginning, with all the events of the item that count, in the logical order. */
    fun all(entries: List<Entry>, trace: MutableList<ItemEvent>? = null): Track {
        val track = Track(item)
        val amendments = textMap<AnswerResult>()
        for (entry in entries) {
            (entry.event.fact as? Fact.Amendment)?.let { fact ->
                amendments[keyOf(fact.answer.time, fact.answer.order, fact.answer.device)] = fact.result
            }
        }
        val baselines = entries.filter { it.event.fact is Fact.Baseline && whyNot(it) == null }
        val baseline = baselineThatHolds(baselines)
        if (baseline != null) start(track, baseline)
        addPriorAnswers(track, entries, amendments)
        for (entry in entries) {
            val event = entry.event
            val fact = event.fact
            val before = track.fingerprint
            val amended = if (fact is Fact.Answer) amendments[keyOf(event)] else null
            val effect = when (fact) {
                is Fact.Baseline ->
                    whyNot(entry) ?: if (entry === baseline) Effect.CHANGED else Effect.ANOTHER_BASELINE
                // They change what others say, or nothing at all.
                is Fact.PriorAnswer, is Fact.Amendment -> null
                else -> step(track, entry, amended)
            }
            if (effect != null) {
                val known = Checksum(if (fact is Fact.Baseline) Checksum.START else before)
                trace?.add(ItemEvent(event, effect, known.toString()))
            }
        }
        return track
    }

    private fun keyOf(time: Long, order: Long, device: String?) = "$time $order ${device ?: ""}"

    private fun keyOf(answer: Event) = keyOf(answer.time, answer.order, answer.device)

    /** Why an event does not count, whatever is known about its item. */
    private fun whyNot(entry: Entry): Effect? {
        val fact = entry.event.fact
        val exercise = (fact as? Fact.Answer)?.exercise
        if (exercise != null && context.withdrawn[exercise] != null) return Effect.WITHDRAWN
        if (isRevised(fact)) return Effect.REVISED
        return if (isStartedOver(entry)) Effect.STARTED_OVER else null
    }

    fun isPast(entry: Entry): Boolean = whyNot(entry) != null

    private fun isRevised(fact: Fact): Boolean {
        val since = place.validSince ?: return false
        val version = when (fact) {
            is Fact.Answer -> fact.version
            is Fact.Introduction -> fact.version
            is Fact.Advance -> fact.version
            is Fact.Baseline -> fact.version
            else -> return false
        }
        return version == null || version < since
    }

    private fun isStartedOver(entry: Entry): Boolean {
        if (reset == null || ByPlace.compare(reset.entry, entry) < 0) return false
        val known = when (val fact = entry.event.fact) {
            is Fact.Answer -> fact.knownReset
            is Fact.Introduction -> fact.knownReset
            is Fact.Advance -> fact.knownReset
            is Fact.Exclusion -> fact.knownReset
            is Fact.Reading -> fact.knownReset
            else -> null
        }
        return context.resets.knownUpTo(known) < reset.order
    }

    private fun isInTheBaseline(track: Track, entry: Entry): Boolean {
        if (entry.place <= track.through) return true
        val fact = entry.event.fact as? Fact.Answer ?: return false
        val isRightPractice = fact.session == SessionKind.OPTIONAL_PRACTICE && fact.result != AnswerResult.INCORRECT
        return isRightPractice && entry.place <= track.practiceThrough
    }

    /** Adds an event that goes after all the others of its item. */
    fun step(track: Track, entry: Entry, amended: AnswerResult? = null): Effect {
        whyNot(entry)?.let { return it }
        val fact = entry.event.fact
        // A baseline says nothing about whether the learner set the item aside.
        if (fact !is Fact.Exclusion && isInTheBaseline(track, entry)) return Effect.IN_THE_BASELINE
        return when (fact) {
            is Fact.Answer -> answer(track, entry, fact, amended ?: fact.result)
            is Fact.Introduction -> introduce(track, entry, fact)
            is Fact.Advance -> {
                if (track.isKnown) track.broughtTo = minOf(track.broughtTo, fact.due)
                Effect.CHANGED
            }
            is Fact.Exclusion -> {
                track.isExcluded = fact.isExcluded
                Effect.CHANGED
            }
            else -> Effect.CHANGED
        }
    }

    private fun introduce(track: Track, entry: Entry, fact: Fact.Introduction): Effect {
        if (track.isKnown) return Effect.ALREADY_KNOWN
        track.memory = context.model.first(Rating.AGAIN)
        see(track, fact.day)
        track.lastDay = fact.day
        track.highestDay = fact.day
        track.decision = Decision(fact.day, date = fact.day, isFixed = true)
        track.addLine("introduction ${entry.event.order}")
        return Effect.CHANGED
    }

    private fun see(track: Track, day: Int) {
        if (!track.isKnown) track.firstSeen = day
    }

    /** What matters of an answer, recorded or rehearsed. */
    private class Given(
        val day: Int,
        val result: AnswerResult,
        val rating: Rating,
        val isPractice: Boolean = false,
        val isHelped: Boolean = false,
        val place: Double,
        val factor: Double,
        val target: Double?,
        /** The changes of the target that its device knew. */
        val known: Double? = null,
        /** The date that was stored with it, if it still holds. */
        val date: Int? = null,
        /** `null` in a rehearsal, where nothing is stored. */
        val order: Long? = null,
    )

    /** What would be known of an item after an answer that nobody has given yet, as [step] would say it. */
    fun rehearse(track: Track, day: Int, result: AnswerResult, factor: Double, target: Double): Effect =
        take(track, Given(day, result, ratingOf(result)!!, place = Double.MAX_VALUE, factor = factor, target = target))

    private fun ratingOf(result: AnswerResult): Rating? = when (result) {
        AnswerResult.INCORRECT -> Rating.AGAIN
        AnswerResult.PARTIAL -> Rating.HARD
        AnswerResult.CORRECT -> Rating.GOOD
        AnswerResult.EASY -> Rating.EASY
        AnswerResult.NOT_ASKED -> null
    }

    private fun answer(track: Track, entry: Entry, fact: Fact.Answer, result: AnswerResult): Effect {
        if (!fact.counts) return Effect.NOT_COUNTED
        if (fact.isRepeat) {
            track.samples.add(entry.place, null, true)
            return Effect.NOT_COUNTED
        }
        val rating = ratingOf(result) ?: return Effect.NOT_COUNTED
        val isUpToDate = fact.fingerprint == null || fact.fingerprint == Checksum(track.fingerprint).toString()
        return take(
            track,
            Given(
                fact.day, result, rating,
                isPractice = fact.session == SessionKind.OPTIONAL_PRACTICE,
                isHelped = fact.hints > 0 || fact.lookedAtText,
                place = entry.place,
                factor = fact.personalFactor ?: 1.0,
                target = fact.targetRetention,
                known = fact.knownTargetChange?.toDouble(),
                date = fact.due.takeIf { result == fact.result && isUpToDate },
                order = entry.event.order,
            ),
        )
    }

    private fun take(track: Track, given: Given): Effect {
        val rating = given.rating
        val onlyFailures = rules.optionalPractice == OptionalPractice.FAILURES_ONLY
        if (given.isPractice && onlyFailures && track.isKnown && rating != Rating.AGAIN) {
            count(track, given)
            takePlace(track, given)
            return Effect.CHANGED
        }
        if (track.isAnswered && track.lastDay == given.day && rules.sameDayRepeat != SameDayRepeat.COUNT) {
            if (rules.sameDayRepeat == SameDayRepeat.IGNORE || rating != Rating.AGAIN) return Effect.SAME_DAY
            // It comes back tomorrow, and its memory stays as it was.
            count(track, given)
            track.broughtTo = minOf(track.broughtTo, later(given.day, 1))
            track.step = 1
            track.isBackForItsResult = true
            fail(track)
            return Effect.CHANGED
        }
        val hadSomething = track.isKnown
        see(track, given.day)
        val days = if (hadSomething) track.daysSince(given.day) else 0
        val highestDay = if (hadSomething) track.highestDay else given.day
        track.lastDay = given.day
        track.highestDay = maxOf(highestDay, given.day)
        count(track, given)
        val isFinished = if (rules.steps == null) {
            remember(track, given, days, isFair = hadSomething && !given.isPractice)
            false
        } else moveStep(track, given, rules.steps)
        track.isAnswered = true
        track.decision = Decision(
            day = given.day,
            isTomorrow = comesBackTomorrow(rating),
            isFinished = isFinished,
            stability = track.memory?.stability ?: 1.0,
            factor = given.factor,
            step = track.step,
            place = given.place,
            known = given.known,
            target = given.target,
            date = given.date,
            limit = limitOf(track, given.day),
        )
        track.broughtTo = NEVER
        return Effect.CHANGED
    }

    private fun comesBackTomorrow(rating: Rating) =
        rating == Rating.AGAIN || rating == Rating.HARD && rules.retryPartialNextDay

    /** It is one of the last answers of its section, but says nothing about how well the learner recalls. */
    private fun takePlace(track: Track, given: Given) {
        if (given.order != null) track.samples.add(given.place, null, true)
    }

    private fun count(track: Track, given: Given) {
        if (given.rating >= Rating.GOOD) track.successes++ else if (given.rating == Rating.AGAIN) track.failures++
        if (given.order != null) track.addLine("answer ${given.order} ${given.result.written}")
    }

    private fun fail(track: Track) {
        track.isFailing = true
        track.isMastered = false
    }

    /** An item that keeps failing comes back soon even after a correct answer. */
    private fun limitOf(track: Track, day: Int): Int =
        if (struggles(track)) later(day, rules.struggling!!.days) else NEVER

    private fun struggles(track: Track): Boolean {
        val rule = rules.struggling ?: return false
        return track.failures >= rule.failures && track.failures.toLong() * 2 >= track.successes
    }

    /** Whether a correct answer on a step is the last one that a fixed schedule asks for. */
    private fun endsAt(step: Int, track: Track): Boolean {
        val steps = rules.steps ?: return false
        return step >= steps.size && rules.afterLastStep == AfterLastStep.STOP && !struggles(track)
    }

    private fun remember(track: Track, given: Given, days: Int, isFair: Boolean) {
        val model = context.model
        val rating = given.rating
        // What has just been shown starts from having been seen without being recalled.
        val before = track.memory ?: if (place.isShownFirst) model.first(Rating.AGAIN) else null
        val memory = if (before == null) model.first(rating) else model.next(before, days, rating)
        // With help, or if the learner chose the item, it does not say what would have been recalled when it was due.
        if (given.order != null) {
            val isUsable = isFair && before != null && days > 0 && !given.isHelped
            val recall = if (isUsable) model.recall(before.stability, days) else null
            track.samples.add(given.place, recall, rating != Rating.AGAIN)
            if (isUsable) predictions?.let { all ->
                // The decision is still that of the last date.
                val expected = model.recall(before.stability * track.decision!!.factor, days)
                all.add(Prediction(item, given.day, given.place, expected, recall!!, rating > Rating.AGAIN))
            }
        }
        track.memory = memory
        when (rating) {
            Rating.AGAIN -> fail(track)
            Rating.HARD -> Unit
            else -> {
                track.isFailing = false
                val span = spanOf(memory.stability, given.factor, model)
                track.isMastered = track.isMastered || span >= MASTERED_DAYS
            }
        }
    }

    /** Gives whether it does not have to come back. */
    private fun moveStep(track: Track, given: Given, steps: List<Int>): Boolean {
        val rating = given.rating
        takePlace(track, given)
        val before = track.step
        // What came back because of its result has not waited for this step yet.
        val ends = !track.isBackForItsResult && endsAt(before, track)
        track.isBackForItsResult = comesBackTomorrow(rating)
        when (rating) {
            Rating.AGAIN -> { track.step = 1; fail(track) }
            Rating.HARD -> track.step = maxOf(1, track.step)
            else -> {
                track.step = minOf(track.step + 1, steps.size)
                track.isFailing = false
                track.isMastered = track.isMastered || ends || steps[track.step - 1] >= MASTERED_DAYS
                return ends
            }
        }
        return false
    }

    /** From several baselines, the last one. If the ones before it say the same, the first of them. */
    private fun baselineThatHolds(baselines: List<Entry>): Entry? {
        if (baselines.isEmpty()) return null
        val sorted = baselines.sortedWith(
            compareBy<Entry> { it.place }.thenBy { it.event.order }
                .thenByDescending { (it.event.fact as Fact.Baseline).due }.then(ByPlace),
        )
        var n = sorted.lastIndex
        val line = lineOf(sorted[n])
        while (n > 0 && lineOf(sorted[n - 1]) == line) n--
        return sorted[n]
    }

    private fun lineOf(entry: Entry): String = with(entry.event.fact as Fact.Baseline) {
        val date = if (due == NEVER) "never" else "$due"
        val numbers = listOf(stability, difficulty).joinToString(" ") { it?.let(::decimalText) ?: "-" }
        "baseline $date ${step ?: "-"} $numbers $successes $failures"
    }

    private fun start(track: Track, entry: Entry) {
        val fact = entry.event.fact as Fact.Baseline
        track.memory = fact.stability?.let { MemoryState(it, fact.difficulty!!) }
        track.step = fact.step ?: stepFor(fact)
        // With a last step of one day, coming back the next day can be the step itself.
        track.isBackForItsResult = fact.due.toLong() - fact.day <= 1 && (rules.steps?.lastOrNull() ?: 0) > 1
        track.isAnswered = true
        track.lastDay = fact.day
        track.highestDay = fact.day
        track.firstSeen = fact.firstSeen ?: fact.day
        track.successes = fact.successes
        track.failures = fact.failures
        track.isMastered = fact.isMastered
        track.isFailing = fact.isFailing
        track.through = entry.place
        track.practiceThrough = fact.practiceThrough?.toDouble() ?: entry.place
        track.addLine(lineOf(entry))
        // What came back the next day, or had been brought closer, stays where it is.
        val canMove = fact.stability != null && !fact.isFailing && fact.due.toLong() - fact.day > 1
        track.decision = Decision(
            day = fact.day,
            isFinished = endsAt(track.step, track),
            step = track.step,
            stability = fact.stability ?: 1.0,
            factor = fact.personalFactor ?: 1.0,
            place = entry.place,
            target = fact.targetRetention,
            date = fact.due,
            limit = limitOf(track, fact.day),
            isFixed = !canMove && fact.due != NEVER,
        )
    }

    /** The last step that is not longer than the days that it had been given. */
    private fun stepFor(fact: Fact.Baseline): Int {
        val steps = rules.steps ?: return 0
        val days = fact.due.toLong() - fact.day
        return maxOf(1, steps.indexOfLast { it <= days } + 1)
    }

    /**
     * They only say how well the learner recalls, and are not counted again if the log has the answer itself. One that
     * does not count says nothing, so it cannot take the place of the prior one.
     */
    private fun addPriorAnswers(track: Track, entries: List<Entry>, amendments: TextMap<AnswerResult>) {
        if (entries.none { it.event.fact is Fact.PriorAnswer }) return
        val answered = textMap<Unit>()
        for (entry in entries) {
            val answer = entry.event.fact as? Fact.Answer ?: continue
            val result = amendments[keyOf(entry.event)] ?: answer.result
            val counts = answer.counts && !answer.isRepeat && result != AnswerResult.NOT_ASKED &&
                whyNot(entry) == null && !isInTheBaseline(track, entry)
            if (counts) answered[entry.event.time.toString()] = Unit
        }
        for (entry in entries) {
            val fact = entry.event.fact as? Fact.PriorAnswer ?: continue
            if (isStartedOver(entry) || answered[entry.event.time.toString()] != null) continue
            track.samples.add(entry.place, fact.predictedRecall, fact.result != AnswerResult.INCORRECT)
        }
    }
}

/** The whole days until the probability of recall falls to 90%, whatever the target retention. */
internal fun spanOf(stability: Double, factor: Double, model: MemoryModel): Int =
    model.interval(stability * factor, SPAN_RETENTION, Int.MAX_VALUE)

private const val SPAN_RETENTION = 0.9
