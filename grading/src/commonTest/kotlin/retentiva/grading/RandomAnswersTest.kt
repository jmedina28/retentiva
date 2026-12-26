/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/. */

package retentiva.grading

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import retentiva.course.Task
import retentiva.course.readCourse
import retentiva.course.validate
import retentiva.progress.AnswerResult
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** How many random courses are tried. In JavaScript they take several times longer. */
internal expect val STUDIES: Int

/** Tries every one, several at the same time if the platform can. */
internal expect fun <T> tryAll(numbers: IntRange, test: (Int) -> T): List<T>

class RandomAnswersTest {
    /** What makes it likely that two texts are almost the same, or the same without looking like it. */
    private val pieces = listOf(
        "a", "á", "a\u0301", "A", "à", "e", "é", "o", "ø", "œ", "oe", "ß", "ss", "ñ", "n", "ı", "i", "İ", "σ", "ς", "Σ",
        "µ",
        "-", "–", "'", "’", " ", " ", "  ", "\u00a0", "\u200b", ".", ",", "!", "?", "…", "(", "\"", "*", "+", "%", "=",
        "\u0338", "0", "1", "00", "5", "000", "1.000", "1,5", "₂", "²", "٣", "３", "中", "か", "\u3099", "각", "ᄀ", "ᅡ",
        "-x", "f(", ")", "^2", "²", "⁺", "º", "°", "½", "≥", ">=", "!=", "→", "×", "·", "a. m.",
        "ŀ", "ﬀ", "xviii", "12/05/1978", "€", "5.10", "学", "学 生", "\ud83d\ude00", HALF, "word", "words",
        "wrod", "another", "nother", "ﬁ", "ё", "е", "й", "и",
    )

    private fun Random.text(size: Int = nextInt(1, 5)) = List(size) { pieces.random(this) }.joinToString("")
    private fun Random.texts(most: Int) = List(nextInt(1, most + 1)) { text() }
    private fun list(texts: List<String>) = JsonArray(texts.map(::JsonPrimitive))

    private fun Random.exercise(): JsonObject = JsonObject(buildMap {
        fun put(name: String, value: String) = put(name, JsonPrimitive(value))
        fun sometimes(name: String, value: () -> JsonElement) { if (nextBoolean()) put(name, value()) }
        when (nextInt(7)) {
            in 0..2 -> {
                put("type", "short-answer")
                put("answers", list(texts(3)))
                val kind = listOf("word", "number", "exact").random(this@exercise)
                put("answerKind", kind)
                sometimes("validButNotAsked") { list(texts(2)) }
                sometimes("confusables") {
                    JsonArray(texts(2).map { value ->
                        JsonObject(mapOf("value" to JsonPrimitive(value), "meaning" to JsonPrimitive("m")))
                    })
                }
                if (kind == "number") sometimes("unit") { JsonPrimitive(text(1)) }
                if (kind == "word" && nextInt(4) == 0) put("trains", ACCENTS)
            }
            3, 4 -> {
                val gaps = List(nextInt(1, 4)) { texts(2) }
                put("type", "gap-fill")
                put("text", gaps.indices.joinToString(" ") { "[[${it + 1}]]" })
                put("gaps", JsonArray(gaps.map(::list)))
                sometimes("nearMisses") { list(texts(2)) }
                if (nextInt(3) == 0) put("distractors", list(texts(3)))
                if (nextInt(3) == 0) put("gapOptions", JsonArray(gaps.map { list((it + texts(2)).distinct()) }))
            }
            5 -> {
                val options = (texts(4) + "z").distinct()
                put("type", "choice")
                put("options", list(options))
                if (nextBoolean()) put("correct", JsonPrimitive(nextInt(options.size)))
                else put("correctOptions", JsonArray(options.indices.filter { nextBoolean() }.map(::JsonPrimitive)))
            }
            else -> {
                put("type", "spot-error")
                val words = texts(4)
                put("text", words.joinToString(" "))
                put("wrongWord", words.random(this@exercise))
                put("correctWord", "x")
            }
        }
    })

    private fun Random.course(): String {
        val exercises = List(nextInt(1, 5)) { n ->
            val common = mapOf("id" to "x$n", "item" to "x", "level" to "recall", "prompt" to "?")
            JsonObject(common.mapValues { JsonPrimitive(it.value) } + exercise())
        }
        val passage = JsonObject(mapOf("id" to JsonPrimitive("1"), "text" to JsonPrimitive(text(12))))
        return JsonObject(mapOf(
            "format" to JsonPrimitive(1), "id" to JsonPrimitive("c"), "name" to JsonPrimitive("C"),
            "items" to json("""[{ "id": "x" }]"""), "exercises" to JsonArray(exercises),
            "readings" to JsonArray(listOf(JsonObject(mapOf(
                "id" to JsonPrimitive("r"), "title" to JsonPrimitive("R"), "passages" to JsonArray(listOf(passage)),
            )))),
        )).toString()
    }

