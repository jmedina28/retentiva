/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/. */

package retentiva.grading

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import retentiva.course.AnswerKind
import retentiva.course.Citation
import retentiva.course.CourseWritings
import retentiva.course.Piece
import retentiva.course.Task
import retentiva.course.WrittenText
import retentiva.course.associateByText
import retentiva.course.placesOf
import retentiva.progress.AnswerResult
import retentiva.textmap.TextMap
import retentiva.textmap.getOrPut
import retentiva.textmap.textMap
import retentiva.textmap.textSet

/** The response does not have the shape that its exercise needs. It is never the fault of the learner. */
internal class NotAResponse(message: String) : IllegalArgumentException(message)

/** An answer of the history, which was given with what the course said then. */
internal class Earlier(
    isSameCourse: Boolean,
    /** Whether the course has the same version as then, also if neither of them says one. */
    val isSameVersion: Boolean,
    /** Whether the learner says that it is right, and not the course. */
    val isAppeal: Boolean,
    /** What was stored of its parts. */
    val parts: Map<String, AnswerResult>,
    /** Only what grades the history again. Whoever asks what the course says now does not want it. */
    val keepsWhatWasRight: Boolean,
) {
    /** Whether something could be offered now that was not then. What the learner appeals is what was asked. */
    val isOtherCourse = !isSameCourse && !isAppeal
}

/** What is the same for an exercise and for all the questions that it has. */
internal class Surroundings(
    val exercise: String,
    val language: Language?,
    /** Whether the course asks for a language plug-in that the app has not given. */
    val isLanguageMissing: Boolean,
    val writings: CourseWritings,
    val words: () -> CourseWords,
    /** The sign that goes before the decimals, if the app says it. */
    val decimalSign: Char?,
    /** Whether the learner left everything blank. */
    val isBlank: Boolean,
    /** `null` if the answer has just been given. */
    val earlier: Earlier?,
)

/** Grades the response to one exercise, or to one of the questions of a set. */
internal class TaskGrader(private val around: Surroundings, private val question: String? = null) {
    private val exercise = around.exercise
    private val language = around.language
    private val earlier = around.earlier
    private val name = if (question == null) "exercise \"$exercise\"" else "question \"$question\" of \"$exercise\""

    private fun fail(message: String): Nothing = throw NotAResponse("The response to the $name $message")

    fun grade(
        task: Task,
        response: JsonElement?,
        supplied: Supplied,
        citations: List<Citation>?,
        ofQuestions: Map<String, Supplied> = emptyMap(),
    ): Verdict {
        val given = response?.takeUnless { isNothing(it, task) }
        return when (task) {
            is Task.SelfAssessed -> judge(task, given, supplied.assessment, citations)
            is Task.QuestionSet -> askAll(task, given, ofQuestions)
            is Task.External -> throw NotAResponse("The engine does not grade the $name, which is external")
            is Task.Generated -> {
                val made = supplied.generated
                if (made == null || made is Task.Generated) {
                    throw NotAResponse("The $name is generated. To grade it, give the exercise that its generator made")
                }
                grade(made, response, supplied, citations, ofQuestions)
            }
            else -> if (given == null) Verdict(AnswerResult.INCORRECT, Reason.BLANK, solutionOf(task))
                else gradeOne(task, given)
        }
    }

    private fun gradeOne(task: Task, given: JsonElement): Verdict {
        if (earlier?.isOtherCourse == true && dependsOnItsCourse(task)) fail("is of an earlier version of the course")
        return when (task) {
            is Task.Choice -> choose(task, given)
            is Task.TrueFalse -> decide(task, given)
            is Task.GapFill -> fill(task, given)
            is Task.ShortAnswer -> write(task, textOf(given))
            is Task.SpotError -> spot(task, textOf(given))
            is Task.Match -> match(task, given)
            is Task.Order -> order(task, given)
            is Task.QuestionSet, is Task.SelfAssessed, is Task.Generated, is Task.External ->
                error("It has no response")
        }
    }

    /**
     * The response to a `match` says what goes with each pair by its position, and a new version can have moved them.
     * What was wrong of a statement, or of a text with a changed word, can be right of the one that is there now.
     */
    private fun dependsOnItsCourse(task: Task) = task is Task.Match || task is Task.TrueFalse || task is Task.SpotError

    /** An empty list is a mistake of the app where a text goes, and an empty object is one except in a set. */
    private fun isNothing(response: JsonElement, task: Task) = when (response) {
        is JsonNull -> true
        is JsonPrimitive -> response.isString && response.content.isEmpty()
        is JsonArray -> response.isEmpty() && isAnsweredWithAList(task)
        is JsonObject -> response.isEmpty() && task is Task.QuestionSet
    }

