/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/. */

package retentiva.course

import retentiva.textmap.textMap

/*
 * What can only be seen by comparing a course with the version that was published before. The progress of its learners
 * is tied to identifiers and to the version of the text that they answered. If those are lost, so is what the learners
 * know.
 */

/**
 * What is wrong in [new] with respect to [published]: identifiers that have disappeared or now belong to something
 * else, and texts that are different without a change that says whether it is a correction or a revision.
 */
fun compareWithPublished(new: ReadResult, published: Course): List<Problem> =
    new.problemsFrom(Comparison(new, published).compare())

/** The same, for a new version built by a program. */
fun compareWithPublished(new: Course, published: Course): List<Problem> =
    compareWithPublished(readBuilt(new), published)

private class Comparison(private val result: ReadResult, private val before: Course) {
    private val now = result.understood
    private val findings = mutableListOf<Finding>()

    fun compare(): List<Finding> {
        // Without knowing which course it is, anything would be a guess.
        if (!result.isIdentified) return findings
        if (now.id != before.id && !isBroken("id")) {
            report(
                ProblemKind.ANOTHER_COURSE,
                atTop("id"),
                "The identifier of the published course is \"${before.id}\", and this one is \"${now.id}\". " +
                    "If they are the same course, it must keep its identifier. " +
                    "A spreadsheet sets it with \"id:\". Without that, it comes from the name of the file",
            )
            return findings
        }
        // What is missing may be in a file that could not be read.
        if (result.isWhole) checkIdentifiers()
        checkOwners()
        checkTexts()
        checkChanges()
        checkVersion()
        return findings
    }

    private fun report(kind: ProblemKind, place: Place, message: String) {
        findings += Finding(kind, place, message)
    }

    private fun atTop(field: String) = Place(result.mainFile, listOf(field))

    /** Whether something at the top of the course could not be understood. That was already reported. */
    private fun isBroken(field: String) =
        result.findings.any { it.place.file == result.mainFile && it.place.path.firstOrNull() == field }

    private fun checkIdentifiers() {
        val retire = "Never delete what was published: keep it, marked as retired"
        // In a spreadsheet, a section is only a name in some rows, and there is no way to keep an unused one. Besides,
        // each row is an item and its only exercise, so it is enough to say once that it is gone.
        val hasListsOfItsOwn = !result.isSpreadsheet
        if (hasListsOfItsOwn) {
            mustRemain("sections", before.sections, now.sections, "Learners may have settings for it") { it.id }
            mustRemain("exercises", before.exercises, now.exercises, retire) { it.id }
        }
        mustRemain("readings", before.readings, now.readings, "The history of those who read it points to it") { it.id }
        if (result.isSpreadsheet) rowsMustRemain()
        else mustRemain("items", before.items, now.items, retire) { it.id }
        mustRemain("changes", before.changes, now.changes, "Whoever updates from an older version needs it") { it.id }
        val whyDone = "The history of those who did it points to it"
        mustRemain("mockExams", before.mockExams, now.mockExams, whyDone) { it.id }
        mustRemain("activities", before.studyPlan?.activities, now.studyPlan?.activities, whyDone) { it.id }
        // The questions of a set too: each answer records which ones were right.
        val questions = before.exercises.associateByText({ it.id }) { it.questionIds() }
        now.exercises.forEachIndexed { n, exercise ->
            val kept = exercise.questionIds().toTextSet()
            for (id in questions[exercise.id].orEmpty().filter { it !in kept }) {
                val message = "The question \"$id\" is gone. If it is no longer useful, retire the whole exercise " +
                    "and add another one"
                report(ProblemKind.DISAPPEARED, result.place("exercises", n) + "questions", message)
            }
        }
    }

    private fun <T> mustRemain(list: String, before: List<T>?, now: List<T>?, why: String, idOf: (T) -> String) {
        val present = presentIds(list, now.orEmpty().map(idOf)) ?: return
        val place = atTop(if (list == "activities") "studyPlan" else list)
        for (id in before.orEmpty().map(idOf)) {
            if (id !in present) report(ProblemKind.DISAPPEARED, place, "The ${ONE_OF[list]} \"$id\" is gone. $why")
        }
    }

    /** Those of what is right and of what is wrong. `null` if something has none, because it could be any of them. */
    private fun presentIds(list: String, right: List<String>): Set<String>? =
        (right + result.broken[list].orEmpty().map { it.text("id") })
            .takeIf { null !in it }?.filterNotNull()?.toTextSet()

