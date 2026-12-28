/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/. */

package retentiva.simulator

import retentiva.course.Course
import retentiva.course.Exercise
import retentiva.course.Introduction
import retentiva.course.Item
import retentiva.course.Level
import retentiva.course.Passage
import retentiva.course.Reading
import retentiva.course.Rules
import retentiva.course.Schedule
import retentiva.course.Task
import retentiva.memory.MemoryState
import retentiva.memory.Rating
import retentiva.memory.ReviewCalendar
import retentiva.memory.syllabus
import retentiva.progress.AnswerResult
import retentiva.progress.Fact
import retentiva.progress.History
import retentiva.textmap.textMap

/** A way of studying: what the engine does, which the rules of the course say, and what is done each day. */
data class Way(
    val name: String,
    val rules: Rules,
    /**
     * A rule that is wrong on purpose: one of each four things that were forgotten is recorded as `partial`. If a
     * comparison does not notice that it is worse, it cannot be trusted. See [Comparison.counts].
     */
    val isMistaken: Boolean = false,
    /**
     * Whether each item is introduced on its own, as a word would be, and does not come from a reading. The engine then
     * starts from having seen it without recalling it. Both ways of a comparison should say the same.
     */
    val areIntroduced: Boolean = false,
    /** Makes the plan of one person, who has the course that it is given. */
    val plan: (Course) -> DailyPlan = ::DueAndFits,
)

/** The memory model, without anything that adapts it to the person or moves its dates. */
val ONLY_THE_MODEL: Way =
    Way("the model at 90%", Rules(targetRetention = 0.9, personalize = false, balanceWorkload = false))

/** Fixed steps, each one double the one before, and nothing else. */
val FIXED_STEPS: Way = Way(
    "fixed steps",
    Rules(schedule = Schedule.Steps(listOf(1, 2, 4, 8, 16, 32)), personalize = false, balanceWorkload = false),
)

/** What came of studying in one way. It is measured on the day after the last one, with the true memory. */
data class Outcome(
    /** How many items are remembered. */
    val remembered: Double,
    /** How many would be a month later, without studying. */
    val afterAMonth: Double,
    /** How many are remembered for each minute studied, or 0 if nothing was. */
    val perMinute: Double,
    /** Of each 100 items seen, how many would be remembered less than 70 times of each 100. */
    val shaky: Double,
    /** Of each 100 reviews that were due, how many were recalled. `null` if there were none. */
    val recalled: Double?,
    /** Of each 100 days studied, on how many something that was due was left undone. */
    val daysThatDidNotFit: Double,
    /** The most reviews that were due on one day. */
    val busiestDay: Double,
    /** How many items were seen. */
    val seen: Double,
    /** The minutes of each day studied. The last thing of a day is finished, so they can be a few more than planned. */
    val minutes: Double,
)

/** What somebody did, as an app would have it, and what came of it. */
class Study internal constructor(val history: History, val outcome: Outcome)

/** Somebody studies a course with that many [items] for some [days]. The same request always gives the same. */
fun study(person: Person, way: Way, days: Int, items: Int): Study {
    require(days > 0 && items >= 0) { "It needs at least one day, and the items cannot be less than none" }
    return Learner(person, way, days, items).study()
}

/** The study day on which everybody starts, a Monday. Which one it is changes nothing. */
internal const val FIRST_DAY = 20_458
internal const val COURSE = "invented"
private const val DEVICE = "invented-device"
private const val DAYS_OF_A_MONTH = 30
private const val MILLISECONDS_OF_A_DAY = 86_400_000L
private const val MILLISECONDS_OF_A_MINUTE = 60_000.0

/** What is read in 20 seconds, which is what [Costs.reading] assumes, at 180 words a minute. */
private const val WORDS_OF_A_READING = 60

/**
 * Each item comes from a reading of its own, and has no introduction, so the first answer decides its memory. Or it is
 * introduced with the same text.
 */
private fun inventedCourse(items: Int, rules: Rules, areIntroduced: Boolean) = Course(
    format = 1,
    id = COURSE,
    name = "Invented",
    rules = rules,
    readings = if (areIntroduced) null
        else listOf(Passage("text", text())).let { all ->
            List(items) { Reading("reading-$it", "Reading $it", passages = all) }
        },
    items = List(items) {
        if (areIntroduced) Item("item-$it", introduction = Introduction(text()))
        else Item("item-$it", reading = "reading-$it")
    },
    exercises = List(items) {
        Exercise("exercise-$it", "item-$it", Task.SelfAssessed("Answer"), Level.RECALL, "Question $it")
    },
)

/** The same text for all of them: nobody looks at what it says. */
private fun text() = List(WORDS_OF_A_READING) { "word" }.joinToString(" ")

/** The part of a study that nobody sees, the true memory, and the engine, which is only told the answers. */
private class Learner(private val person: Person, private val way: Way, private val days: Int, items: Int) {
    private class Seen(val number: Int, val ease: Double, var memory: MemoryState, var lastDay: Int) {
        var times = 0

        /** The last day on which it was recorded as incorrect. */
        var failedOn: Int? = null
    }

    private val truth = person.memory
    private val costs = person.habits.costs.at(person.habits.pace)

    private val course = inventedCourse(items, way.rules, way.areIntroduced)
    private val history = History("invented-study")
    private val calendar = ReviewCalendar(history, COURSE, course.syllabus())
    private val plan = way.plan(course)

    private val numbers = textMap<Int>().also { all -> course.items.forEachIndexed { n, item -> all[item.id] = n } }
    private val seen = textMap<Seen>()
    private val unseen = course.items.mapTo(mutableListOf()) { it.id }

    private var daysStudied = 0
    private var daysThatDidNotFit = 0
    private var busiestDay = 0
    private var reviews = 0
    private var recalls = 0
    private var spent = 0L

