/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/. */

package retentiva.plan

import retentiva.course.AnswerKind
import retentiva.course.Course
import retentiva.course.Exercise
import retentiva.course.Item
import retentiva.course.Reading
import retentiva.course.Task
import retentiva.progress.AnswerResult
import retentiva.progress.Event
import retentiva.progress.Fact
import retentiva.progress.LogHistory
import retentiva.progress.SessionKind
import retentiva.progress.writeEvent
import retentiva.textmap.getOrPut
import retentiva.textmap.textMap
import kotlin.math.max
import kotlin.math.min
import kotlin.reflect.KClass

/*
 * How long things take a learner. It starts from what is assumed and moves toward what is measured in their history.
 * Each measure is a ratio: what something took, divided by what was assumed for that very thing. How the numbers are
 * chosen and combined here is a design choice.
 */

/** How many of the latest measures are averaged. */
private const val LATEST = 200

/** In milliseconds. Whoever takes longer to go on after a correction has not been reading it all the time. */
private const val LONGEST_CORRECTION = 60_000L

/** How many more say what is assumed, so that a few measures move it little. */
private const val ASSUMED_MEASURES = 20

/** A measure far above the others counts as this many times them: a phone left on the table says no more than that. */
private const val MOST_TIMES = 3

/**
 * The seconds that are assumed until something is measured, and what else is assumed with them. All of them are design
 * choices, and an app can give others. One that makes no sense is an [IllegalArgumentException].
 */
class AssumedTimes(
    // To answer, if it is recalled.
    val trueFalse: Double = 8.0,
    val choice: Double = 12.0,
    /** A `choice` with several correct options. */
    val severalAnswers: Double = 18.0,
    val shortAnswer: Double = 15.0,
    /** A `short-answer` that is a sentence or a dictation. */
    val sentence: Double = 40.0,
    val spotError: Double = 15.0,
    val selfAssessed: Double = 10.0,
    val gapFill: Double = 8.0,
    val eachGap: Double = 7.0,
    /** A `match` or an `order`, without its parts. */
    val matchOrOrder: Double = 5.0,
    /** Each pair, entry or step. */
    val eachPart: Double = 6.0,
    val generated: Double = 20.0,
    /** With 0, it is not asked by the engine. */
    val external: Double = 0.0,
    /** How many times as long it takes to answer if it is not recalled. */
    val timesIfFailed: Double = 1.25,
    // To read the correction.
    val correctionIfRecalled: Double = 3.0,
    val correctionIfFailed: Double = 20.0,
    // To read a text, and to be introduced to an item, which also has its text.
    val wordsPerMinute: Double = 180.0,
    val leastForText: Double = 5.0,
    val introduction: Double = 5.0,
    /** How many times more an item comes out on the day that it is failed. */
    val moreTimesAfterFailure: Double = 1.3,
) {
    init {
        val numbers = listOf(
            "trueFalse" to trueFalse, "choice" to choice, "severalAnswers" to severalAnswers,
            "shortAnswer" to shortAnswer, "sentence" to sentence, "spotError" to spotError,
            "selfAssessed" to selfAssessed, "gapFill" to gapFill, "eachGap" to eachGap, "matchOrOrder" to matchOrOrder,
            "eachPart" to eachPart, "generated" to generated, "external" to external, "timesIfFailed" to timesIfFailed,
            "correctionIfRecalled" to correctionIfRecalled, "correctionIfFailed" to correctionIfFailed,
            "leastForText" to leastForText, "introduction" to introduction,
            "moreTimesAfterFailure" to moreTimesAfterFailure,
        )
        for ((name, number) in numbers) {
            require(number >= 0 && number.isFinite()) { "$name must be a number, 0 or more, and it is $number" }
        }
        // The words of a text are divided by it.
        require(wordsPerMinute > 0 && wordsPerMinute.isFinite()) {
            "wordsPerMinute must be a number above 0, and it is $wordsPerMinute"
        }
    }
}

/** A course and what was recorded about it. */
class StudiedCourse(val course: Course, val log: LogHistory)

/**
 * How long things take, from everything that a learner has done, in all the courses. It needs the whole history: from a
 * snapshot, it throws [retentiva.progress.WholeHistoryNeededException].
 */