    /** In a spreadsheet, each question that is gone may still be there, with another identifier. */
    private fun rowsMustRemain() {
        val present = presentIds("items", now.items.map { it.id }) ?: return
        val published = before.exercises.associateByText { it.item }
        // An identifier that was already published belongs to another row, even if it asks the same.
        val publishedIds = before.items.map { it.id }.toTextSet()
        val idsNow =
            now.exercises.filter { it.item !in publishedIds }.associateByText({ plain(it.prompt) }) { it.item }
        val takesFromQuestion = result.earlyWarnings.any { it.kind == WarningKind.NO_IDENTIFIER }
        for (id in before.items.map { it.id }.filter { it !in present }) {
            val idNow = published[id]?.let { idsNow[plain(it.prompt)] }
            val why = when {
                idNow != null ->
                    "Its question is still there, with the identifier \"$idNow\". Give it back the one it had"
                takesFromQuestion -> "$RESTORE_ITS_WORDS. $KEEP_THE_ROW"
                else -> KEEP_THE_ROW
            }
            report(ProblemKind.DISAPPEARED, atTop("items"), "The item \"$id\" is gone. $why")
        }
    }

    private fun checkOwners() {
        val published = PublishedQuestions(before, now, hasRows = result.isSpreadsheet)
        now.exercises.forEachIndexed { n, exercise ->
            val old = published.exercise(exercise.id) ?: return@forEachIndexed
            val place = result.place("exercises", n)
            if (old.item != exercise.item) {
                val message = "It used to ask about \"${old.item}\". Past answers would count for another item: " +
                    "retire it and add a new one"
                return@forEachIndexed report(ProblemKind.CHANGED_OWNER, place + "item", message)
            }
            if (exercise.retired == true) return@forEachIndexed
            val formerId = published.formerIdOf(exercise)
            if (formerId != null) {
                report(ProblemKind.REUSED_ID, place + "prompt", whyMoved(formerId, exercise.id))
            } else if (published.isAnotherQuestion(exercise)) {
                val message = "Neither the question nor the answer has a word in common with what was published as " +
                    "\"${asWritten(old.id)}\". Past answers would count for this one: an identifier is never used " +
                    "again for another question"
                report(ProblemKind.REUSED_ID, place + "prompt", message)
            }
        }
    }

    private fun whyMoved(formerId: String, id: String): String {
        val hint = if (result.isSpreadsheet) ". Was one of the columns sorted without the others?" else ""
        return "This question was published as \"${asWritten(formerId)}\". Now it has the identifier " +
            "\"${asWritten(id)}\", which was that of another question, and it would get its progress$hint"
    }

    /** The exercise of a row is called like the row, with a number that nobody has written. */
    private fun asWritten(exerciseId: String) = if (result.isSpreadsheet) exerciseId.removeSuffix("-1") else exerciseId

    private fun checkTexts() {
        // If a change could not be understood, it may be the one that is missing.
        if (!result.isWhole || !result.broken["changes"].isNullOrEmpty()) return
        val published = before.readings.orEmpty().associateByText { it.id }
        val recorded = now.changes.orEmpty().filter { isLater(it, before) }.flatMap { change ->
            change.passages.map { keyOf(change.reading, it.id, it.before) }
        }.toTextSet()
        now.readings.orEmpty().forEachIndexed { n, reading ->
            val place = result.place("readings", n) + "passages"
            val indexes = reading.passages.indices.reversed().associateByText { reading.passages[it].id }
            for (old in published[reading.id]?.passages.orEmpty()) {
                val index = indexes[old.id]
                if (index != null && reading.passages[index].text == old.text) continue
                if (keyOf(reading.id, old.id, old.text) in recorded) continue
                val where = if (index == null) place else place + listOf(index, "text")
                report(ProblemKind.UNRECORDED_CHANGE, where, whyUnrecorded(old, isGone = index == null))
            }
        }
    }

    private fun whyUnrecorded(old: Passage, isGone: Boolean): String {
        val what = if (isGone) "The passage \"${old.id}\" is gone" else "The text is different"
        val since = before.version?.let { ". Its \"since\" must be later than $it, the published version" }.orEmpty()
        return "$what, and \"changes\" does not say so. Add a change for this reading, either a correction or a " +
            "revision, with the exact text that it had \"before\"$since"
    }

