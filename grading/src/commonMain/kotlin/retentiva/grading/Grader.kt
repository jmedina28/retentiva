/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/. */

package retentiva.grading

import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import retentiva.course.AnswerKind
import retentiva.course.Course
import retentiva.course.CourseWritings
import retentiva.course.Exercise
import retentiva.course.SectionTree
import retentiva.course.Task
import retentiva.course.WrittenText
import retentiva.course.associateByText
import retentiva.course.placesOf
import retentiva.memory.ReviewCalendar
import retentiva.progress.AnswerResult
import retentiva.progress.Event
import retentiva.progress.Fact
import retentiva.textmap.textMap
import retentiva.textmap.textSet

/**
 * Says whether an answer is right, why, and which of its parts are. It stores nothing and asks nothing: the same
 * exercise, response and conditions always give the same.
 *
 * The [course] has to be one without errors, and [languages] has the plug-ins that its `grader` rules name. Without the
 * one that an exercise needs, words are graded with what is common to all languages, and sentences and dictations
 * cannot be graded: ask [canGrade] before using an exercise.
 */
class Grader(
    internal val course: Course,
    private val languages: Map<String, Language> = emptyMap(),
    /**
     * The sign that goes before the decimals in the language of the course, if the app knows it: a comma or a period.
     * It decides whether `1.000` is a thousand or one if the answers and the plug-in do not say it. Without it, the
     * language of the course decides or, if that one does not say it, its texts.
     */
    private val decimalSign: Char? = null,
) {
    private val exercises = textMap<Exercise>().also { all -> for (one in course.exercises) all[one.id] = one }
    private val sections = textMap<String>().also { all ->
        for (item in course.items) item.section?.let { all[item.id] = it }
    }
    private val graders = SectionTree(course).Rule { it.grader }
    private val writings = CourseWritings(course)

    // Going through the whole course takes a while, and it is needed only when somebody makes a slip.
    private val words by lazy { CourseWords(course) }

    /** The names of the plug-ins that the course asks for and the app has not given. */
    val missingLanguages: List<String> = buildList {
        val asked = (listOf(course.rules) + course.sections.orEmpty().map { it.rules }).mapNotNull { it?.grader }
        textSet(asked).forEach { name, _ -> if (name.isNotEmpty() && name !in languages) add(name) }
    }

    /**
     * Goes through the course now. If not, it is done the first time that something looks like a slip, and that answer
     * takes longer.
     */
    fun prepare() {
        words
    }

    private fun find(exercise: String): Exercise =
        requireNotNull(exercises[exercise]) { "The course has no exercise \"$exercise\"" }

    private fun languageNameOf(exercise: Exercise): String? = graders[sections[exercise.item]]?.ifEmpty { null }

    private fun languageOf(exercise: Exercise): Language? = languageNameOf(exercise)?.let { languages[it] }

    /**
     * Whether the engine can grade an exercise. It cannot if it is `external`, or if it asks for a sentence or a
     * dictation and no language plug-in grades them.
     */
    fun canGrade(exercise: String): Boolean = find(exercise).let { canGrade(it.task, languageOf(it)) }

    private fun canGrade(task: Task, language: Language?): Boolean {
        if (task is Task.External) return false
        if (task is Task.QuestionSet) return task.questions.all { canGrade(it.task, language) }
        if (task !is Task.ShortAnswer) return true
        return language?.gradesTexts == true ||
            task.answerKind != AnswerKind.SENTENCE && task.answerKind != AnswerKind.DICTATION
    }

    /**
     * Grades what a learner has just done. An [attempt] that does not fit the exercise is an
     * [IllegalArgumentException], because it is a mistake of the app and not of the learner.
     */
    fun grade(exercise: String, attempt: Attempt): Grading {
        val known = find(exercise)
        require(attempt.hints >= 0) { "The number of hints cannot be negative" }
        val isJudged = attempt.questions.isNotEmpty() || (attempt.generated ?: known.task) is Task.SelfAssessed
        require(attempt.isBlank || attempt.response != null || isJudged) {
            "There is no response to the exercise \"$exercise\". If the learner left it blank, say so"
        }
        return grade(known, attempt, null)
    }

    private fun grade(exercise: Exercise, attempt: Attempt, earlier: Earlier?): Grading {
        val language = languageOf(exercise)
        val isLanguageMissing = language == null && languageNameOf(exercise) != null
        val around = Surroundings(
            exercise.id, language, isLanguageMissing, writings, { words }, decimalSign, attempt.isBlank, earlier,
        )
        val verdict = TaskGrader(around).grade(
            exercise.task, attempt.response, Supplied(attempt.assessment, attempt.generated), exercise.citations,
            attempt.questions,
        )
        return Grading(exercise, attempt, verdict)
    }

    /**
     * What to give as the response to a `spot-error` if the learner points at a place of its text, or `null` if there
     * is no word there. If it is inside what was changed, it is all of it.
     */
    fun wordAt(exercise: String, place: Int): String? {
        val task = requireNotNull(find(exercise).task as? Task.SpotError) { "\"$exercise\" does not have a wrong word" }
        if (placesOf(task.wrongWord, task.text).any { place in it }) return task.wrongWord
        val word = WrittenText(task.text).words.firstOrNull { place in it.from until it.to } ?: return null
        // In Chinese or in Thai, where a space is not the end of a word, only what is between two of them.
        fun isSpace(n: Int) = task.text[n].isWhitespace()
        if (isSpace(place)) return null
        val from = (place downTo word.from).firstOrNull(::isSpace)?.plus(1) ?: word.from
        val to = (place until word.to).firstOrNull(::isSpace) ?: word.to
        val own = task.text.substring(from, to)
        // Of a minus sign or of something raised, on its own nobody knows what it is.
        return own.takeIf { it.length < word.to - word.from || WrittenText(it).words.singleOrNull()?.text == word.text }
    }

    /**
     * An answer of the history, graded with what the course says now, or `null` if it cannot be: the exercise is not
     * there or is another one, what the learner answered is not offered any more, only the learner could judge it, or
     * the app has not given the language plug-in.
     */
    internal fun gradeAgain(answer: Fact.Answer, generate: Generator?, keepsWhatWasRight: Boolean = false): Grading? {
        val exercise = exerciseOf(answer) ?: return null
        val attempt = attemptOf(answer, exercise, generate)
        return gradeEarlier(exercise, attempt, answer, isAppeal = false, keepsWhatWasRight)
    }

    private fun exerciseOf(answer: Fact.Answer): Exercise? =
        exercises[answer.exercise]?.takeIf { it.item == answer.item }

    private fun attemptOf(answer: Fact.Answer, exercise: Exercise, generate: Generator?) = Attempt(
        answer.response, answer.isBlank, answer.hints, answer.isDoubtful, answer.lookedAtText,
        generated = if (exercise.task is Task.Generated) generate?.generate(exercise, null, answer.inputs) else null,
        questions = (exercise.task as? Task.QuestionSet)?.questions.orEmpty()
            .filter { it.task is Task.Generated }
            .associateByText({ it.id }) { question ->
                val inputs = (answer.inputs as? JsonObject)?.get(question.id)
                Supplied(generated = generate?.generate(exercise, question.id, inputs))
            },
    )

    private fun gradeEarlier(
        exercise: Exercise, attempt: Attempt, answer: Fact.Answer, isAppeal: Boolean,
        keepsWhatWasRight: Boolean = false,
    ): Grading? {
        val isSameCourse = answer.version != null && answer.version == course.version
        val isSameVersion = course.version == answer.version
        val parts = answer.parts.orEmpty()
        return try {
            grade(exercise, attempt, Earlier(isSameCourse, isSameVersion, isAppeal, parts, keepsWhatWasRight))
        } catch (_: NotAResponse) {
            null
        }
    }

    /**
     * What to record if the learner says "my answer is also right", or `null` if there is nothing to say: nothing of
     * what is appealed was written, or it would be worth the same. A dictation is not written, because what is heard is
     * what has to be written, and neither is what goes in a gap if the course has another version now.
     *
     * In an exercise with several parts, all those that were written count as right or, if some [parts] are named,
     * only those. Each of the others is worth the better of what it was and what [regrade] would give it now. If the
     * learner appeals one after another, the parts that were named before go with those named now, so it is enough to
     * name the new ones. The hints and the doubt stay as they were.
     *
     * It is compared with what the answer is worth now in the [calendar], which needs its whole history. For a
     * `generated` exercise, [generate] makes it again.
     */
    fun appeal(
        calendar: ReviewCalendar, answer: Event, parts: Set<String>? = null, generate: Generator? = null,
    ): Fact.Amendment? {
        requireSameVersion(calendar)
        val fact = requireNotNull(answer.fact as? Fact.Answer) { "Only an answer can be appealed" }
        val exercise = exerciseOf(fact) ?: return null
        // What is generated is made only once.
        val attempt = attemptOf(fact, exercise, generate)
        val grading = gradeEarlier(exercise, attempt, fact, isAppeal = true) ?: return null
        val unknown = parts?.firstOrNull { it !in grading.verdict.parts }
        require(unknown == null) { "The exercise \"${fact.exercise}\" has no part \"$unknown\"" }
        val reference = answer.answerReference
        val amendments = calendar.history.log(calendar.course).valid.mapNotNull { it.fact as? Fact.Amendment }
            .filter { it.item == fact.item && it.answer == reference }
        val before = textSet(amendments.filter { it.by == BY_LEARNER }.flatMap { it.parts.orEmpty() })
        // In the order of the exercise. What it does not have any more is left out.
        val named = parts?.let { now ->
            grading.verdict.parts.keys.filter { it in now || now.isNotEmpty() && before[it] != null }
        }
        val again = if (isNewer(fact)) null else gradeEarlier(exercise, attempt, fact, isAppeal = false)
        val right = grading.verdict.appealed(named?.toSet(), fact.parts.orEmpty(), again?.verdict) ?: return null
        val result = grading.withConditions(right)
        if (!isBetter(result, than = amendments.lastOrNull()?.result ?: fact.result)) return null
        return Fact.Amendment(fact.item, reference, result, BY_LEARNER, named?.ifEmpty { null })
    }

    /** What is graded would be recorded with the version of the calendar, and with another one it stops counting. */
    internal fun requireSameVersion(calendar: ReviewCalendar) {
        fun named(version: String?) = if (version == null) "no version" else "the version $version"
        require(course.version == calendar.version) {
            "The grader has ${named(course.version)} of the course, and the calendar ${named(calendar.version)}. " +
                "Make both from the same course"
        }
    }
}

