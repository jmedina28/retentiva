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
    NEVER_ASKED(
        "items whose every exercise waits until they are mastered",
        "An item is mastered by answering its exercises, so these are never asked. Give each one an exercise that " +
            "does not wait.",
        "A design choice",
        "",
        isAccident = true,
    ),
    NEVER_FIRST(
        "multiple-choice questions of a course in which the first option is never correct",
        "Positions are counted from 0. If you counted them from 1, all of these answers are wrong: write 0 for the " +
            "first option, 1 for the second and so on.",
        "A design choice",
        "",
        isAccident = true,
    ),
    NOT_ONLY_A_NUMBER(
        "answers of the kind \"number\" that say something else",
        "Whoever writes 3 for \"3 g\" is marked wrong. Write only the number in \"answers\", and what it measures in " +
            "\"unit\".",
        "A design choice",
        "",
        isAccident = true,
    ),
    SAME_OPTION(
        "multiple-choice questions with two options that only differ in a space",
        "If both are the same answer, whoever chooses the other one is marked wrong.",
        "A design choice",
        "",
        isAccident = true,
    ),
    PENALTY_ADDS(
        "mock exams in which a mistake adds marks",
        "To take marks away, write a number below zero, such as -0.25.",
        "A design choice",
        "",
        isAccident = true,
    ),
    NAME_FOR_ANOTHER_ACTION(
        "activities called \"review\" or \"learn\" that do something else",
        "Every course reviews and learns, and those are the names of what does it when the course does not say so. " +
            "Whoever reads the history of the learner would take one for the other. Give the activity another name.",
        "A design choice",
        "",
        isAccident = true,
    ),
    SECTION_ONLY_OF_ITS_READING(
        "items without a section whose reading has one",
        "An item is not in the section of its reading unless it says so. Without it, the rules and the target of " +
            "that section do not apply to it, a mock exam or an activity of that section does not ask it, and it " +
            "goes on being reviewed when the learner stops studying the section. Write \"section\" in the item too.",
        "A design choice",
        "",
        isAccident = true,
    ),
    LOST_TEXT(
        "cells that have only question marks, or an error of the spreadsheet program",
        "The letters were lost when the file was saved, or a formula did not work, and learners would be asked for " +
            "that. Write the cell again, and save the sheet as \"CSV UTF-8\".",
        "A design choice",
        "",
        isAccident = true,
    ),
    TWO_IN_ONE(
        "written answers that look like two in one",
        "Whoever writes only one of them is marked wrong. Write each one on its own: one after another in " +
            "\"answers\" or, in a sheet, in a column called \"other answer\".",
        "A design choice",
        "",
        isAccident = true,
    ),
    SAME_QUESTION(
        "questions of different items that are asked with the same words and have different answers",
        "Whoever gives the answer of the other one is marked wrong. Say in the question what tells them apart, as in " +
            "\"bank (of a river)\".",
        "A design choice",
        "",
        isAccident = true,
    ),
    AMBIGUOUS_NUMBER(
        "written answers with a number that can be read in two ways, such as 1.000",
        "Whoever writes 1000 can be marked wrong, or whoever writes 1 right. List the number without separators too. " +
            "If the language of the course does not say which sign goes before the decimals, a number in its texts " +
            "that cannot be anything else, such as 1.234,5, says it. An app can say it too, with \"decimalSign\".",
        "A design choice",
        "",
        isAccident = true,
    ),
    ONLY_QUOTATION_CHANGED(
        "exercises that quote a revised passage and in which only the quotation has changed",
        "The quotation is the new one, and the answer may still be the old one. Read each one again with the new text.",
        "A design choice",
        "",
        isAccident = true,
    ),
    NOT_FROM_THE_REVISED(
        "exercises that quote a revised passage, of items that do not come from it",
        "What learners answered before the revision still counts for those items, so they will not be asked again. " +
            "Add the passage to the \"passages\" of the item or, if the quotation is only there for context, give it " +
            "the role \"context\".",
        "A design choice",
        "",
        isAccident = true,
    ),
}