    /**
     * What a course says comes out as it says, in any course in which nothing is wrong: what is accepted is right, what
     * is a wrong option is wrong, and so on.
     */
    @Test
    fun whatACourseSaysHolds() {
        val checked = tryAll(1..STUDIES) { seed -> Random(seed).run { List(10) { check(course(), seed) } }.sum() }
        assertTrue(checked.sum() > STUDIES * 10, "Only ${checked.sum()} responses were checked")
    }

    /** Gives how many responses were looked at. */
    private fun check(text: String, seed: Int): Int {
        val reading = readCourse(text)
        val course = reading.course ?: return 0
        if (validate(reading, forPublication = false).isNotEmpty()) return 0
        val grader = Grader(course)
        var count = 0
        for (exercise in course.exercises) {
            fun expect(response: JsonElement, result: AnswerResult, reason: Reason? = null) {
                val grading = grader.grade(exercise.id, Attempt(response))
                val what = "$response in ${exercise.id} of $text, with seed $seed"
                assertEquals(result, grading.result, what)
                if (reason != null) assertEquals(reason, grading.verdict.reason, what)
                count++
            }
            when (val task = exercise.task) {
                is Task.ShortAnswer -> {
                    for (one in task.answers) expect(JsonPrimitive(one), AnswerResult.CORRECT, Reason.ACCEPTED)
                    for (one in task.validButNotAsked.orEmpty()) expect(JsonPrimitive(one), AnswerResult.NOT_ASKED)
                    for (one in task.confusables.orEmpty()) {
                        expect(JsonPrimitive(one.value), AnswerResult.INCORRECT, Reason.CONFUSABLE)
                    }
                }
                is Task.GapFill -> {
                    val right = task.gaps.map { it.first() }
                    expect(list(right), AnswerResult.CORRECT)
                    for (n in task.gaps.indices) {
                        fun with(one: String) = list(right.mapIndexed { m, own -> if (n == m) one else own })
                        for (one in task.gaps[n]) expect(with(one), AnswerResult.CORRECT)
                        val near = task.nearMisses.orEmpty()
                        for (one in near) expect(with(one), AnswerResult.PARTIAL)
                        val wrong = (task.gapOptions?.get(n) ?: task.distractors).orEmpty() - task.gaps[n].toSet()
                        for (one in wrong - near.toSet()) expect(with(one), AnswerResult.INCORRECT)
                    }
                }
                is Task.Choice -> {
                    val correct = task.correctOptions
                    if (correct == null) task.options.forEachIndexed { n, option ->
                        val isRight = n == task.correct
                        val result = if (isRight) AnswerResult.CORRECT else AnswerResult.INCORRECT
                        expect(JsonPrimitive(option.text), result)
                    } else {
                        expect(list(correct.map { task.options[it].text }.reversed()), AnswerResult.CORRECT)
                        if (correct.size > 1) {
                            expect(list(correct.drop(1).map { task.options[it].text }), AnswerResult.INCORRECT)
                        }
                    }
                }
                is Task.SpotError -> {
                    expect(JsonPrimitive(task.wrongWord), AnswerResult.CORRECT)
                    val isThere = task.text.indices.any { grader.wordAt(exercise.id, it) == task.wrongWord }
                    assertTrue(isThere, "Nobody can point at the changed word of $text, with seed $seed")
                }
                else -> error("There are no others")
            }
        }
        return count
    }

    private fun Random.change(text: String): String {
        val n = nextInt(text.length + 1)
        return when (nextInt(5)) {
            0 -> text.take(n) + pieces.random(this) + text.drop(n)
            1 -> text.take(n) + text.drop(n + 1)
            2 -> text.take(n) + text.drop(n).take(2).reversed() + text.drop(n + 2)
            3 -> text
            else -> text()
        }
    }

    private fun Verdict.describe(): String {
        val own = differences.joinToString(";") { difference ->
            val letters = difference.letters.joinToString("") { "${it.kind.ordinal}${it.written}/${it.expected}" }
            "${difference.kind} ${difference.written?.run { "$text$from-$to" }} ${difference.expected?.from} $letters"
        }
        return "$result $reason $solution $own ${parts.map { it.key + it.value.describe() }}"
    }

    /** Every platform says the same about anything that is written. The number is the one that the JVM gave. */
    @Test
    fun everyPlatformGivesTheSame() {
        var digest = 0L
        var count = 0
        for (seed in 1..1500) with(Random(seed)) {
            val reading = readCourse(course())
            val course = reading.course ?: return@with
            if (validate(reading, forPublication = false).isNotEmpty()) return@with
            val grader = Grader(course)
            for (exercise in course.exercises) repeat(8) {
                val response = when (val task = exercise.task) {
                    is Task.ShortAnswer -> JsonPrimitive(change(task.answers.random(this)))
                    is Task.GapFill -> list(task.gaps.map { change(it.random(this)) })
                    else -> return@repeat
                }
                val text = grader.grade(exercise.id, Attempt(response)).verdict.describe()
                for (character in text) digest = digest * 31 + character.code
                count++
            }
        }
        assertTrue(count > 3000, "Only $count")
        assertEquals("4f453be7157e82be", digest.toString(16))
    }
}