fun paceOf(studied: List<StudiedCourse>, assumed: AssumedTimes = AssumedTimes()): Pace {
    val done = studied.flatMap { one ->
        val course = KnownCourse(one.course)
        one.log.valid.filter { it.fact.takesTime }.map { Done(it, course) }
    }
    val measures = Measures(assumed)
    for (one in done.sortedWith(InOrder)) measures.add(one.event, one.course)
    return Pace(assumed, measures)
}

/** How long things take a learner, in seconds. See [paceOf]. */
class Pace internal constructor(private val assumed: AssumedTimes, measures: Measures) : TimeEstimates {
    private val generalRatio = average(measures.answers, 1.0)

    /** A type with no measures is as slow or as quick as the learner is in general. */
    private val typeRatios = measures.byType.mapValues { average(it.value, generalRatio) }
    private val afterRecallingRatio = average(measures.afterRecalling, 1.0)
    private val afterFailingRatio = average(measures.afterFailing, 1.0)
    private val readingRatio = average(measures.readings, 1.0)
    private val introducingRatio = average(measures.introductions, 1.0)

    /** How many times more an item comes out on the day that it is failed. */
    override val moreTimesAfterFailure: Double = measures.failedDays.takeLast(LATEST).let { days ->
        val usual = assumed.moreTimesAfterFailure
        // Without the limit of the median: these are counts and not times, and many of them are 0.
        usual + days.sumOf { it.more - usual } / (days.size + ASSUMED_MEASURES)
    }

    /** To be asked this, with the time of reading the correction. */
    override fun toAsk(exercise: Exercise, isRecalled: Boolean): Double {
        val answering = secondsToAnswer(exercise.task, isRecalled, assumed)
        // What is not asked has no correction either.
        if (answering == 0.0) return 0.0
        val type = typeRatios[exercise.task::class to isRecalled] ?: generalRatio
        return answering * type + toCorrect(isRecalled)
    }

    /** What a review is expected to take, if the item is recalled with that probability. */
    override fun toReview(exercise: Exercise, recall: Double): Double {
        val ifRecalled = toAsk(exercise, isRecalled = true)
        val ifFailed = toAsk(exercise, isRecalled = false) + moreTimesAfterFailure * ifRecalled
        return recall * ifRecalled + (1 - recall) * ifFailed
    }

    /** To read the correction. */
    override fun toCorrect(isRecalled: Boolean): Double =
        secondsOfCorrection(isRecalled, assumed) * if (isRecalled) afterRecallingRatio else afterFailingRatio

    override fun toRead(reading: Reading): Double = secondsToRead(reading, assumed) * readingRatio

    override fun toIntroduce(item: Item): Double = secondsToBeIntroduced(item, assumed) * introducingRatio
}

/**
 * The average of the latest measures, together with some that say [usual]. None of them counts for more than a few
 * times [usual], or a few times the median of all of them if that is more. The median is the lower one of the two in
 * the middle. The measures are kept as they are, and the limit is applied here.
 */
private fun average(measured: List<Double>, usual: Double): Double {
    val all = measured.takeLast(LATEST) + List(ASSUMED_MEASURES) { usual }
    val median = all.sorted()[(all.size - 1) / 2]
    // Never below what is usual: with a median near 0, the limit would cut nearly all, and the average would jump.
    val most = MOST_TIMES * max(median, usual)
    // Starting from what is assumed, so that with nothing measured it is exactly that.
    return usual + all.sumOf { min(it, most) - usual } / all.size
}

private fun secondsToAnswer(task: Task, isRecalled: Boolean, assumed: AssumedTimes): Double =
    secondsIfRecalled(task, assumed) * if (isRecalled) 1.0 else assumed.timesIfFailed