    /** A published change tells what happened. To correct it, another one is added. */
    private fun checkChanges() {
        val published = before.changes.orEmpty().associateByText { it.id }
        val (oldTexts, newTexts) = textsOf(before) to textsOf(now)
        now.changes.orEmpty().forEachIndexed { n, change ->
            val place = result.place("changes", n)
            val old = published[change.id]
            if (old == null) {
                checkEffect(change, place, oldTexts[change.reading].orEmpty(), newTexts[change.reading])
                if (!isLater(change, before)) report(ProblemKind.VERSION, place + "since", whyTooEarly(change))
            } else if (old != change) {
                val message = "This change was already published, and now it says something else. " +
                    "Leave it as it was and add another one"
                report(ProblemKind.CHANGE_EDITED, place, message)
            }
        }
    }

    private fun whyTooEarly(change: Change) =
        "This change is new, but it says that ${change.since} already had it. The published version is " +
            "${before.version}: answers given with that version would seem to be about the new text"

    /** What each passage of each reading says. */
    private fun textsOf(course: Course): Map<String, Map<String, String>> =
        course.readings.orEmpty().associateByText({ it.id }) { reading ->
            reading.passages.associateByText({ it.id }) { it.text }
        }

    /** A revision makes past answers stop counting, so one that is there by mistake does harm. */
    private fun checkEffect(change: Change, place: Place, old: Map<String, String>, new: Map<String, String>?) {
        // A reading that is gone has already been reported, and once is enough.
        if (new == null) return
        change.passages.forEachIndexed { m, passage ->
            val own = place + listOf("passages", m, "id")
            if (passage.id !in old && passage.id !in new) {
                val message = "Neither the published version nor this one has a passage \"${passage.id}\" in " +
                    "\"${change.reading}\""
                report(ProblemKind.NO_SUCH_PASSAGE, own, message)
            } else if (old[passage.id] == new[passage.id]) {
                val message = "The passage \"${passage.id}\" says the same as in the published version"
                report(ProblemKind.CHANGE_WITHOUT_EFFECT, own, message)
            }
        }
    }

    private fun checkVersion() {
        val old = before.version ?: return
        val new = now.version
        val message = when {
            new == null ->
                if (isBroken("version")) return
                else "The published version is $old, and this one does not say which it is. $EVERY_ANSWER_SAYS_IT"
            new < old -> "It is $new, and $old was already published"
            new == old && now != before ->
                "Something has changed, and the version is still $new. $EVERY_ANSWER_SAYS_IT"
            else -> return
        }
        report(ProblemKind.VERSION, atTop("version"), message)
    }
}

/** A change that is not later than the published version cannot be about something that came after it. */
private fun isLater(change: Change, published: Course) =
    published.version == null || change.since > published.version

private const val EVERY_ANSWER_SAYS_IT =
    "Every answer records the version that it was given with, so a new one is needed"

private const val RESTORE_ITS_WORDS =
    "If you changed its words, restore them, or add the column of identifiers before changing anything"

private const val KEEP_THE_ROW =
    "If it is no longer asked, keep the row and write yes in a column called \"retired\""

private fun Exercise.questionIds(): List<String> = (task as? Task.QuestionSet)?.questions.orEmpty().map { it.id }

/** What each exercise asked and asks, to know whether one of them has taken the place of another. */
private class PublishedQuestions(before: Course, now: Course, private val hasRows: Boolean) {
    private val byId = before.exercises.associateByText { it.id }
    private val asked = askedIn(before)
    private val asksNow = askedIn(now)
    private val everything = Moves { it.key }
    private val questions = Moves { it.question }
    private val prompts = Moves { it.prompt }

    /** In a spreadsheet, each item is a row. What its other columns say also tells one question from another. */
    private fun askedIn(course: Course): Map<String, Asked> {
        val rows = if (hasRows) course.items.associateByText { it.id } else emptyMap()
        return course.exercises.associateByText({ it.id }) { Asked(it, rows[it.item]?.extra?.toString()) }
    }

    /** Which exercises have left something that they asked, and what is asked now by one that did not ask it before. */
    private inner class Moves(private val what: (Asked) -> String) {
        private val owners = asked.values.groupByText(what) { it }
        private val leavers = textMap<List<String>>()
        private val taken = asksNow.entries
            .filter { (id, new) -> asked[id]?.let(what) != what(new) }
            .map { what(it.value) }
            .toTextSet()

        init {
            for ((id, old) in asked) {
                if (asksNow[id]?.let(what) == what(old)) continue
                val others = leavers[what(old)].orEmpty()
                // Two of different items are enough: at least one of them is not that of the exercise that comes later.
                if (others.size < 2 && others.none { itemOf(it) == itemOf(id) }) leavers[what(old)] = others + id
            }
        }

        fun hasOneOwner(thing: String): Boolean = owners[thing]?.size == 1

        fun isTaken(thing: String): Boolean = thing in taken

        /** An exercise that asked this and no longer does. Within an item, nobody loses anything. */
        fun leftByAnother(thing: String, item: String): String? = leavers[thing]?.firstOrNull { itemOf(it) != item }

        private fun itemOf(id: String) = byId.getValue(id).item
    }