/**
 * Makes again the exercise of a `generated` one, or the [question] of a set that is, from its inputs, which were stored
 * with the answer. It can be `null` if it does not know how.
 */
fun interface Generator {
    fun generate(exercise: Exercise, question: String?, inputs: JsonElement?): Task?
}

/** How an answer was graded. */
class Grading internal constructor(
    private val exercise: Exercise,
    private val attempt: Attempt,
    /** What the response is worth on its own. */
    val verdict: Verdict,
) {
    private val limited = limited(verdict.result, attempt)

    /** The result to record, with the hints and the rest of the conditions. */
    val result: AnswerResult get() = limited.first

    /** What made it lower than that of the [verdict], or `null` if nothing did. */
    val limit: Limit? get() = limited.second

    /** Whether it makes sense to offer "my answer is also right". See [Grader.appeal]. */
    val canAppeal: Boolean get() = isBetter(withConditions(verdict.ifRight()), than = result)

    /** What a response that is worth [right] is worth in the conditions in which it was given. */
    internal fun withConditions(right: AnswerResult): AnswerResult = limited(right, attempt).first

    /** What has to be recorded. The app adds the time taken, the session and, if it was generated, its inputs. */
    fun answerOn(day: Int): Fact.Answer = Fact.Answer(
        item = exercise.item,
        exercise = exercise.id,
        day = day,
        result = result,
        response = attempt.response,
        isBlank = attempt.isBlank || verdict.reason == Reason.BLANK,
        parts = verdict.partResults,
        // Once the conditions have changed it, the result alone does not say what the learner said.
        assessment = attempt.assessment.takeIf {
            verdict.reason == Reason.LEARNER && !attempt.isBlank && result != verdict.result
        },
        isDoubtful = attempt.isDoubtful,
        hints = attempt.hints,
        lookedAtText = attempt.lookedAtText,
    )
}