/**
 * What is not wrong with a course, but usually makes it less effective. If the version that was [published] before is
 * known, it also says which answers of a spreadsheet seem to have moved to another row, which exercises have their
 * parts in another order, and what seems to be forgotten after a revision.
 */
fun findWarnings(result: ReadResult, published: Course? = null): List<Warning> =
    listOfNotNull(published?.let { findMovedAnswers(result, it) }, published?.let { findMovedParts(result, it) }) +
        published?.let { findForgotten(result, it) }.orEmpty() +
        result.earlyWarnings + WarningFinder(result).all()

/** The same, for a course built by a program. */
fun findWarnings(course: Course): List<Warning> = findWarnings(readBuilt(course))

private class WarningFinder(private val result: ReadResult) {
    private val course = result.understood
    private val tree = SectionTree(course)
    private val schedules = tree.Rule { it.schedule }
    private val graders = tree.Rule { it.grader }
    private val writings = CourseWritings(course)
    private val items = course.items.associateByText { it.id }

    /** Each exercise in use, with its position in the list. */
    private val inUse = course.exercises
        .withIndex()
        .filter { (_, exercise) -> exercise.retired != true && items[exercise.item]?.retired != true }
    private val byItem = inUse.groupByText({ it.value.item }) { it }

    private val tasksInUse: List<Pair<Task, Place>> = inUse.flatMap(::tasksOf)

    /** What is asked in an exercise, and where. The questions of a set count one by one. */
    private fun tasksOf(one: IndexedValue<Exercise>): List<Pair<Task, Place>> {
        val place = result.place("exercises", one.index)
        val task = one.value.task
        return if (task !is Task.QuestionSet) listOf(task to place)
        else task.questions.mapIndexed { n, question -> question.task to place + listOf("questions", n) }
    }

