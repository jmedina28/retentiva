/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/. */

package retentiva.course

import retentiva.textmap.getOrPut
import retentiva.textmap.textMap

/*
 * What is not wrong, but usually makes a course less effective. It does not prevent the course from being used.
 *
 * Each kind gives a single warning, with how many times it happens and where. Nobody reads the same warning a thousand
 * times.
 */

/** Something that is not wrong, and that whoever writes the course may want to change. */
class Warning internal constructor(
    val kind: WarningKind,
    /** How many times it happens, and among how many. */
    val count: Int,
    val outOf: Int,
    locate: () -> List<Location>,
) {
    /** Where. If it is about the whole course, it is empty. */
    val locations: List<Location> by lazy(locate)

    /**
     * Whether it happens in more than half of them. Then it is how the course is made, and there is no need to list
     * them. What may be a mistake has to be looked at each time.
     */
    val isWidespread: Boolean get() = !kind.isAccident && count * 2 > outOf
}

/**
 * The kinds of warning. [reason] says why it matters and [support] what backs it. [evidence] is a heading of
 * `docs/evidence.md`, if there is one. [isAccident] tells apart what is usually a slip and not a way of writing
 * courses.
 */
enum class WarningKind(
    val description: String,
    val reason: String,
    val support: String,
    val evidence: String,
    val isAccident: Boolean = false,
) {
    SINGLE_EXERCISE(
        "items with a single exercise",
        "Being asked for the same thing in several ways prepares learners better for new questions.",
        "Moderate evidence. Nobody has established how many ways are needed",
        "asking-for-the-same-item-in-several-ways",
    ),
    DIFFERENT_ANSWERS(
        "items with two exercises of the same type whose answers have nothing in common",
        "Learners retain what they are asked and little else. If the exercises ask for different things, they are " +
            "two items, each with its own memory.",
        "Moderate evidence",
        "one-item-one-answer",
    ),
    VISIBLE_ELSEWHERE(
        "answers that can be read in full in the exercise of another item of the same reading",
        "When they are asked in a row, one gives away the other. Give both items the same \"group\" to keep " +
            "them apart.",
        "A design choice. There is no evidence that keeping them apart helps",
        "separating-similar-items",
    ),
    TELLING_LENGTH(
        "multiple-choice questions whose answer is much longer, or much shorter, than every other option",
        "They can be answered by looking at the length. Wrong options must be believable.",
        "Moderate evidence for believable options. The threshold is a design choice",
        "multiple-choice-questions",
    ),
    LONGEST_IS_CORRECT(
        "multiple-choice questions whose answer is the longest option, far more often than by chance",
        "Learners who always pick the longest option will do well without knowing anything.",
        "Moderate evidence for believable options. The threshold is a design choice",
        "multiple-choice-questions",
    ),
    MANY_GAPS(
        "exercises with more than four gaps",
        "One missed gap makes the whole answer wrong. With five, someone who knows each one 85% of the time fails " +
            "more than half of the attempts.",
        "A design choice, like counting an incomplete answer as wrong",
        "all-or-nothing",
    ),
    NO_IDENTIFIER(
        "rows without an identifier",
        "Each one gets an identifier taken from its question. Sorting the rows does not change it, and neither does " +
            "fixing an accent, a capital letter or a punctuation mark. Changing a word or a symbol does: the row " +
            "then counts as a new question, and the progress on the old one is lost.",
        "A design choice",
        "",
    ),
    NO_COURSE_IDENTIFIER(
        "this spreadsheet does not set an identifier for the course",
        "It is taken from the name of the course or, if it has none, from the name of the file. If that name " +
            "changes, it becomes another course and all the progress is lost. To set it, write \"id:\" in the first " +
            "cell of a row above the titles, and the identifier in the next one.",
        "A design choice",
        "",
    ),
    MOVED_ANSWER(
        "rows whose answer used to be that of another row",
        "If one of the columns was sorted without the others, these answers are wrong. If you corrected answers that " +
            "were in the wrong place, there is nothing to do.",
        "A design choice",
        "",
        isAccident = true,
    ),
    MOVED_PART(
        "exercises whose pairs, entries or gaps are not where they were",
        "An answer is stored in the order that they had. Those of before may count for another pair or another gap, " +
            "or stay as they were although the course accepts them now. Put them back in their order, and add the " +
            "new ones at the end.",
        "A design choice",
        "",
        isAccident = true,
    ),
    LONG_CELL(
        "cells in quotation marks that take several lines and contain the separator",
        "If a quotation mark was left there by mistake, everything up to the next one is now part of that cell, and " +
            "those rows are lost. Check that each of these cells says only what it should.",
        "A design choice",
        "",
        isAccident = true,
    ),
}