/** The conditions only lower a result. Looking at the text counts as a hint. */
private fun limited(result: AnswerResult, attempt: Attempt): Pair<AnswerResult, Limit?> {
    if (attempt.isBlank) return AnswerResult.INCORRECT to Limit.BLANK.takeUnless { result == AnswerResult.INCORRECT }
    if (result == AnswerResult.INCORRECT || result == AnswerResult.NOT_ASKED) return result to null
    val help = attempt.hints.toLong() + if (attempt.lookedAtText) 1 else 0
    if (help > 1) return AnswerResult.INCORRECT to Limit.HINTS
    val limit = when {
        attempt.lookedAtText -> Limit.LOOKED_AT_TEXT
        help > 0 -> Limit.HINT
        attempt.isDoubtful -> Limit.DOUBT
        else -> null
    }
    return if (limit == null || result == AnswerResult.PARTIAL) result to null else AnswerResult.PARTIAL to limit
}

/** Whether a result says that the learner knew more. What is right but was not asked for says neither yes nor no. */
internal fun isBetter(result: AnswerResult, than: AnswerResult): Boolean = when (than) {
    AnswerResult.INCORRECT -> result != AnswerResult.INCORRECT
    AnswerResult.PARTIAL, AnswerResult.NOT_ASKED -> result == AnswerResult.CORRECT || result == AnswerResult.EASY
    AnswerResult.CORRECT, AnswerResult.EASY -> false
}
