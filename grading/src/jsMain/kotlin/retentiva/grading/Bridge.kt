/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/. */

// The types of the other modules are exported too, in the same library.
@file:Suppress("NON_EXPORTABLE_TYPE")
@file:JsExport

package retentiva.grading

/*
 * What a JavaScript program sees of grading. This library has everything: the course, the history, the memory and this.
 */

import retentiva.course.Course
import retentiva.course.CourseSource
import retentiva.memory.StudyCalendar
import retentiva.progress.StudyHistory
import retentiva.progress.readEvent
import retentiva.textmap.EngineInternal

/** What the learner says after seeing the answer. [effort] is `none`, `normal`, which is the default, or `hard`. */
external interface AssessmentOfAnApp {
    val knewIt: Boolean
    val effort: String?
}

/** What is needed to grade a question of a set, and is neither in the course nor in the response. */
external interface SuppliedByAnApp {
    val assessment: AssessmentOfAnApp?

    /** What a generator made: the `type` of the exercise and the fields of that type, as in a course. */
    val generated: Any?
}

/** What the learner did. Its names are those of an `answer` in the progress format. */
external interface AttemptOfAnApp : SuppliedByAnApp {
    val response: Any?
    val blank: Boolean?
    val hints: Int?
    val doubtful: Boolean?
    val lookedAtText: Boolean?

    /** By the identifier of each question that needs it: `{ q4: { assessment: { knewIt: true } } }`. */
    val questions: Any?
}

/** Some words of a text, and where they are. The place [to] is not included. */
class PlainStretch internal constructor(val text: String, val from: Int, val to: Int)

/** [kind] is `SAME`, `ACCENT`, `CHANGED`, `MISSING` or `EXTRA`. */
class PlainLetter internal constructor(val kind: String, val written: String, val expected: String)

/** [kind] is `SAME`, `ACCENTS`, `HYPHEN`, `TYPO`, `CHANGED`, `MISSING` or `EXTRA`. */
class PlainDifference internal constructor(
    val kind: String,
    val written: PlainStretch?,
    val expected: PlainStretch?,
    val letters: Array<PlainLetter>,
)

/** What a response is worth, without looking at the conditions in which it was given. */
class PlainVerdict internal constructor(private val verdict: Verdict) {
    val result: String get() = verdict.result.written

    /** One of a closed list, such as `TYPO`, and the same in English. */
    val reason: String get() = verdict.reason.name
    val description: String get() = verdict.reason.description

    /** The right response that is closest to the one given, with the same shape. */
    val solution: Any? get() = plain(verdict.solution)

    /** The position, among the `confusables` of the exercise, of the one that was given. */
    val confusable: Int? get() = verdict.confusable
    val explanation: String? get() = verdict.explanation

    /** The names of its parts, if it has several: a number counting from 1 or, in a set, the one of the question. */
    val partNames: Array<String> get() = verdict.parts.keys.toTypedArray()
    fun part(name: String): PlainVerdict? = verdict.parts[name]?.let(::PlainVerdict)

    fun differences(): Array<PlainDifference> = verdict.differences.map { difference ->
        fun plain(stretch: Stretch?) = stretch?.run { PlainStretch(text, from, to) }
        PlainDifference(
            difference.kind.name, plain(difference.written), plain(difference.expected),
            difference.letters.map { PlainLetter(it.kind.name, it.written, it.expected) }.toTypedArray(),
        )
    }.toTypedArray()
}

class PlainGrading @JsExport.Ignore @EngineInternal constructor(private val grading: Grading) {
    /** The result to record, with the hints and the rest of the conditions. */
    val result: String get() = grading.result.written

    /** What made it lower than that of the [verdict]: `BLANK`, `HINT`, `HINTS`, `LOOKED_AT_TEXT`, `DOUBT` or `null`. */
    val limit: String? get() = grading.limit?.name
    val verdict: PlainVerdict get() = PlainVerdict(grading.verdict)

    /** Whether it makes sense to offer "my answer is also right". */
    val canAppeal: Boolean get() = grading.canAppeal

    /** What has to be recorded. The app adds the `day` and what else it knows, such as the `milliseconds`. */
    val answer: Any = plain(grading)
}

/** What a language plug-in is told about the exercise. */
class PlainAsked internal constructor(
    val exercise: String,
    val question: String?,
    val gap: Int?,
    /** `word`, `sentence`, `dictation` or `number`. */
    val answerKind: String,
    val answers: Array<String>,
    val validButNotAsked: Array<String>,
    val trains: String?,
)

class PlainSlip internal constructor(
    /** One or several of `ACCENTS`, `HYPHEN` and `TYPO`. */
    val kinds: Array<String>,
    val written: String,
    val expected: String,
    val writtenText: String,
    val expectedText: String,
)

external interface TextGradingOfAnApp {
    /** `correct`, `partial`, `incorrect` or `not-asked`. Only the learner can say `easy`. */
    val result: String

    /** In a dictation, the result of each word, in order. */
    val parts: Array<String>?
    val explanation: String?
    val solution: String?
}