/**
 * What is not wrong with a course, but usually makes it less effective. If the version that was [published] before is
 * known, it also says which answers of a spreadsheet seem to have moved to another row, and which exercises have their
 * parts in another order.
 */
fun findWarnings(result: ReadResult, published: Course? = null): List<Warning> =
    listOfNotNull(published?.let { findMovedAnswers(result, it) }, published?.let { findMovedParts(result, it) }) +
        result.earlyWarnings + WarningFinder(result).all()

/** The same, for a course built by a program. */
fun findWarnings(course: Course): List<Warning> = findWarnings(readBuilt(course))

private class WarningFinder(private val result: ReadResult) {
    private val course = result.understood
    private val schedules = SectionTree(course).Rule { it.schedule }
    private val items = course.items.associateByText { it.id }

    /** Each exercise in use, with its position in the list. */
    private val inUse = course.exercises
        .withIndex()
        .filter { (_, exercise) -> exercise.retired != true && items[exercise.item]?.retired != true }
    private val byItem = inUse.groupByText({ it.value.item }) { it }

    /** What is asked in each of them, and where. The questions of a set count one by one. */
    private val tasksInUse: List<Pair<Task, Place>> = inUse.flatMap { (index, exercise) ->
        val place = result.place("exercises", index)
        val task = exercise.task
        if (task !is Task.QuestionSet) listOf(task to place)
        else task.questions.mapIndexed { n, question -> question.task to place + listOf("questions", n) }
    }

    fun all(): List<Warning> = listOfNotNull(
        singleExercise(), differentAnswers(), visibleElsewhere(), tellingLength(), longestIsCorrect(), manyGaps(),
    )

    private fun warning(kind: WarningKind, places: List<Place>, outOf: Int): Warning? {
        if (places.isEmpty()) return null
        return Warning(kind, places.size, outOf) { result.locate(places) }
    }

    private fun singleExercise(): Warning? {
        // What is generated is different each time, and what is external is not asked.
        val considered = course.items.withIndex().filter { (_, item) ->
            byItem[item.id]?.none { it.value.task is Task.Generated || it.value.task is Task.External } == true
        }
        val single = considered.filter { byItem.getValue(it.value.id).size == 1 }
        return warning(WarningKind.SINGLE_EXERCISE, single.map { result.place("items", it.index) }, considered.size)
    }

    /** Only exercises of the same type are compared: "three" and "3 years" are the same answer, asked in two ways. */
    private fun differentAnswers(): Warning? {
        val considered = course.items.withIndex().mapNotNull { (index, item) ->
            // An item with a fixed schedule is a whole lesson, with all its questions.
            if (schedules[item.section] is Schedule.Steps) return@mapNotNull null
            val tasksByType = byItem[item.id].orEmpty().map { it.value.task }.groupBy { it::class }.values
            val answersByType = tasksByType.map { same -> same.map { it.answers() }.filter { it.isNotEmpty() } }
            val comparable = answersByType.filter { it.size > 1 }
            if (comparable.isEmpty()) return@mapNotNull null
            index to comparable.any { same -> twoShareNothing(same.map { it.flatMap(::pieces).toTextSet() }) }
        }
        return warning(
            WarningKind.DIFFERENT_ANSWERS,
            considered.filter { it.second }.map { result.place("items", it.first) },
            considered.size,
        )
    }

    private fun twoShareNothing(answers: List<Set<String>>) = answers.indices.any { n ->
        answers
            .drop(n + 1)
            .any { other -> answers[n].isNotEmpty() && other.isNotEmpty() && answers[n].none { it in other } }
    }

    private fun visibleElsewhere(): Warning? {
        val visible = mutableListOf<Place>()
        var considered = 0
        val byReading = inUse
            .mapNotNull { one -> items[one.value.item]?.reading?.let { it to one } }
            .groupByText({ it.first }) { it.second }
        for (sameReading in byReading.values) {
            val shown = ShownTexts(sameReading.map { it.value })
            for ((index, exercise) in sameReading) {
                val answers = exercise.task
                    .answers()
                    .map(::words)
                    .filter { it.size >= WORDS_TO_RECOGNIZE_IT && it.sumOf(String::length) >= LETTERS_TO_RECOGNIZE_IT }
                if (answers.isEmpty()) continue
                considered++
                if (answers.any { answer -> shown.exercisesThatSay(answer).any { !areKeptApart(exercise, it) } }) {
                    visible += result.place("exercises", index)
                }
            }
        }
        return warning(WarningKind.VISIBLE_ELSEWHERE, visible, considered)
    }