    fun exercise(id: String): Exercise? = byId[id]

    /**
     * The exercise that was published with this question, if it was one of another item and no longer asks it. It is
     * what happens if one of the columns of a spreadsheet is sorted without the others.
     *
     * If the other one still asks it, they are only two exercises that ask the same.
     */
    fun formerIdOf(exercise: Exercise): String? {
        val before = asked.getValue(exercise.id)
        val now = asksNow.getValue(exercise.id)
        if (now == before) return null
        val same = everything.leftByAnother(now.key, exercise.item)
        if (same != null || now.prompt.isEmpty()) return same
        // The answer may be another one. But a question that several exercises share, such as "Conjugate", says nothing
        // on its own.
        if (questions.hasOneOwner(now.question)) {
            questions.leftByAnother(now.question, exercise.item)?.let { return it }
        }
        if (!hasRows || now.prompt == before.prompt) return null
        // The rest of the row may have stayed where it was. In that case only the prompt can be recognized, if it was
        // that of a single row or if another one has taken the prompt that this one had.
        return prompts.leftByAnother(now.prompt, exercise.item)
            ?.takeIf { prompts.hasOneOwner(now.prompt) || prompts.isTaken(before.prompt) }
    }

    fun isAnotherQuestion(exercise: Exercise): Boolean {
        val old = byId.getValue(exercise.id)
        val questions = listOf(old.prompt) to listOf(exercise.prompt)
        val answers = old.task.answers() to exercise.task.answers()
        val both = listOf(questions, answers)
        if (!both.all { (before, after) -> haveNoPieceInCommon(before, after) }) return false
        // In a list of single words, a typo that was corrected leaves no word the same. In a short word a single letter
        // may make another one, such as "cat" and "bat", so both the question and the answer have to be alike.
        val isTypo = both.any { (before, after) -> areAlike(before, after, leastTypos = 0) } ||
            both.all { (before, after) -> areAlike(before, after, leastTypos = 1) }
        return !isTypo
    }

    private fun haveNoPieceInCommon(before: List<String>, after: List<String>): Boolean {
        val (one, other) = listOf(before, after).map { texts -> texts.flatMap(::pieces).toTextSet() }
        return one.isNotEmpty() && other.isNotEmpty() && one.none { it in other }
    }

    private fun areAlike(before: List<String>, after: List<String>, leastTypos: Int): Boolean =
        before.take(FEW).any { old -> after.take(FEW).any { new -> areAlike(plain(old), plain(new), leastTypos) } }

    private fun areAlike(one: String, other: String, leastTypos: Int): Boolean {
        val (shortest, longest) = listOf(one.length, other.length).sorted()
        val typos = maxOf(longest / LETTERS_PER_TYPO, if (shortest >= SHORTEST_WITH_TYPOS) leastTypos else 0)
        return longest <= LONGEST_WITH_TYPOS && editDistance(one, other) <= typos
    }

    private companion object {
        const val FEW = 10
        const val SHORTEST_WITH_TYPOS = 3
        const val LONGEST_WITH_TYPOS = 100
        const val LETTERS_PER_TYPO = 5
    }
}

/**
 * Rows of a spreadsheet whose question is the one that was published, and whose answer is the one that another row had
 * and no longer has. It is what is left if the answers were sorted on their own or, without a column of identifiers,
 * the questions.
 *
 * It is not a problem, because whoever corrects two answers that were exchanged leaves the same trace. Only the answers
 * that a single row had can be followed: with "yes" and "no" nobody can tell.
 *
 * The first answer of the row is also followed on its own, because the other ones may have stayed where they were.
 */