private fun secondsIfRecalled(task: Task, assumed: AssumedTimes): Double {
    fun ofParts(parts: Int) = assumed.matchOrOrder + assumed.eachPart * parts
    return when (task) {
        is Task.TrueFalse -> assumed.trueFalse
        is Task.Choice -> if (task.correctOptions.orEmpty().size > 1) assumed.severalAnswers else assumed.choice
        is Task.ShortAnswer ->
            if (task.answerKind == AnswerKind.SENTENCE || task.answerKind == AnswerKind.DICTATION) assumed.sentence
            else assumed.shortAnswer
        is Task.SpotError -> assumed.spotError
        is Task.SelfAssessed -> assumed.selfAssessed
        is Task.GapFill -> assumed.gapFill + assumed.eachGap * task.gaps.size
        is Task.Match -> ofParts((task.pairs ?: task.entries).orEmpty().size)
        is Task.Order -> ofParts(task.steps.size)
        is Task.QuestionSet -> task.questions.sumOf { secondsIfRecalled(it.task, assumed) }
        is Task.Generated -> assumed.generated
        is Task.External -> assumed.external
    }
}

private fun secondsOfCorrection(isRecalled: Boolean, assumed: AssumedTimes): Double =
    if (isRecalled) assumed.correctionIfRecalled else assumed.correctionIfFailed

private fun secondsToRead(texts: List<String>, assumed: AssumedTimes): Double {
    val words = texts.sumOf { halfWords(it) } / 2.0
    return max(assumed.leastForText, words * 60 / assumed.wordsPerMinute)
}

private fun secondsToRead(reading: Reading, assumed: AssumedTimes): Double =
    secondsToRead(reading.passages.map { it.text }, assumed)

private fun secondsToBeIntroduced(item: Item, assumed: AssumedTimes): Double =
    assumed.introduction + (item.introduction?.let { secondsToRead(listOf(it.text), assumed) } ?: 0.0)

/** What is looked up in a course, and its items on each day that they were asked. */
internal class KnownCourse(course: Course) {
    val id = course.id
    val exercises = textMap<Exercise>().also { all -> for (one in course.exercises) all[one.id] = one }
    val readings = textMap<Reading>().also { all -> for (one in course.readings.orEmpty()) all[one.id] = one }
    val items = textMap<Item>().also { all -> for (one in course.items) all[one.id] = one }
    val days = textMap<DayOfItem>()

    // What is assumed for each reading and item that was measured, so that the words of a text are counted once.
    val secondsOfReadings = textMap<Double>()
    val secondsOfIntroductions = textMap<Double>()
}

internal class DayOfItem {
    /** How many times it came out again because it had been failed. */
    var more = 0
}

private class Done(val event: Event, val course: KnownCourse)

private val Fact.takesTime: Boolean
    get() = when (this) {
        is Fact.Answer, is Fact.Introduction, is Fact.Reading -> true
        // One that was done by answering takes no time of its own, and does not have it.
        is Fact.Activity -> this.milliseconds != null
        else -> false
    }

/**
 * The logical order, for the events of several logs. It goes on until nothing tells two apart, so that two devices with
 * the same events add them up in the same order and get the same numbers, to the last digit.
 */
private val InOrder = Comparator<Done> { one, other ->
    compareValuesBy(
        one, other,
        { it.event.order },
        { it.event.time },
        { it.event.device },
        // Which imports brought a copy differs from one device to another.
        { writeEvent(it.event.copy(origin = emptyList())) },
        { it.course.id },
    )
}

/** What has been measured, in the order in which it happened. */
internal class Measures(private val assumed: AssumedTimes) {
    val answers = ArrayList<Double>()
    val byType = HashMap<Pair<KClass<out Task>, Boolean>, MutableList<Double>>()
    val afterRecalling = ArrayList<Double>()
    val afterFailing = ArrayList<Double>()
    val readings = ArrayList<Double>()
    val introductions = ArrayList<Double>()

    /** Each item and day that began with a failure, in a daily session. */
    val failedDays = ArrayList<DayOfItem>()

    /** The latest thing that took time on each device. */
    private val latest = textMap<Event>()

    fun add(event: Event, course: KnownCourse) {
        val device = event.device.orEmpty()
        when (val fact = event.fact) {
            is Fact.Answer -> {
                countDay(fact, course)
                addAnswer(fact, course)
                latest[device]?.let { addCorrection(it, event, fact) }
            }
            is Fact.Reading -> course.readings[fact.reading]?.let {
                val seconds = course.secondsOfReadings.getOrPut(it.id) { secondsToRead(it, assumed) }
                readings.measure(fact.milliseconds, seconds)
            }
            is Fact.Introduction -> course.items[fact.item]?.let {
                val seconds = course.secondsOfIntroductions.getOrPut(it.id) { secondsToBeIntroduced(it, assumed) }
                introductions.measure(fact.milliseconds, seconds)
            }
            else -> Unit
        }
        latest[device] = event
    }

