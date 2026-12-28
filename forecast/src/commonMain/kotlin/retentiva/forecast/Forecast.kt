/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/. */

package retentiva.forecast

import retentiva.memory.FactorEstimate
import retentiva.memory.KnownItem
import retentiva.memory.Rehearsal
import retentiva.memory.exp
import retentiva.memory.ln
import retentiva.plan.Habit
import retentiva.plan.RehearsedLearner
import retentiva.plan.RehearsedStudy
import retentiva.plan.StudyPlanner
import retentiva.progress.AnswerResult
import kotlin.math.max
import kotlin.math.sqrt

/** What to try in place of what the learner has now. What is left out stays as it is. */
data class WhatIf(
    /** Seven numbers, from Monday to Sunday. */
    val minutes: List<Int>? = null,
    /** A target retention for everything. */
    val target: Double? = null,
    /** Which part of the days that have minutes is studied, from 0 to 1. */
    val shareOfDays: Double? = null,
) {
    init {
        require(minutes == null || minutes.size == DAYS_OF_A_WEEK && minutes.all { it in 0..MINUTES_OF_A_DAY }) {
            "The minutes are seven numbers from 0 to $MINUTES_OF_A_DAY, from Monday to Sunday"
        }
        require(target == null || target >= LEAST_TARGET && target < 1) { "A target goes from 0.5 up to 1, without 1" }
        require(shareOfDays == null || shareOfDays > 0 && shareOfDays <= 1) {
            "The share of days is above 0 and up to 1"
        }
    }

    private companion object {
        const val DAYS_OF_A_WEEK = 7
        const val MINUTES_OF_A_DAY = 1440
        const val LEAST_TARGET = 0.5
    }
}

/** A number that nobody knows: eight of each ten rehearsals are from [low] to [high], and half are below [middle]. */
data class Range(val low: Int, val middle: Int, val high: Int)

/** What is expected of a course. */
class CourseForecast internal constructor(
    val course: String,
    /** The study day on which nothing new is left, or `null` if it is not reached in the days that were rehearsed. */
    val finished: Range?,
    /** The day of the exam, if there is one ahead. */
    val exam: Int?,
    /** How many items would be recalled on the day of the exam. */
    val recalled: Range?,
    /** How many would have been seen by then. */
    val seen: Range?,
    /** How many items are studied in all. */
    val items: Int,
)

/** What is expected of the days to come. */
class Forecast internal constructor(
    val day: Int,
    /**
     * Which part of the days that have minutes is studied, according to the last weeks. `null` if nobody knows yet, and
     * then every day has been counted.
     */
    val shareOfDays: Double?,
    val courses: List<CourseForecast>,
    /** The study day on which nothing new is left in any course. */
    val finished: Range?,
    /** The first study day at whose end no review waits, or `null` if it is not reached. */
    val caughtUp: Range?,
    /** The reviews of the next 30 days. */
    val reviews: Range,
    /** The last day that was rehearsed, in the one that went on for longest. */
    val until: Int,
)

/** The numbers of a forecast. All of them are design choices. */
data class ForecastNumbers(
    /** How many times the days to come are rehearsed, each time with another luck. */
    val rehearsals: Int = 20,
    /** The most days that are rehearsed. */
    val days: Int = 1825,
    /** How many items last for this learner more than what the model believes, as many as last less. */
    val isUneven: Boolean = true,
) {
    init {
        require(rehearsals in 1..1000) { "There can be from 1 to 1000 rehearsals" }
        require(days in 1..36_500) { "From 1 to 36500 days can be rehearsed" }
    }
}

/**
 * Rehearses the days to come with the planner of every day and a learner who forgets as the memory model predicts, some
 * items sooner than others. It records nothing.
 *
 * It takes a while, so it is done in pieces, and an app can leave it at any moment:
 *
 *     val rehearsal = ForecastRehearsal(planner, today)
 *     while (!rehearsal.isDone) rehearsal.advance(days = 50)
 *     show(rehearsal.forecast())
 */