internal fun findMovedAnswers(result: ReadResult, published: Course): Warning? {
    val now = result.understood
    if (!result.isSpreadsheet || result.findings.isNotEmpty() || now.id != published.id) return null
    val (before, after) = listOf(published, now).map { course -> course.exercises.associateByText { it.id } }
    val sameQuestion = now.exercises.withIndex().filter { (_, exercise) ->
        exercise.retired != true && before[exercise.id]?.let { plain(it.prompt) } == plain(exercise.prompt)
    }
    val movedIds = listOf(::wholeAnswer, ::firstAnswer).flatMap { answerOf ->
        val (old, new) = listOf(before, after).map { exercises ->
            exercises.values.associateByText({ it.id }) { answerOf(it) }
        }
        val ownerOf = old.entries.groupByText({ it.value }) { it.key }
        new.entries.filter { (id, answer) ->
            val owner = ownerOf[answer]?.singleOrNull()
            answer.isNotEmpty() && owner != null && owner != id && new[owner] != answer
        }.map { it.key }
    }.toTextSet()
    val moved = sameQuestion.filter { it.value.id in movedIds }
    if (moved.isEmpty()) return null
    return Warning(WarningKind.MOVED_ANSWER, moved.size, sameQuestion.size) {
        result.locate(moved.map { result.place("exercises", it.index) })
    }
}

/**
 * Exercises whose pairs, entries or gaps have changed places. The history has what was answered in each place, and not
 * in which pair or gap.
 */
internal fun findMovedParts(result: ReadResult, published: Course): Warning? {
    val now = result.understood
    if (published.id != now.id) return null
    val before = published.exercises.associateByText { it.id }
    val known = now.exercises.withIndex().filter { (_, one) -> one.retired != true && partsOf(one.task).isNotEmpty() }
        .filter { before[it.value.id] != null }
    val displaced = known.filter { (_, exercise) ->
        val old = partsOf(before.getValue(exercise.id).task)
        partsOf(exercise.task).any { (question, parts) -> haveMoved(old[question].orEmpty(), parts) }
    }
    if (displaced.isEmpty()) return null
    return Warning(WarningKind.MOVED_PART, displaced.size, known.size) {
        result.locate(displaced.map { result.place("exercises", it.index) })
    }
}

/**
 * What an author can forget after a revision, about the exercises that quote a revised passage: to read their answers
 * again, and not only to copy the new quotation, and to say that their items come from it.
 */
internal fun findForgotten(result: ReadResult, published: Course): List<Warning> {
    val now = result.understood
    if (now.id != published.id) return emptyList()
    val revised = now.changes.orEmpty()
        .filter { it.kind == ChangeKind.REVISION && isLater(it, published) }
        .flatMap { change -> change.passages.map { keyOf(change.reading, it.id) } }
        .toTextSet()
    fun isRevised(citation: Citation) = keyOf(citation.reading, citation.passage) in revised

    val items = now.items.associateByText { it.id }
    val quoting = now.exercises.withIndex().filter { (_, one) ->
        one.retired != true && items[one.item]?.retired != true && one.allCitations().any(::isRevised)
    }
    val before = published.exercises.associateByText { it.id }
    val onlyQuoted = quoting.mapNotNull { (n, exercise) ->
        before[exercise.id]
            ?.let { onlyTheQuotation(exercise, it, result.place("exercises", n), ::isRevised) }
            ?.takeIf { it.isNotEmpty() }
    }
    val publishedItems = published.items.map { it.id }.toTextSet()
    val listed = now.items.flatMap { item -> item.passages.orEmpty().map { keyOf(item.id, it) } }.toTextSet()
    val notFrom = quoting.filter { (_, exercise) ->
        val item = items[exercise.item]?.takeIf { it.id in publishedItems } ?: return@filter false
        exercise.allCitations().any {
            val comesFromIt = item.reading == it.reading &&
                (item.comesFromTheWholeReading || keyOf(item.id, it.passage) in listed)
            (it.role == null || it.role == Role.SUPPORTS) && isRevised(it) && !comesFromIt
        }
    }

    fun warning(kind: WarningKind, places: List<List<Place>>) =
        if (places.isEmpty()) null
        else Warning(kind, places.size, quoting.size) { result.locate(places.flatten()) }
    return listOfNotNull(
        warning(WarningKind.ONLY_QUOTATION_CHANGED, onlyQuoted),
        warning(WarningKind.NOT_FROM_THE_REVISED, notFrom.map { listOf(result.place("exercises", it.index)) }),
    )
}

/** Its own citations and those of the questions of its set. */
private fun Exercise.allCitations(): List<Citation> =
    citations.orEmpty() + (task as? Task.QuestionSet)?.questions.orEmpty().flatMap { it.citations.orEmpty() }