    fun study(): Study {
        for (day in 0 until days) if (person.studiesOn(day, days)) study(day)
        return Study(history, outcome())
    }

    private fun study(day: Int) {
        val today = FIRST_DAY + day
        daysStudied++
        busiestDay = maxOf(busiestDay, calendar.dueOn(today).size)
        val start = spent
        val end = start + milliseconds(person.secondsOn(day, days))
        // What has started is finished, but nothing starts if there is no time to ask it.
        while (end - spent >= milliseconds(costs.asking)) {
            val choice = plan.next(Today(today, (end - spent) / 1000.0, calendar, unseen, costs)) ?: break
            val answer = when (choice) {
                is Choice.Review -> review(choice.item, day)
                is Choice.New -> start(choice.item, day)
            }
            record(answer, today, spent - start)
            // If it was wrong, the correction goes by after the answer, and nobody writes how long it was.
            spent += answer.cost
        }
        if (calendar.dueOn(today).isNotEmpty()) daysThatDidNotFit++
    }

    /** What an app does with something that began so many milliseconds after the day did. The day is one session. */
    private fun record(answer: Answer, today: Int, began: Long) {
        val sessionStart = today * MILLISECONDS_OF_A_DAY
        val own = answer.own
        val read = milliseconds(answer.reading)
        // The moments are rounded, and not each part, so that the parts add up to what everything cost.
        val answered = milliseconds(answer.reading + costs.asking)
        if (read > 0) {
            val item = course.items[own.number]
            val fact = item.reading?.let { Fact.Reading(it, today, milliseconds = read) }
                ?: Fact.Introduction(item.id, today, milliseconds = read)
            record(fact, sessionStart + began + read)
        }
        val fact = Fact.Answer(
            course.items[own.number].id, course.exercises[own.number].id, today, answer.result,
            milliseconds = answered - read, sessionStart = sessionStart, isRepeat = own.failedOn == today,
        )
        record(fact, sessionStart + began + answered)
        if (answer.result == AnswerResult.INCORRECT) own.failedOn = today
    }

    private fun record(fact: Fact, time: Long) {
        calendar.update(history.add(COURSE, listOf(calendar.eventFor(fact, time, DEVICE))))
    }

    /** What was answered, with the seconds that it was read before and the milliseconds that all of it cost. */
    private class Answer(val own: Seen, val result: AnswerResult, val reading: Double, val cost: Long)

    private fun start(item: String, day: Int): Answer {
        val number = requireNotNull(numbers[item]) { "The course has no item \"$item\"" }
        require(unseen.remove(item)) { "\"$item\" is not new: it was already seen" }
        val luck = luck(person.number, number, 0)
        // How the first answer goes is assumed too: 15 of each 100 are wrong, and 12 more are hard.
        val rating = if (luck < 0.15) Rating.AGAIN else if (luck < 0.27) Rating.HARD else Rating.GOOD
        val own = Seen(number, easeOf(person.number, number), truth.first(rating), day)
        seen[item] = own
        return Answer(own, resultOf(rating), costs.reading, costOf(rating, costs.reading + costs.asking))
    }

    private fun review(item: String, day: Int): Answer {
        val own = requireNotNull(seen[item]) { "\"$item\" cannot be reviewed: it was not seen yet" }
        own.times++
        fun luck(draw: Draw) = luck(person.number, own.number, own.times, draw)
        val passed = day - own.lastDay
        val isRecalled = luck(Draw.RESULT) < truth.recallOn(day, person.number, own.memory, passed)
        // Assumed: one of each eight recalls is hard.
        val rating = if (!isRecalled) Rating.AGAIN else if (luck(Draw.HARD) < 0.12) Rating.HARD else Rating.GOOD
        if (calendar.state(item)!!.due <= FIRST_DAY + day) {
            reviews++
            if (isRecalled) recalls++
        }
        own.memory = truth.next(own.memory, passed, rating, own.ease)
        own.lastDay = day
        // Only what is recorded is mistaken. The person forgot it, and it took as long as anything forgotten.
        val isMistaken = way.isMistaken && !isRecalled && luck(Draw.MISTAKE) < 0.25
        val result = if (isMistaken) AnswerResult.PARTIAL else resultOf(rating)
        return Answer(own, result, reading = 0.0, costOf(rating, costs.asking))
    }

    private fun resultOf(rating: Rating) = when (rating) {
        Rating.AGAIN -> AnswerResult.INCORRECT
        Rating.HARD -> AnswerResult.PARTIAL
        else -> AnswerResult.CORRECT
    }

    private fun costOf(rating: Rating, seconds: Double) =
        milliseconds(seconds + (if (rating == Rating.AGAIN) costs.failing else 0.0))

    private fun outcome(): Outcome {
        val now = mutableListOf<Double>()
        var afterAMonth = 0.0
        seen.forEach { _, own ->
            now += truth.recall(own.memory, days - own.lastDay)
            afterAMonth += truth.recall(own.memory, days + DAYS_OF_A_MONTH - own.lastDay)
        }
        val remembered = now.sum()
        val minutes = spent / MILLISECONDS_OF_A_MINUTE
        return Outcome(
            remembered = remembered,
            afterAMonth = afterAMonth,
            perMinute = if (spent == 0L) 0.0 else remembered / minutes,
            shaky = if (now.isEmpty()) 0.0 else now.count { it < 0.7 } * 100.0 / now.size,
            recalled = if (reviews == 0) null else recalls * 100.0 / reviews,
            daysThatDidNotFit = daysThatDidNotFit * 100.0 / daysStudied,
            busiestDay = busiestDay.toDouble(),
            seen = now.size.toDouble(),
            minutes = minutes / daysStudied,
        )
    }
}