    private fun isAnsweredWithAList(task: Task) = task is Task.GapFill || task is Task.Match || task is Task.Order ||
        task is Task.Choice && task.correctOptions != null

    private fun textOf(response: JsonElement): String =
        (response as? JsonPrimitive)?.takeIf { it.isString }?.content ?: fail("must be a text")

    private fun textsOf(response: JsonElement): List<String> =
        (response as? JsonArray)?.map { one ->
            (one as? JsonPrimitive)?.takeIf { it.isString }?.content ?: fail("must be a list of texts")
        } ?: fail("must be a list of texts")

    private fun textsOf(response: JsonElement, size: Int, what: String): List<String> {
        val texts = textsOf(response)
        if (texts.size != size) fail("must have $size texts, one for each $what, and it has ${texts.size}")
        return texts
    }

    private fun isRight(isRight: Boolean, solution: JsonElement) =
        if (isRight) Verdict(AnswerResult.CORRECT, Reason.ACCEPTED, solution)
        else Verdict(AnswerResult.INCORRECT, Reason.DIFFERENT, solution)

    private fun choose(task: Task.Choice, response: JsonElement): Verdict {
        val texts = if (task.correctOptions == null) listOf(textOf(response)) else textsOf(response)
        val options = textSet(task.options.map { it.text })
        if (texts.any { options[it] == null }) fail("must have the text of its options, and one of them is not there")
        val chosen = textSet(texts)
        if (chosen.size < texts.size) fail("has the same option twice")
        val positions = task.correctOptions ?: listOfNotNull(task.correct)
        val correct = positions.mapNotNull { task.options.getOrNull(it)?.text }
        return isRight(chosen.size == correct.size && correct.all { chosen[it] != null }, solutionOf(task))
    }

    private fun decide(task: Task.TrueFalse, response: JsonElement): Verdict {
        val said = (response as? JsonPrimitive)?.takeUnless { it.isString }?.content
        if (said != "true" && said != "false") fail("must be true or false")
        return isRight((said == "true") == task.isTrue, solutionOf(task))
    }

    private fun fill(task: Task.GapFill, response: JsonElement): Verdict {
        val texts = textsOf(response, task.gaps.size, "gap")
        val ofEveryGap = task.distractors?.let { it + task.gaps.flatten() }
        val results = texts.mapIndexed { n, text ->
            val offered = task.gapOptions?.getOrNull(n) ?: ofEveryGap
            when {
                text.isEmpty() -> Verdict(AnswerResult.INCORRECT, Reason.BLANK, JsonPrimitive(task.gaps[n].first()))
                offered != null && text in offered -> chooseForGap(task, n, text)
                // With the options of now, nobody knows whether it was typed or chosen among those of then.
                offered != null && earlier?.isOtherCourse == true -> fail("has something that is not offered now")
                else -> {
                    val asked = Asked(exercise, question, n + 1, AnswerKind.WORD, task.gaps[n], emptyList(), null)
                    val verdict = graded(text, wanted(asked, nearMisses = task.nearMisses.orEmpty()))
                    val isListed = verdict.reason == Reason.ACCEPTED || verdict.reason == Reason.NEAR_MISS
                    if (couldBeChosen(n, verdict.result) && !looksAsListed(task, n, text)) {
                        fail("could have been chosen among words that are not offered now")
                    }
                    // A phone can add a capital letter or a space to one of the wrong words that are offered.
                    val chosen = offered.orEmpty().firstOrNull { WrittenText(it).isExactly(WrittenText(text)) }
                    if (isListed || chosen == null) verdict else chooseForGap(task, n, chosen)
                }
            }
        }
        if (earlier?.isOtherCourse == true && results.size > 1) checkOrder(results.map { it.result })
        // A gap of another version may have offered words then, and nobody knows whether it was typed or chosen.
        val isUnknown = earlier?.isSameVersion == false
        return inParts(if (isUnknown) results.map { Verdict(it.result, it.reason, it.solution) } else results)
    }

    /** What was typed would have been worth more then, unless something that it matches is new. */
    private fun couldBeChosen(n: Int, now: AnswerResult) =
        earlier?.isOtherCourse == true && isBetter(now, than = resultOfGap(n) ?: AnswerResult.INCORRECT)

    /** Whether nobody could see a difference between what was given and what the author wrote for it to match. */
    private fun looksAsListed(task: Task.GapFill, n: Int, text: String): Boolean {
        val look = WrittenText(text).look
        return (task.gaps[n] + task.nearMisses.orEmpty()).any { WrittenText(it).look == look }
    }