/** Where nothing but the quotation of a revised passage is new: in the exercise, or in questions of its set. */
private fun onlyTheQuotation(
    now: Exercise, before: Exercise, place: Place, isRevised: (Citation) -> Boolean,
): List<Place> {
    fun isOnly(task: Task, citations: List<Citation>?, published: List<Citation>?, isTheRestTheSame: Boolean): Boolean {
        // Without an answer of its own, what is asked for is the quotation, and that one is already the new one.
        if (task is Task.SelfAssessed && task.answer == null) return false
        return isTheRestTheSame && citations != published &&
            citations.orEmpty().any { it.role != Role.CONTEXT && isRevised(it) }
    }

    val isTheRestTheSame = now.copy(citations = null) == before.copy(citations = null)
    val own = isOnly(now.task, now.citations, before.citations, isTheRestTheSame)
    val published = (before.task as? Task.QuestionSet)?.questions.orEmpty().associateByText { it.id }
    val questions = (now.task as? Task.QuestionSet)?.questions.orEmpty().withIndex().filter { (_, one) ->
        val old = published[one.id]
        old != null &&
            isOnly(one.task, one.citations, old.citations, one.copy(citations = null) == old.copy(citations = null))
    }
    return listOfNotNull(place.takeIf { own }) + questions.map { place + listOf("questions", it.index) }
}

/** What tells apart each of the parts that are answered in order: those of the exercise, or those of each question. */
private fun partsOf(task: Task): Map<String, List<String>> = when (task) {
    is Task.QuestionSet ->
        task.questions.associateByText({ it.id }) { partsOf(it.task)[""].orEmpty() }.filterValues { it.isNotEmpty() }
    is Task.GapFill -> mapOf("" to task.gaps.map { plain(it.firstOrNull().orEmpty()) })
    is Task.Match ->
        mapOf("" to (task.pairs?.map { plain(it.left) } ?: task.entries.orEmpty().map { plain(it.text) }))
    else -> emptyMap()
}

private fun haveMoved(before: List<String>, now: List<String>): Boolean {
    val still = now.toTextSet()
    return before.withIndex().any { (n, part) -> part != now.getOrNull(n) && part in still }
}

private fun wholeAnswer(exercise: Exercise): String = plain(exercise.content())

/** That of the column `answer`. If the learner judges the attempt, the other ones come after it, separated by a bar. */
private fun firstAnswer(exercise: Exercise): String =
    plain(exercise.task.answers().firstOrNull().orEmpty().substringBefore(BETWEEN_ANSWERS))

/** What an exercise asks and expects, without what does not change it: capital letters, accents and punctuation. */
private data class Asked(val prompt: String, val question: String, val content: String) {
    /** The three as one, to look it up in a table. */
    val key = keyOf(prompt, question, content)

    /** The question is everything that is shown with it: the same prompt with another image is another question. */
    constructor(exercise: Exercise, extra: String?) : this(
        plain(exercise.prompt),
        plain(
            listOfNotNull(exercise.prompt, exercise.context, exercise.speech?.text, exercise.validFor, extra) +
                exercise.media.orEmpty().map { it.file },
        ),
        plain(exercise.content()),
    )
}

internal fun plain(text: String): String = words(text).joinToString(" ")

private fun plain(texts: List<String>): String = texts.joinToString("\n", transform = ::plain).trim()

/** What tells an exercise from another one with the same prompt. Wrong options do not count: they change often. */
private fun Exercise.content() = task.content(citations, answerMedia)

private fun Task.content(citations: List<Citation>?, answerMedia: List<Media>?): List<String> = when (this) {
    is Task.Choice, is Task.ShortAnswer -> answers()
    is Task.TrueFalse -> listOf(statement, "$isTrue")
    is Task.GapFill -> listOf(text) + gaps.flatten()
    is Task.SpotError -> listOf(text, wrongWord)
    is Task.Match -> pairs.orEmpty().flatMap { listOf(it.left, it.right) } + entries.orEmpty().map { it.text }
    is Task.Order -> steps.map { it.text }
    is Task.SelfAssessed ->
        answer?.let(::listOf) ?: (citations.orEmpty().map { it.text } + answerMedia.orEmpty().map { it.file })
    is Task.QuestionSet ->
        listOf(reading) + questions.flatMap { listOf(it.prompt) + it.task.content(it.citations, it.answerMedia) }
    is Task.External -> listOfNotNull(kind, reading)
    is Task.Generated -> listOf(generator, "$parameters")
}