class ForecastRehearsal(
    private val planner: StudyPlanner,
    private val day: Int,
    private val whatIf: WhatIf = WhatIf(),
    private val numbers: ForecastNumbers = ForecastNumbers(),
) {
    private val habit = planner.habitOn(day)
    private val exams = planner.examDates().mapValues { (_, exam) -> exam?.takeIf { it >= day } }
    private val ended = ArrayList<Ended>()
    private var current: Trial? = null

    /** What came of a rehearsal. */
    private class Ended(
        val finished: List<Int?>,
        val caughtUp: Int?,
        val recalled: List<Int?>,
        val seen: List<Int?>,
        val reviews: Int,
        val until: Int,
    )

    val isDone: Boolean get() = ended.size == numbers.rehearsals

    /** From 0 to 1. */
    val progress: Double get() = ended.size.toDouble() / numbers.rehearsals

    /** Rehearses some more days. Gives whether there is nothing left. */
    fun advance(days: Int): Boolean {
        require(days >= 1) { "At least one day has to be rehearsed" }
        repeat(days) {
            if (isDone) return true
            val trial = current ?: Trial(ended.size).also { current = it }
            if (trial.next()) {
                ended += trial.result()
                current = null
            }
        }
        return isDone
    }

    /** All of it at once. */
    fun finish(): Forecast {
        while (!isDone) advance(numbers.days)
        return forecast()
    }

    private inner class Trial(private val number: Int) {
        private val study: RehearsedStudy = planner.rehearsal(day, whatIf.minutes, whatIf.target)
        private val share = whatIf.shareOfDays ?: habit?.let { shareIn(number, it) } ?: 1.0
        private val learner = Luck(number, study, numbers.isUneven, share, planner.firstAnswers())
        private var today = day
        private val finished = arrayOfNulls<Int>(study.names.size)
        private val recalled = arrayOfNulls<Int>(study.names.size)
        private val seen = arrayOfNulls<Int>(study.names.size)
        private var caughtUp: Int? = null
        private var reviews = 0

        init {
            for (n in study.names.indices) if (!study.isAnyNew(n, day)) finished[n] = day
        }

        /** Rehearses a day. Gives whether it is the last one. */
        fun next(): Boolean {
            for (n in study.names.indices) if (exams[study.names[n]] == today) lookAt(n)
            val isStudied = study.minutesOn(today) > 0 && (today == day || learner.studies(today))
            if (isStudied) {
                val done = study.study(today, learner, isToday = today == day)
                if (today < day + DAYS_OF_REVIEWS) reviews += done.reviews
                if (done.waiting == 0 && caughtUp == null) caughtUp = today
                for (n in study.names.indices) if (finished[n] == null && !study.isAnyNew(n, today)) finished[n] = today
            }
            today++
            val lastExam = exams.values.filterNotNull().maxOrNull() ?: day
            val isAllKnown = finished.all { it != null } && caughtUp != null && today > lastExam
            return isAllKnown && today >= day + DAYS_OF_REVIEWS || today >= day + numbers.days
        }

        /** How many items are recalled on this day, before studying anything. */
        private fun lookAt(n: Int) {
            var sum = 0.0
            var count = 0
            for (item in 0 until study.itemCount(n)) {
                val known = study.known(n, item)?.takeIf { it.isAnswered } ?: continue
                if (!study.isStudied(n, item)) continue
                sum += learner.recall(n, item, known, today)
                count++
            }
            recalled[n] = (sum + 0.5).toInt()
            seen[n] = count
        }

        fun result() = Ended(finished.toList(), caughtUp, recalled.toList(), seen.toList(), reviews, today - 1)
    }

    /** What has come of the rehearsals that have ended, or of all of them once it [isDone]. */
    fun forecast(): Forecast {
        check(ended.isNotEmpty()) { "Nothing has been rehearsed yet. Call advance until it is done" }
        val study = planner.rehearsal(day)
        val courses = study.names.mapIndexed { n, name ->
            CourseForecast(
                name, rangeOf(ended.map { it.finished[n] }), exams[name], rangeOf(ended.map { it.recalled[n] }),
                rangeOf(ended.map { it.seen[n] }), (0 until study.itemCount(n)).count { study.isStudied(n, it) },
            )
        }
        val all = ended.map { one -> if (one.finished.any { it == null }) null else one.finished.maxOf { it!! } }
        return Forecast(
            day, habit?.share, courses, rangeOf(all), rangeOf(ended.map { it.caughtUp }),
            rangeOf(ended.map { it.reviews })!!, ended.maxOf { it.until },
        )
    }

    private companion object {
        const val DAYS_OF_REVIEWS = 30
    }
}

/**
 * From what came of each rehearsal. `null` if one of each ten did not get there. Those that did not are after all the
 * others.
 *
 * What happens is one more like them, with a place of its own among them: of twenty, it is after the second one and
 * before the last but one 17 times of each 21.
 */
internal fun rangeOf(all: List<Int?>): Range? {
    val sorted = all.map { it ?: Int.MAX_VALUE }.sorted()
    fun at(share: Double) = sorted[((share * (sorted.size + 1) + 0.5).toInt() - 1).coerceIn(sorted.indices)]
    val range = Range(at(0.1), at(0.5), at(0.9))
    return range.takeIf { it.high != Int.MAX_VALUE }
}

/**
 * Somebody who forgets as the model says, some items sooner and others later, and with some luck. How long memories
 * last for them is not known for sure either: in each rehearsal it is a little different, the more so the fewer
 * answers there are. The personal factor is corrected on the way, as it will be for real.
 */