/** A language plug-in written by an app. Everything can be left out. See `Language` in Kotlin. */
external interface LanguageOfAnApp {
    /** `,` or `.` */
    val decimalSign: String?
    val areEquivalent: ((written: String, accepted: String, asked: PlainAsked) -> Boolean)?
    val isAnotherWord: ((slip: PlainSlip, asked: PlainAsked) -> Boolean)?
    val gradeText: ((written: String, asked: PlainAsked) -> TextGradingOfAnApp)?
}

external interface GraderOptions {
    /** The plug-ins, by the name that the course gives them: `{ fr: french }`. */
    val languages: Any?

    /** The sign that goes before the decimals in the language of the course, if the app knows it: `,` or `.` */
    val decimalSign: String?
}

class PlainRegrading internal constructor(
    /** What has to be recorded, one by one, with `eventFor` of the calendar. */
    val amendments: Array<Any>,
    val notGraded: Int,
)

/** An answer that the learner says is right and the course did not accept. */
class PlainAppeal internal constructor(
    val item: String,
    val exercise: String,
    val response: Any?,
    val parts: Array<String>,
    val times: Int,
    val lastTime: Double,
    val version: String?,
    val isAcceptedNow: Boolean,
)

/**
 * Says whether an answer is right, and why. It stores nothing:
 *
 *     const graded = grader.grade('le-pain-1', { response: 'le pain' });
 *     const line = calendar.eventFor({ ...graded.answer, day: today }, moment);
 */
class CourseGrader private constructor(private val grader: Grader) {
    /** For the session, which grades with it. */
    @JsExport.Ignore
    @EngineInternal
    val knownGrader: Grader get() = grader

    @JsExport.Ignore
    @EngineInternal
    val knownCourse: Course get() = grader.course

    /** The plug-ins that the course asks for and the app has not given. */
    val missingLanguages: Array<String> get() = grader.missingLanguages.toTypedArray()

    /** Goes through the course now, and not the first time that something looks like a slip. */
    fun prepare() = grader.prepare()

    /** `false` if it is `external`, or a sentence or a dictation that no language plug-in grades. */
    fun canGrade(exercise: String): Boolean = grader.canGrade(exercise)

    fun grade(exercise: String, attempt: AttemptOfAnApp): PlainGrading {
        return PlainGrading(grader.grade(exercise, attemptOf(attempt)))
    }

    /**
     * What to record if the learner says "my answer is also right" about the answer of a line, or `null` if there is
     * nothing to record. With [parts], only those count as right.
     */
    fun appeal(
        calendar: StudyCalendar, line: String, parts: Array<String>? = null,
        generate: ((String, Any?, String?) -> Any?)? = null,
    ): Any? {
        require(calendar.unsafeCast<Any?>() is StudyCalendar) { "The calendar must be a StudyCalendar" }
        require(jsTypeOf(line) == "string") { "The line must be a string" }
        val event = requireNotNull(readEvent(line).event) { "The line is not an event" }
        val names = parts.unsafeCast<Any?>()
        require(names == null || kindOf(names) == "[object Array]") { "The parts must be a list, such as ['1', '2']" }
        // A number is as good as its text. For the compiler, they are already texts.
        val ofTexts = parts?.map { it.asDynamic().toString().unsafeCast<String>() }?.toSet()
        return grader.appeal(calendar.calendar, event, ofTexts, generatorOf(generate))?.let(::plain)
    }

    /**
     * What to record so that the answers of before are worth what the course and the engine say now, if it is more.
     * [generate] makes again a `generated` exercise from its identifier, the `inputs` of the answer and, if it is a
     * question of a set, which one.
     */
    fun regrade(calendar: StudyCalendar, generate: ((String, Any?, String?) -> Any?)? = null): PlainRegrading {
        require(calendar.unsafeCast<Any?>() is StudyCalendar) { "The calendar must be a StudyCalendar" }
        val regrading = grader.regrade(calendar.calendar, generatorOf(generate))
        return PlainRegrading(regrading.amendments.map(::plain).toTypedArray(), regrading.notGraded)
    }

    /** What the learner has appealed in a course, by its name in the history. It has what the learner wrote. */
    fun appeals(
        history: StudyHistory, name: String, generate: ((String, Any?, String?) -> Any?)? = null,
    ): Array<PlainAppeal> = grader.appeals(history.history.log(name), generatorOf(generate)).map {
        PlainAppeal(
            it.item, it.exercise, plain(it.response), it.parts.toTypedArray(), it.times, it.lastTime.toDouble(),
            it.version, it.isAcceptedNow,
        )
    }.toTypedArray()

    /** The response to a `spot-error` in whose text the learner pointed at a place, or `null` if there is no word. */
    fun wordAt(exercise: String, place: Int): String? = grader.wordAt(exercise, place)

    companion object {
        @JsStatic
        fun of(course: CourseSource, options: GraderOptions? = null): CourseGrader {
            require(course.unsafeCast<Any?>() is CourseSource) { "The course must be a CourseSource" }
            val known = requireNotNull(course.course) { "The course cannot be read. Its validate() says why" }
            return CourseGrader(Grader(known, languagesOf(options), signOf(options.takeIf(::isObject)?.decimalSign)))
        }
    }
}
