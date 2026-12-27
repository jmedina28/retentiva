/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/. */

package retentiva.grading

import kotlinx.serialization.json.JsonElement
import retentiva.progress.AnswerResult

/** Why an answer has its result. It is a closed list, so that an app can prepare a text for each one. */
enum class Reason(val description: String) {
    ACCEPTED("it is what was asked for"),
    EQUIVALENT("the language plug-in says that it is another way of writing an accepted answer"),
    NOT_ASKED("it is right, but the exercise asks for something else"),
    NEAR_MISS("the course says that it comes close"),
    ACCENTS("an accent is wrong"),
    HYPHEN("a hyphen or an apostrophe is wrong"),
    TYPO("a word has a typing error"),
    ANOTHER_WORD("it looks like an accepted answer, but it is another word"),
    CONFUSABLE("the course says that it is easily confused with the answer"),
    DIFFERENT("it is not an accepted answer"),
    PARTS("some of its parts are not right"),
    BLANK("it was left blank"),
    LANGUAGE("the language plug-in graded it"),
    LEARNER("the learner judged it"),
}

/** What made a result lower than what the response deserved. */
enum class Limit(val description: String) {
    BLANK("the learner left it blank"),
    HINT("there was one hint"),
    HINTS("there was more than one hint"),
    LOOKED_AT_TEXT("the learner had looked at the text"),
    DOUBT("the learner marked it as doubtful"),
}

/** What a response is worth on its own, without looking at the conditions in which it was given. */
class Verdict internal constructor(
    val result: AnswerResult,
    val reason: Reason,
    /** The right response that is closest to the one given, with the same shape. */
    val solution: JsonElement,
    /** What was asked for in each part, in an exercise with several: gaps, pairs, steps or questions. */
    val parts: Map<String, Verdict> = emptyMap(),
    /** The position, among the `confusables` of the exercise, of the one that was given. */
    val confusable: Int? = null,
    /** What the language plug-in says about it. */
    val explanation: String? = null,
    private val wordResults: List<AnswerResult>? = null,
    /** Whether the learner wrote it, and could say that it is right too. */
    internal val isWritten: Boolean = false,
    /** Whether it is worth something only because what is wrong in it looks like a slip. */
    internal val isSlip: Boolean = false,
    private val scoring: (Collection<AnswerResult>) -> AnswerResult = ::allOf,
    findDifferences: () -> List<Difference> = ::emptyList,
) {
    /** How what was written differs from the solution, word by word. Empty if it does not, or if it is too long. */
    val differences: List<Difference> by lazy(LazyThreadSafetyMode.NONE, findDifferences)

    /** What is stored of the parts, or `null` if it has none. */
    val partResults: Map<String, AnswerResult>?
        get() = wordResults?.withIndex()?.associate { (n, result) -> "${n + 1}" to result }
            ?: parts.mapValues { it.value.result }.ifEmpty { null }

    /** What it would be worth if what the learner wrote were right too. */
    internal fun ifRight(): AnswerResult = when {
        isWritten -> AnswerResult.CORRECT
        parts.isEmpty() -> result
        else -> scoring(parts.values.map { it.ifRight() })
    }

    private val hasWriting: Boolean get() = isWritten || parts.values.any { it.hasWriting }

    /**
     * What it is worth after an appeal of the parts with these [names], or of all of them, or `null` if nothing of that
     * was written. Each of the other parts is worth the better of what was [stored] of it and what it is worth [again].
     */
    internal fun appealed(names: Set<String>?, stored: Map<String, AnswerResult>, again: Verdict?): AnswerResult? {
        if (parts.isEmpty()) return AnswerResult.CORRECT.takeIf { isWritten }
        var isAnythingWritten = false
        val results = parts.map { (name, part) ->
            val before = better(stored[name], again?.parts?.get(name)?.result)
            if ((names == null || name in names) && part.hasWriting) {
                isAnythingWritten = true
                better(before, part.ifRight())
            } else before
        }
        return if (isAnythingWritten) scoring(results) else null
    }
}

/** What is not known counts as wrong. */
private fun better(one: AnswerResult?, other: AnswerResult?): AnswerResult {
    val first = one ?: AnswerResult.INCORRECT
    return if (other != null && isBetter(other, than = first)) other else first
}

/** Every part has to be right. What is almost right in one of them is almost right as a whole. */
internal fun allOf(parts: Collection<AnswerResult>): AnswerResult = when {
    parts.any { it == AnswerResult.INCORRECT } -> AnswerResult.INCORRECT
    parts.any { it == AnswerResult.PARTIAL } -> AnswerResult.PARTIAL
    else -> AnswerResult.CORRECT
}