    /** Only the daily session asks again for what is failed. What was asked by mistake is not an answer. */
    private fun countDay(fact: Fact.Answer, course: KnownCourse) {
        if (fact.session != SessionKind.DAILY || fact.result == AnswerResult.NOT_ASKED) return
        val key = "${fact.day} ${fact.item}"
        val day = course.days[key]
        if (fact.isRepeat && day != null) day.more++
        if (fact.isRepeat || day != null) return
        val first = DayOfItem()
        course.days[key] = first
        if (fact.result == AnswerResult.INCORRECT) failedDays += first
    }

    /** With the result that was recorded, which is what was on the screen, whatever was amended later. */
    private fun addAnswer(fact: Fact.Answer, course: KnownCourse) {
        if (fact.result == AnswerResult.NOT_ASKED) return
        // In a mock exam it was perhaps looked at and left for the end. It says nothing about how long failing takes.
        if (fact.isBlank && fact.session == SessionKind.MOCK_EXAM) return
        val task = course.exercises[fact.exercise]?.task ?: return
        val isRecalled = fact.result != AnswerResult.INCORRECT
        val seconds = secondsToAnswer(task, isRecalled, assumed)
        answers.measure(fact.milliseconds, seconds)
        byType.getOrPut(task::class to isRecalled) { ArrayList() }.measure(fact.milliseconds, seconds)
    }

    /**
     * The time of reading a correction is what goes from an answer to the start of the next one, if nothing else that
     * takes time was done in between, and both are of the same sitting.
     */
    private fun addCorrection(previous: Event, event: Event, fact: Fact.Answer) {
        val before = previous.fact as? Fact.Answer ?: return
        val took = fact.milliseconds ?: 0
        if (took <= 0 || before.result == AnswerResult.NOT_ASKED) return
        if (fact.sessionStart == null || fact.sessionStart != before.sessionStart) return
        // In a mock exam the corrections come at the end.
        if (fact.session != before.session || fact.session == SessionKind.MOCK_EXAM) return
        val isRecalled = before.result != AnswerResult.INCORRECT
        val measured = if (isRecalled) afterRecalling else afterFailing
        // Below zero, the clock of the device was changed. After a while, the learner was doing something else. Neither
        // is measured.
        val gap = event.time - took - previous.time
        if (gap > LONGEST_CORRECTION) return
        measured.measure(gap, secondsOfCorrection(isRecalled, assumed), leastTime = 0)
    }

    /**
     * Without a time, nothing was measured. What nothing is assumed to take cannot be compared with anything. A
     * correction can have been read in no time.
     */
    private fun MutableList<Double>.measure(milliseconds: Long?, seconds: Double, leastTime: Long = 1) {
        if (milliseconds != null && milliseconds >= leastTime && seconds > 0) add(milliseconds / (seconds * 1000))
    }
}

/**
 * Twice the words of a text, so that a character of a script without spaces is half a word. A word is what is between
 * spaces and has some letter or digit.
 */
private fun halfWords(text: String): Int {
    var halves = 0
    var isInWord = false
    var n = 0
    while (n < text.length) {
        val character = text[n++]
        var code = character.code
        if (character.isHighSurrogate() && n < text.length && text[n].isLowSurrogate()) {
            code = 0x10000 + (code - 0xD800) * 0x400 + (text[n++].code - 0xDC00)
        }
        val kind = kindOf(code)
        if (kind == A_SIGN) continue
        val isWithoutSpaces = kind == SPACELESS
        if (kind == A_SPACE || isWithoutSpaces) {
            if (isInWord) halves += 2
            isInWord = false
            if (isWithoutSpaces) halves++
        } else {
            isInWord = true
        }
    }
    return if (isInWord) halves + 2 else halves
}

// What a character is when words are counted.
private const val IN_A_WORD: Byte = 0
private const val A_SPACE: Byte = 1
private const val A_SIGN: Byte = 2
private const val SPACELESS: Byte = 3