    /**
     * What a gap was worth when it was answered, if it was stored. Of a question of a set only the whole was: to be
     * better now, all its gaps have to be better than that.
     */
    private fun resultOfGap(n: Int): AnswerResult? = earlier?.parts?.get(question ?: "${n + 1}")

    /**
     * A new version of the course can have moved the gaps. If it only accepts one answer more, the rest are worth what
     * they were. With two that are better at once, nobody knows whether they changed places.
     */
    private fun checkOrder(results: List<AnswerResult>) {
        var better = 0
        for ((n, now) in results.withIndex()) {
            val before = resultOfGap(n) ?: fail("has several gaps, and what each one was worth is not known")
            if (isBetter(now, than = before)) better++
            if (better > 1 || isBetter(before, than = now)) fail("has gaps that may have changed places")
        }
    }

    /** What is chosen has no typing errors, so it is right or it is not. */
    private fun chooseForGap(task: Task.GapFill, n: Int, text: String): Verdict {
        val accepted = task.gaps[n]
        val solution = JsonPrimitive(if (text in accepted) text else accepted.first())
        val isClose = text in task.nearMisses.orEmpty() && text !in accepted
        return if (isClose) Verdict(AnswerResult.PARTIAL, Reason.NEAR_MISS, solution)
        else isRight(text in accepted, solution)
    }

    private fun graded(text: String, wanted: Wanted): Verdict {
        val verdict = WrittenAnswer(text, wanted).grade()
        // The plug-in could say that it is another word. Without it, what was wrong would be better for good.
        if (verdict.isSlip && around.isLanguageMissing && earlier?.isAppeal == false) fail("needs its plug-in")
        return verdict
    }

    private fun wanted(
        asked: Asked, nearMisses: List<String> = emptyList(), task: Task.ShortAnswer? = null,
    ): Wanted {
        val sign by lazy(LazyThreadSafetyMode.NONE) {
            around.writings.decimalSignIn(asked.answers, areQuantities = asked.answerKind == AnswerKind.NUMBER)
                ?: language?.decimalSign ?: around.decimalSign
                ?: around.writings.ownDecimalSign
        }
        return Wanted(
            asked, nearMisses, task?.confusables.orEmpty(), task?.unit, language, { sign }, around.words,
        )
    }

    private fun write(task: Task.ShortAnswer, text: String): Verdict {
        val kind = task.answerKind ?: AnswerKind.WORD
        val asked = Asked(
            exercise, question, null, kind, task.answers, task.validButNotAsked.orEmpty(), task.trains,
        )
        val isText = kind == AnswerKind.SENTENCE || kind == AnswerKind.DICTATION
        if (!isText) return graded(text, wanted(asked, task = task))
        if (WrittenText(text).isBlank) return Verdict(AnswerResult.INCORRECT, Reason.BLANK, solutionOf(task))
        if (language?.gradesTexts != true) {
            // The learner wrote it, whether or not something can grade it now.
            if (earlier?.isAppeal == true && kind == AnswerKind.SENTENCE) {
                return Verdict(AnswerResult.INCORRECT, Reason.LANGUAGE, solutionOf(task), isWritten = true)
            }
            throw NotAResponse("No language plug-in can grade the $name. Ask canGrade before using it")
        }
        val grading = language.gradeText(text, asked)
        val written = WrittenText(text)
        // What is heard is what has to be written.
        val isHeard = kind == AnswerKind.DICTATION
        val solution = grading.solution?.let(::WrittenText) ?: closest(written, task.answers.map(::WrittenText))
        return Verdict(
            grading.result,
            Reason.LANGUAGE,
            JsonPrimitive(solution.text),
            explanation = grading.explanation,
            wordResults = grading.parts?.takeIf { isHeard },
            isWritten = !isHeard,
            findDifferences = {
                if (grading.result == AnswerResult.CORRECT) emptyList()
                else differencesOf(written, solution) { language.decimalSign }
            },
        )
    }

    /** Any word of the changed ones is enough, unless the text has it somewhere else too. */
    private fun spot(task: Task.SpotError, text: String): Verdict {
        val (changed, pointed) = WrittenText(task.wrongWord) to WrittenText(text)
        if (text == task.wrongWord) return isRight(true, solutionOf(task))
        val all = WrittenText(task.text)
        // `The dog saw the cat`: the same word, and only one of them was changed.
        val isTheOther = pointed.isExactly(changed) && all.words.any { task.text.substring(it.from, it.to) == text }
        if (isTheOther) return isRight(false, solutionOf(task))
        val times = if (pointed.isFarLongerThan(all) || pointed.words.isEmpty()) 0 else timesIn(all, pointed)
        if (times == 0) return isRight(isInside(text, task), solutionOf(task))
        val inside = if (changed.words.isEmpty()) 0 else timesIn(changed, pointed)
        return isRight(times == inside * timesIn(all, changed), solutionOf(task))
    }