private class Luck(
    private val number: Int,
    private val study: RehearsedStudy,
    private val isUneven: Boolean,
    private val share: Double,
    private val firstRight: List<Double>,
) : RehearsedLearner {
    private val times = study.names.indices.map { IntArray(study.itemCount(it)) }
    private val sections = study.names.indices.map { course ->
        val memory = study.memoryOf(course)
        List(memory.sections.size) { OwnFactor(memory, it, number, course) }
    }

    fun studies(day: Int): Boolean = share >= 1.0 || drawn(number, -1, day, 0) < share

    /** How many times as long as the model believes an item lasts for this learner. */
    private fun ease(course: Int, item: Int): Double =
        if (isUneven) EASES[(drawn(number, course, item, -1) * EASES.size).toInt()] else 1.0

    private fun ownFactor(course: Int, item: Int) = sections[course][study.memoryOf(course).sectionOf(item)]

    fun recall(course: Int, item: Int, known: KnownItem, day: Int): Double {
        val lasts = known.lasts / known.factor * (if (isUneven) ownFactor(course, item).real else known.factor)
        return study.model(course).recall(max(LEAST, lasts * ease(course, item)), known.daysSince(day))
    }

    override fun answer(course: Int, item: Int, known: KnownItem?, day: Int): AnswerResult {
        val time = ++times[course][item]
        val chance = if (known == null) firstRight[course] else recall(course, item, known, day)
        if (known != null && isUneven) ownFactor(course, item).takeIn()
        return when {
            drawn(number, course, item, 2 * time) >= chance -> AnswerResult.INCORRECT
            drawn(number, course, item, 2 * time + 1) < PARTLY -> AnswerResult.PARTIAL
            else -> AnswerResult.CORRECT
        }
    }

    private companion object {
        const val LEAST = 0.001
        const val PARTLY = 0.1

        /**
         * Sixteen kinds of items, all of them as frequent: a third lasts more than half as much again, or less than
         * two thirds.
         */
        val EASES = doubleArrayOf(
            0.4747, 0.5903, 0.6677, 0.7330, 0.7932, 0.8514, 0.9095, 0.9691,
            1.0319, 1.0995, 1.1746, 1.2607, 1.3642, 1.4978, 1.6942, 2.1066,
        )
    }
}

/** How long memories last for a learner in a section, compared with the model, and what the engine believes of it. */
private class OwnFactor(
    private val memory: Rehearsal,
    private val section: Int,
    private val number: Int,
    private val course: Int,
) {
    private val estimate = memory.estimateOf(section)
    private val logarithm = estimate.logarithm + estimate.deviation * normal(0)
    val real: Double = exp(logarithm)
    private val isUsed = memory.isPersonal(section)
    private var answers = estimate.answers
    private var steps = 0

    /** How far the factor is from the real one, or `null` if there is none yet. */
    private var error: Double? =
        if (isUsed && answers >= FactorEstimate.NEEDED) ln(memory.factorOf(section)) - logarithm else null

    /** One more answer. The factor is corrected little by little, as the new answers take the place of the old ones. */
    fun takeIn() {
        answers++
        if (!isUsed || answers < FactorEstimate.NEEDED || answers % STEP != 0) return
        val before = error
        val new = estimate.usualDeviation * normal(++steps)
        val now = if (before == null) new else KEPT * before + sqrt(1 - KEPT * KEPT) * new
        error = now
        memory.setFactor(section, FactorEstimate.within(exp(logarithm + now)))
    }

    private fun normal(time: Int): Double = normal(number, course * MOST_SECTIONS + section, time)

    private companion object {
        /** The factor is looked at again after so many answers, and this part of those it had looked at remains. */
        const val STEP = 50
        const val KEPT = 1 - STEP.toDouble() / FactorEstimate.WINDOW
        const val MOST_SECTIONS = 100_000
    }
}

/**
 * Which part of the days is studied in a rehearsal. A few weeks do not say it exactly, so it is a little more or a
 * little less than what they do.
 */
private fun shareIn(number: Int, habit: Habit): Double {
    val (studied, days) = habit.studied + 1.0 to habit.days + 2.0
    val deviation = sqrt(studied * (days - studied) / (days * days * (days + 1)))
    return (habit.share + deviation * normal(number, -1, 0)).coerceIn(LEAST_SHARE, 1.0)
}

private const val LEAST_SHARE = 0.02

/** One of many numbers that are around 0, nearly always from -2 to 2. It is always the same for the same three. */
private fun normal(one: Int, two: Int, three: Int): Double {
    val summed = 12
    var sum = -summed / 2.0
    for (n in 0 until summed) sum += drawn(one, two, -2 - n, three)
    return sum
}

/** A number from 0 to 1, without 1, that is always the same for the same four. */
internal fun drawn(one: Int, two: Int, three: Int, four: Int): Double {
    var h = 0x2545F491
    for (value in intArrayOf(one, two, three, four)) {
        h = (h xor value) * 0x5BD1E995
        h = h xor (h ushr 15)
        h *= 0x2C1B3C6D
        h = h xor (h ushr 12)
    }
    h *= 0x297A2D39
    h = h xor (h ushr 15)
    return h.toUInt().toDouble() / 4294967296.0
}