internal fun kindOf(code: Int): Byte = if (code < OF_ONE_PLACE.size) OF_ONE_PLACE[code] else kindInRanges(code)

internal fun kindInRanges(code: Int): Byte = when {
    isAmong(code, SPACES) -> A_SPACE
    isAmong(code, NEITHER_LETTERS_NOR_DIGITS) -> A_SIGN
    isAmong(code, WITHOUT_SPACES) -> SPACELESS
    else -> IN_A_WORD
}

private fun isAmong(code: Int, ranges: Array<IntRange>): Boolean = ranges.any { code in it }

// Written here, because each platform knows the characters of a different version of Unicode.
private val SPACES = arrayOf(
    0x0000..0x0020, 0x0085..0x0085, 0x00A0..0x00A0, 0x1680..0x1680, 0x2000..0x200A, 0x2028..0x2029, 0x202F..0x202F,
    0x205F..0x205F, 0x3000..0x3000,
)

/** Punctuation, signs, pictures and accents on their own, of the scripts and blocks that are usual in a text. */
private val NEITHER_LETTERS_NOR_DIGITS = arrayOf(
    0x0021..0x002F, 0x003A..0x0040, 0x005B..0x0060, 0x007B..0x00A9, 0x00AB..0x00B4, 0x00B6..0x00B9, 0x00BB..0x00BF,
    0x00D7..0x00D7, 0x00F7..0x00F7, 0x02B9..0x036F, 0x037E..0x037E, 0x0387..0x0387,
    // Armenian, Hebrew, Arabic, Indian scripts, Thai, Burmese and Khmer.
    0x055A..0x055F, 0x0589..0x058A, 0x05BE..0x05BE, 0x05C0..0x05C0, 0x05C3..0x05C3, 0x05C6..0x05C6, 0x05F3..0x05F4,
    0x0609..0x060D, 0x061B..0x061F, 0x066A..0x066D, 0x06D4..0x06D4, 0x0964..0x0965, 0x0970..0x0970, 0x0E3F..0x0E3F,
    0x0E4F..0x0E4F, 0x0E5A..0x0E5B, 0x104A..0x104F, 0x17D4..0x17DA,
    // General punctuation, currencies, arrows, mathematics and pictures.
    0x200B..0x20FF, 0x2190..0x2BFF, 0x2E00..0x2E7F,
    // Chinese and Japanese, also in their wide and narrow forms.
    0x3001..0x3004, 0x3008..0x3020, 0x3030..0x3030, 0x303D..0x303F, 0x3099..0x309C, 0x30A0..0x30A0, 0x30FB..0x30FB,
    0xFE00..0xFE6F, 0xFEFF..0xFF0F, 0xFF1A..0xFF20, 0xFF3B..0xFF40, 0xFF5B..0xFF65, 0xFFE0..0xFFFF,
    // Half of a character, musical notation and emoji.
    0xD800..0xDFFF, 0x1D000..0x1D3FF, 0x1F000..0x1FBFF, 0xE0000..0x10FFFF,
)

/** Chinese, Japanese, Thai, Lao, Burmese and Khmer. Not Korean, which has spaces. */
private val WITHOUT_SPACES = arrayOf(
    0x0E00..0x0EFF, 0x1000..0x109F, 0x1780..0x17FF, 0x19E0..0x19FF, 0x2E80..0x2FDF, 0x3005..0x3007, 0x3021..0x312F,
    0x31A0..0x31FF, 0x3400..0x4DBF, 0x4E00..0x9FFF, 0xA9E0..0xA9FF, 0xAA60..0xAA7F, 0xF900..0xFAFF, 0xFF66..0xFF9F,
    0x20000..0x3FFFF,
)

/** What each character that takes a single place is, so that a text does not go through the ranges for each one. */
private val OF_ONE_PLACE = ByteArray(0x10000).also { all ->
    fun mark(ranges: Array<IntRange>, kind: Byte) {
        for (range in ranges) for (code in range.first..minOf(range.last, all.lastIndex)) all[code] = kind
    }
    // In this order, so that one that is in two of them is what `kindInRanges` says.
    mark(WITHOUT_SPACES, SPACELESS)
    mark(NEITHER_LETTERS_NOR_DIGITS, A_SIGN)
    mark(SPACES, A_SPACE)
}