    /** Whether some characters are of what was changed. In Chinese or in Thai, only the app knows what a word is. */
    private fun isInside(some: String, task: Task.SpotError): Boolean {
        val places = if (some.isBlank()) emptyList() else placesOf(some, task.text).take(2).toList()
        val place = places.firstOrNull() ?: fail("must be a word of its text")
        return places.size == 1 && placesOf(task.wrongWord, task.text).any { place.first in it && place.last in it }
    }

    private fun timesIn(text: WrittenText, some: WrittenText): Int {
        if (some.words.size > text.words.size) return 0
        fun isAt(n: Int) = some.words.indices.all { isTheSame(some.words[it], text.words[n + it]) }
        return (0..text.words.size - some.words.size).count(::isAt)
    }

    private fun isTheSame(one: Piece, other: Piece) = one.kind == other.kind && one.text == other.text

    private fun match(task: Task.Match, response: JsonElement): Verdict {
        val (lefts, rights) = sidesOf(task)
        val texts = textsOf(response, rights.size, if (task.pairs != null) "pair" else "entry")
        val offered = textSet(task.pairs?.map { it.right } ?: task.categories.orEmpty())
        if (texts.any { it.isNotEmpty() && offered[it] == null }) fail("has something that is not offered")
        // If two have the same text on the left, nobody can tell them apart, and what goes with them can be swapped.
        val pending = textMap<TextMap<Int>>()
        for (n in rights.indices) if (texts[n] != rights[n]) {
            val own = pending.getOrPut(lefts[n]) { textMap() }
            own[rights[n]] = (own[rights[n]] ?: 0) + 1
        }
        fun isSwapped(n: Int): Boolean {
            val own = pending[lefts[n]] ?: return false
            val times = own[texts[n]] ?: 0
            if (times > 0) own[texts[n]] = times - 1
            return times > 0
        }
        return inParts(texts.mapIndexed { n, text ->
            val solution = JsonPrimitive(rights[n])
            if (text.isEmpty() && rights[n].isNotEmpty()) Verdict(AnswerResult.INCORRECT, Reason.BLANK, solution)
            else isRight(text == rights[n] || isSwapped(n), solution)
        })
    }

    private fun sidesOf(task: Task.Match): Pair<List<String>, List<String>> {
        task.pairs?.let { pairs -> return pairs.map { it.left } to pairs.map { it.right } }
        val entries = task.entries.orEmpty()
        return entries.map { it.text } to entries.map { task.categories.orEmpty().getOrElse(it.category) { "" } }
    }

    private fun order(task: Task.Order, response: JsonElement): Verdict {
        val texts = textsOf(response, task.steps.size, "step")
        val left: TextMap<Int> = textMap()
        for (step in task.steps) left[step.text] = (left[step.text] ?: 0) + 1
        for (text in texts.filter { it.isNotEmpty() }) {
            val times = left[text] ?: 0
            if (times == 0) fail("must have each of its steps once")
            left[text] = times - 1
        }
        return inParts(texts.mapIndexed { n, text ->
            val solution = JsonPrimitive(task.steps[n].text)
            if (text.isEmpty() && task.steps[n].text.isNotEmpty()) {
                Verdict(AnswerResult.INCORRECT, Reason.BLANK, solution)
            } else isRight(text == task.steps[n].text, solution)
        })
    }

    /** The questions of a set. Those that are not in the response were left blank. */
    private fun askAll(task: Task.QuestionSet, response: JsonElement?, supplied: Map<String, Supplied>): Verdict {
        val responses = if (response == null) emptyMap()
            else response as? JsonObject ?: fail("must be an object, with the response to each question")
        val known = textSet(task.questions.map { it.id })
        if ((responses.keys + supplied.keys).any { known[it] == null }) {
            fail("has something for a question that is not in the set")
        }
        val parts = task.questions.associateByText({ it.id }) { question ->
            try {
                val now = TaskGrader(around, question.id).grade(
                    question.task, responses[question.id], supplied[question.id] ?: Supplied(), question.citations,
                )
                betterOfBoth(question.id, now)
            } catch (problem: NotAResponse) {
                // What cannot be graded again is worth what it was.
                val before = earlier?.parts?.get(question.id) ?: throw problem
                Verdict(before, Reason.LEARNER, solutionOf(question.task))
            }
        }
        return whole(parts, JsonObject(parts.mapValues { it.value.solution })) { score(task, it) }
    }