    fun all(): List<Warning> = listOfNotNull(
        singleExercise(), differentAnswers(), visibleElsewhere(), tellingLength(), longestIsCorrect(), manyGaps(),
        sectionOnlyOfItsReading(), neverAsked(), neverFirst(), notOnlyANumber(), sameOption(), penaltyAdds(),
        nameForAnotherAction(), twoInOne(), sameQuestion(), ambiguousNumber(),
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

    private fun neverAsked(): Warning? {
        val considered = course.items.withIndex().filter { (_, item) -> byItem[item.id] != null }
        val never = considered.filter { byItem.getValue(it.value.id).all { one -> one.value.availableFrom != null } }
        return warning(WarningKind.NEVER_ASKED, never.map { result.place("items", it.index) }, considered.size)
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

    /** The multiple-choice questions, those of a set included. */
    private val choices: List<Pair<Task.Choice, Place>> =
        tasksInUse.mapNotNull { (task, place) -> (task as? Task.Choice)?.let { it to place } }

    private fun neverFirst(): Warning? {
        // How likely it is that no first option is correct, if the correct ones could be anywhere.
        var byChance = 1.0
        for ((task, _) in choices) {
            val correct = task.correctOptions ?: listOfNotNull(task.correct)
            if (0 in correct) return null
            val options = task.options.size
            val right = correct.filter { it in task.options.indices }.toSet().size
            if (options > 0) byChance *= (options - right).toDouble() / options
        }
        if (byChance >= TOO_UNLIKELY) return null
        return warning(WarningKind.NEVER_FIRST, choices.map { it.second }, choices.size)
    }

    private fun notOnlyANumber(): Warning? {
        val numbers = tasksInUse.mapNotNull { (task, place) ->
            (task as? Task.ShortAnswer)?.takeIf { it.answerKind == AnswerKind.NUMBER }?.let { it to place }
        }
        val saysMore = numbers.filter { (task, _) ->
            val unit = task.unit?.let(::WrittenText)
            task.answers.any { saysMoreThanANumber(WrittenText(it), unit) }
        }
        return warning(WarningKind.NOT_ONLY_A_NUMBER, saysMore.map { it.second }, numbers.size)
    }

    private fun saysMoreThanANumber(answer: WrittenText, unit: WrittenText?): Boolean {
        // A number can be written in words.
        if (answer.text.none { it.isDigit }) return false
        val rest = answer.without(unit, answer.piecesAs(ReadAs.NUMBERS))
        return rest.any { it.kind == PieceKind.WORD || isSignOfUnit(it) }
    }

    private fun sameOption(): Warning? {
        val apart = choices.filter { (task, _) ->
            // Those that look the same are an error already.
            val looks = task.options.map { WrittenText(it.text).look }.toTextSet()
            looks.map(::joinedToNumbers).repeated().isNotEmpty()
        }
        return warning(WarningKind.SAME_OPTION, apart.map { it.second }, choices.size)
    }

    /** Without the spaces between a digit and a letter. */
    private fun joinedToNumbers(look: String) =
        look.filterIndexed { n, one -> one != ' ' || !isBetweenDigitAndLetter(look, n) }

    private fun isBetweenDigitAndLetter(look: String, space: Int): Boolean {
        // There an accent goes after its letter, and `^` before a capital one.
        var last = space - 1
        while (last > 0 && isAccent(look[last])) last--
        val before = look[last]
        val after = look.getOrNull(space + 1).takeIf { it != '^' } ?: look.getOrNull(space + 2)
        return before.isDigit && after?.isLetter() == true || before.isLetter() && after.isDigit
    }

    private fun sectionOnlyOfItsReading(): Warning? {
        val inSections = TextSet(course.readings.orEmpty().filter { it.section != null }.map { it.id })
        val considered = course.items.withIndex().filter { (_, item) ->
            item.retired != true && item.reading?.let { it in inSections } == true
        }
        val without = considered.filter { it.value.section == null }
        return warning(
            WarningKind.SECTION_ONLY_OF_ITS_READING, without.map { result.place("items", it.index) }, considered.size,
        )
    }

    private fun penaltyAdds(): Warning? {
        val exams = course.mockExams.orEmpty()
        val adding = exams.withIndex().filter { (_, exam) -> (exam.marks?.wrong ?: 0.0) > 0 }
        return warning(WarningKind.PENALTY_ADDS, adding.map { result.place("mockExams", it.index) }, exams.size)
    }

    /** Also if it is a phase that changes what it does. */
    private fun nameForAnotherAction(): Warning? {
        val plan = course.studyPlan ?: return null
        val named = plan.activities.orEmpty().withIndex()
            .map { (n, one) -> Triple(one.id, one.action, result.place("activities", n)) } +
            plan.phases.orEmpty().withIndex().flatMap { (n, phase) ->
                phase.overrides.mapNotNull { (id, change) ->
                    change.action?.let { Triple(id, it, result.place("phases", n) + listOf("overrides", id)) }
                }
            }
        val other = named.filter { (id, action) -> usualActions[id]?.let { it != action } == true }
        return warning(WarningKind.NAME_FOR_ANOTHER_ACTION, other.map { it.third }, named.size)
    }

    private fun twoInOne(): Warning? {
        val written = tasksInUse.mapNotNull { (task, place) ->
            (task as? Task.ShortAnswer)
                ?.takeIf { it.answerKind in listOf(null, AnswerKind.WORD, AnswerKind.EXACT) }
                ?.let { it to place }
        }
        val two = written.filter { (task, _) -> task.answers.any(::looksLikeTwo) }
        return warning(WarningKind.TWO_IN_ONE, two.map { it.second }, written.size)
    }

    /** `walk / stroll`, but not `km/h` or `1 / 2`. */
    private fun looksLikeTwo(answer: String): Boolean {
        val letter = answer.indexOfFirst { it.isLetter() }
        if (letter < 0) return false
        val bar = answer.indexOf(BETWEEN_ANSWERS, letter)
        return bar >= 0 && answer.substring(bar + BETWEEN_ANSWERS.length).any { it.isLetter() }
    }

    /** A question that is shown with nothing but its prompt. */
    private class Asked(val prompt: String, val item: String, val answers: List<String>, val index: Int) {
        var isConfusable = false
    }

    private fun sameQuestion(): Warning? {
        val asked = inUse.mapNotNull { (index, exercise) ->
            val task = exercise.task
            if (task !is Task.ShortAnswer && task !is Task.SelfAssessed) return@mapNotNull null
            if (exercise.context != null || !exercise.media.isNullOrEmpty() || exercise.speech != null) {
                return@mapNotNull null
            }
            val answers = task.answers().map(::plain)
            // Accents tell two questions apart, as in "ano" and "año". Capital letters do not.
            val small = exercise.prompt.asIterable().joinToString("") { it.toLowercase() }
            if (answers.isEmpty()) null else Asked(WrittenText(small).look, exercise.item, answers, index)
        }
        for (same in asked.groupByText({ it.prompt }) { it }.values) {
            if (same.all { it.item == same.first().item }) continue
            // Which answers are of more than one item, without comparing each question with all the others.
            val itemOf = textMap<String>()
            val shared = TextSet()
            for (one in same) for (answer in one.answers) {
                if (itemOf.getOrPut(answer) { one.item } != one.item) shared += answer
            }
            for (one in same) one.isConfusable = one.answers.none { it in shared }
        }
        val places = asked.filter { it.isConfusable }.map { result.place("exercises", it.index) }
        return warning(WarningKind.SAME_QUESTION, places, asked.size)
    }

    private fun ambiguousNumber(): Warning? {
        val places = mutableListOf<Place>()
        var written = 0
        for (one in inUse) {
            // A language plug-in can say which sign it is.
            val hasPlugIn = !graders[items[one.value.item]?.section].isNullOrBlank()
            for ((task, place) in tasksOf(one)) {
                val (how, accepted) = typedAnswers(task) ?: continue
                written++
                val unit = (task as? Task.ShortAnswer)?.unit
                if (!hasPlugIn && accepted.any { hasNumberInDoubt(it, how, unit) }) places += place
            }
        }
        return warning(WarningKind.AMBIGUOUS_NUMBER, places, written)
    }

    /** What is accepted where words or a number are typed, gap by gap, and how it is read. */
    private fun typedAnswers(task: Task): Pair<ReadAs, List<List<String>>>? = when {
        task is Task.ShortAnswer && task.answerKind == AnswerKind.NUMBER -> ReadAs.NUMBERS to listOf(task.answers)
        task is Task.ShortAnswer && (task.answerKind == null || task.answerKind == AnswerKind.WORD) ->
            ReadAs.WORDS to listOf(task.answers)
        task is Task.GapFill && task.gapOptions.isNullOrEmpty() && task.distractors.isNullOrEmpty() ->
            ReadAs.WORDS to task.gaps
        else -> null
    }

    /**
     * Whether some number of the [answers] can be a thousand or one, nothing says which, and no other answer lists it
     * in a way that is only one of them.
     */
    private fun hasNumberInDoubt(answers: List<String>, how: ReadAs, unit: String?): Boolean {
        val numbers = answers.map { answer ->
            answer to WrittenText(answer).piecesAs(how).mapNotNull { piece -> piece.number?.takeIf { it.isAmbiguous } }
        }
        val (ambiguous, clear) = numbers.partition { it.second.isNotEmpty() }
        if (ambiguous.isEmpty()) return false
        if (writings.decimalSignIn(answers, areQuantities = how == ReadAs.NUMBERS) != null) return false
        val others = clear.map { WrittenText(it.first) }
        val unitText = unit?.let(::WrittenText)
        return ambiguous.any { (answer, inIt) ->
            val written = WrittenText(answer)
            // As numbers, `1.000` is also 1.
            inIt.any(::isInDoubt) &&
                others.none { other -> ".,".any { other.isSameAs(written, ReadAs.NUMBERS, unitText) { it } } }
        }
    }

    private fun isInDoubt(number: WrittenNumber): Boolean {
        // Thousands end in zero, and hardly anybody writes one at the end of three decimals.
        val usual = writings.signOfLanguage
            ?: return writings.signOfTexts.let { it == null || number.hasDecimalsAfter(it) && number.endsInZero }
        // A course that does not write as its language does. A thousand is still read as its language reads it.
        return number.hasDecimalsAfter(usual) && writings.signOfTexts.let { it != null && it != usual }
    }

    private companion object {
        /** Less than this is not put down to chance. */
        const val TOO_UNLIKELY = 0.05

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