    /**
     * What some exercises show before being answered, by every few words in a row. Comparing each one with all the
     * others would take too long.
     */
    private class ShownTexts(exercises: List<Exercise>) {
        private val byWords = textMap<MutableList<Pair<Exercise, String>>>()

        init {
            for (exercise in exercises) {
                for (text in exercise.visibleTexts().map(::words)) {
                    val shown = exercise to padded(text)
                    for (few in text.windowed(WORDS_TO_RECOGNIZE_IT).map(::asKey).toTextSet()) {
                        byWords.getOrPut(few) { mutableListOf() } += shown
                    }
                }
            }
        }

        fun exercisesThatSay(answer: List<String>): List<Exercise> =
            byWords[asKey(answer.take(WORDS_TO_RECOGNIZE_IT))]
                .orEmpty()
                .filter { (_, text) -> padded(answer) in text }
                .map { it.first }

        /** A word has no spaces, so these are the same only if the words are. */
        private fun asKey(words: List<String>) = words.joinToString(" ")

        /** With a space on each side, so that the end of a word is not taken for a whole one. */
        private fun padded(words: List<String>) = words.joinToString(" ", " ", " ")
    }

    private fun areKeptApart(one: Exercise, other: Exercise): Boolean {
        val group = items[one.item]?.group
        return one.item == other.item || group != null && group == items[other.item]?.group
    }

    /**
     * A question with one correct option among three or more: the length of that option, those of the others, and where
     * it is.
     */
    private class Lengths(val correct: Int, val others: List<Int>, val place: Place)

    private val multipleChoice: List<Lengths> = tasksInUse.mapNotNull { (task, place) ->
        val correct = (task as? Task.Choice)?.options?.getOrNull(task.correct ?: -1)
        if (correct == null || task.options.size < 3) null
        else Lengths(
            correct.text.length,
            task.options.filterIndexed { n, _ -> n != task.correct }.map { it.text.length },
            place,
        )
    }

    private fun tellingLength(): Warning? {
        fun isTelling(long: Int, short: Int) = long >= short * TIMES_LONGER && long - short >= LETTERS_LONGER
        val telling =
            multipleChoice.filter { isTelling(it.correct, it.others.max()) || isTelling(it.others.min(), it.correct) }
        return warning(WarningKind.TELLING_LENGTH, telling.map { it.place }, multipleChoice.size)
    }

    private fun longestIsCorrect(): Warning? {
        val longest = multipleChoice.filter { it.correct > it.others.max() }
        val byChance = multipleChoice.sumOf { 1.0 / (it.others.size + 1) }
        if (multipleChoice.size < QUESTIONS_TO_TELL || longest.size < byChance * TIMES_MORE_THAN_CHANCE) return null
        return warning(WarningKind.LONGEST_IS_CORRECT, longest.map { it.place }, multipleChoice.size)
    }

    private fun manyGaps(): Warning? {
        val withGaps = tasksInUse.mapNotNull { (task, place) -> (task as? Task.GapFill)?.let { it.gaps.size to place } }
        return warning(
            WarningKind.MANY_GAPS,
            withGaps.filter { (gaps, _) -> gaps > MOST_GAPS }.map { (_, place) -> place },
            withGaps.size,
        )
    }

    private companion object {
        /** A shorter answer appears elsewhere by coincidence. */
        const val WORDS_TO_RECOGNIZE_IT = 3
        const val LETTERS_TO_RECOGNIZE_IT = 10
        const val TIMES_LONGER = 1.5
        const val LETTERS_LONGER = 15

        /** With fewer questions, the longest option may be the correct one by luck. */
        const val QUESTIONS_TO_TELL = 20
        const val TIMES_MORE_THAN_CHANCE = 1.5
        const val MOST_GAPS = 4
    }
}

/** What must be answered, if it is a single thing. */
internal fun Task.answers(): List<String> = when (this) {
    is Task.Choice -> (correctOptions ?: listOfNotNull(correct)).mapNotNull { options.getOrNull(it)?.text }
    is Task.ShortAnswer -> answers + validButNotAsked.orEmpty()
    is Task.SelfAssessed -> listOfNotNull(answer)
    else -> emptyList()
}

/** What the learner sees before answering. */
private fun Exercise.visibleTexts(): List<String> = listOfNotNull(
    prompt,
    context,
    when (task) {
        is Task.TrueFalse -> task.statement
        is Task.GapFill -> task.text
        is Task.SpotError -> task.text
        else -> null
    },
)