    /**
     * What is no longer accepted does not count for what was already answered, also if something else of the set is
     * accepted now. Only for questions: the best of each step of an `order` could be an order that never was.
     */
    private fun betterOfBoth(question: String, now: Verdict): Verdict {
        val before = earlier?.takeIf { it.keepsWhatWasRight }?.parts?.get(question) ?: return now
        return if (isBetter(now.result, than = before)) now else Verdict(before, Reason.LEARNER, now.solution)
    }

    private fun inParts(parts: List<Verdict>): Verdict = whole(
        parts.withIndex().associate { (n, part) -> "${n + 1}" to part }, JsonArray(parts.map { it.solution }), ::allOf,
    )

    private fun judge(
        task: Task.SelfAssessed, response: JsonElement?, assessment: SelfAssessment?, citations: List<Citation>?,
    ): Verdict {
        response?.let(::textOf)
        val solution = JsonPrimitive(task.answer?.takeIf { it.isNotBlank() } ?: citations?.firstOrNull()?.text)
        // Whoever left it blank has nothing to judge.
        if (assessment == null && around.isBlank) return Verdict(AnswerResult.INCORRECT, Reason.BLANK, solution)
        val said =
            assessment ?: throw NotAResponse("The learner has to judge the $name. Say what the learner said")
        val result = when {
            !said.knewIt -> AnswerResult.INCORRECT
            said.effort == Effort.HARD -> AnswerResult.PARTIAL
            said.effort == Effort.NONE -> AnswerResult.EASY
            else -> AnswerResult.CORRECT
        }
        return Verdict(result, Reason.LEARNER, solution)
    }
}

/** The response that would be right, or the first of them. */
internal fun solutionOf(task: Task): JsonElement = when (task) {
    is Task.Choice -> {
        fun text(n: Int) = JsonPrimitive(task.options.getOrNull(n)?.text)
        task.correctOptions?.let { all -> JsonArray(all.map(::text)) } ?: text(task.correct ?: -1)
    }
    is Task.TrueFalse -> JsonPrimitive(task.isTrue)
    is Task.GapFill -> JsonArray(task.gaps.map { JsonPrimitive(it.first()) })
    is Task.ShortAnswer -> JsonPrimitive(task.answers.first())
    is Task.SpotError -> JsonPrimitive(task.wrongWord)
    is Task.Match -> JsonArray(
        task.pairs?.map { JsonPrimitive(it.right) }
            ?: task.entries.orEmpty().map { JsonPrimitive(task.categories?.getOrNull(it.category)) },
    )
    is Task.Order -> JsonArray(task.steps.map { JsonPrimitive(it.text) })
    is Task.SelfAssessed -> JsonPrimitive(task.answer)
    is Task.QuestionSet -> JsonObject(task.questions.associateByText({ it.id }) { solutionOf(it.task) })
    is Task.External, is Task.Generated -> JsonNull
}

/** How many questions are right decides. Those that are almost right only serve to come close. */
private fun score(task: Task.QuestionSet, results: Collection<AnswerResult>): AnswerResult {
    val right = results.count { it == AnswerResult.CORRECT || it == AnswerResult.EASY }
    val almost = right + results.count { it == AnswerResult.PARTIAL }
    val others = results.count { it == AnswerResult.NOT_ASKED }
    fun resultWith(right: Int, almost: Int) = when {
        right >= task.passMark -> AnswerResult.CORRECT
        almost >= task.passMark || right >= (task.nearPassMark ?: Int.MAX_VALUE) -> AnswerResult.PARTIAL
        else -> AnswerResult.INCORRECT
    }
    val result = resultWith(right, almost)
    // If the result depends on something that is right but was not asked for, the learner tries again.
    return if (resultWith(right + others, almost + others) == result) result else AnswerResult.NOT_ASKED
}

/** Several parts together. */
internal fun whole(
    parts: Map<String, Verdict>, solution: JsonElement, scoring: (Collection<AnswerResult>) -> AnswerResult,
): Verdict {
    val result = scoring(parts.values.map { it.result })
    val reason = when {
        parts.values.all { it.reason == Reason.BLANK } -> Reason.BLANK
        parts.values.all { it.result == AnswerResult.CORRECT || it.result == AnswerResult.EASY } -> Reason.ACCEPTED
        else -> Reason.PARTS
    }
    return Verdict(result, reason, solution, parts, scoring = scoring)
}
