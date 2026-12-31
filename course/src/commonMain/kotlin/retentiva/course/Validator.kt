/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/. */

package retentiva.course

import retentiva.textmap.getOrPut
import retentiva.textmap.textMap
import kotlin.math.abs
import kotlin.math.round

/*
 * What cannot be seen by looking at one field at a time: that everything that is named exists, that each exercise can
 * be answered and that each citation is, character by character, where it says.
 *
 * Checks go on even if something does not have the right shape, in order to report everything at once. What is already
 * known to be wrong is not reported again as missing.
 */

/**
 * Everything that is wrong with a course. One that will not be published can say less about itself: pass `false` in
 * [forPublication].
 */
fun validate(result: ReadResult, forPublication: Boolean = true): List<Problem> =
    result.problemsFrom(result.findings + Validator(result, forPublication).validate())

/**
 * The same, for a course built by a program. The rules are those of a file: if it has no problems, it can be read back.
 */
fun validate(course: Course, forPublication: Boolean = true): List<Problem> =
    validate(readBuilt(course), forPublication)

private class Validator(private val result: ReadResult, private val forPublication: Boolean) {
    private val course = result.understood
    private val findings = mutableListOf<Finding>()

    private val sections = ById("sections", course.sections.orEmpty()) { it.id }
    private val readings = ById("readings", course.readings.orEmpty()) { it.id }
    private val items = ById("items", course.items) { it.id }
    private val activities = ById("activities", course.studyPlan?.activities.orEmpty()) { it.id }
    private val changes = course.changes.orEmpty()
    private val tree = SectionTree(course)
    private val citationsRules = tree.Rule { it.citations }
    private val writings = CourseWritings(course)
    private val graders = tree.Rule { it.grader }

    /** The passages of each reading. If two have the same identifier, the first one counts. */
    private val passagesOf = textMap<Map<String, Passage>>()
    private val Reading.byPassage: Map<String, Passage>
        get() = passagesOf.getOrPut(id) { passages.asReversed().associateByText { it.id } }

    /**
     * What each passage said before each change, from the oldest to the newest: the reading, the passage and the texts.
     * With the same version of the reading, the change that came out first is the older one.
     */
    private val earlierTexts: Map<String, List<EarlierVersion>> =
        changes.sortedWith(compareBy<Change>({ it.version }, { it.since }))
            .flatMap { change -> change.passages.map { change to it } }
            .groupByText({ (change, passage) -> keyOf(change.reading, passage.id) }) { (change, passage) ->
                EarlierVersion(change.version, change.since, passage.before)
            }

    private class EarlierVersion(val until: String?, val since: String, val text: String)

    /** If some of the rules have something wrong, they were left out, and it cannot be said that one is missing. */
    private val areRulesKnown = result.isIdentified &&
        result.findings.none { it.place.path.firstOrNull() in listOf("rules", "sections") } &&
        course.sections.orEmpty().map { it.id }.repeated().isEmpty()

    /** The same with the changes, which say what a passage said before. */
    private val areChangesKnown = result.isWhole && result.broken["changes"].isNullOrEmpty()

    fun validate(): List<Finding> {
        if (forPublication && result.isIdentified) publicationFields()
        ById("exercises", course.exercises) { it.id }.reportRepeated()
        ById("changes", changes) { it.id }.reportRepeated()
        ById("mockExams", course.mockExams.orEmpty()) { it.id }.reportRepeated()
        checkSections()
        checkReadings()
        checkItems()
        course.exercises.forEachIndexed(::checkExercise)
        checkChanges()
        checkMockExams()
        checkStudyPlan()
        return findings
    }

    private fun report(kind: ProblemKind, place: Place, message: String) {
        findings += Finding(kind, place, message)
    }

    /**
     * The elements of a list, by identifier. If two have the same one, nobody knows which is meant, and neither is
     * given.
     */
    private inner class ById<T : Any>(val list: String, val all: List<T>, private val idOf: (T) -> String) {
        private val repeatedIds = all.map(idOf).let { ids -> ids.repeated().map { ids[it] } }.toTextSet()
        private val byId = all.filter { idOf(it) !in repeatedIds }.associateByText(idOf)
        private val broken = result.broken[list].orEmpty()
        private val brokenIds = broken.mapNotNull { it.text("id") }.toTextSet()
        private val isSomeIdUnknown = broken.any { it.text("id") == null }

        operator fun get(id: String?): T? = byId[id]

        /**
         * Whatever is there but has something wrong was already reported. If its identifier is not even known, it may
         * be this one. And if a file could not be read, it may be there.
         */
        fun mayExist(id: String) =
            id in byId || id in repeatedIds || id in brokenIds || isSomeIdUnknown || !result.isWhole

        fun reportRepeated() {
            // The rows of a spreadsheet were already compared while reading it.
            if (result.isSpreadsheet) return
            val seen = TextSet()
            val wellFormed = all.mapIndexed { n, one -> idOf(one) to result.place(list, n) }
            for ((id, place) in wellFormed + broken.map { it.text("id") to it.place }) {
                if (id != null && !seen.add(id)) {
                    report(
                        ProblemKind.REPEATED_ID,
                        place + "id",
                        "Something else in \"$list\" already has this identifier. Progress is tied to it, so " +
                            "each one needs its own",
                    )
                }
            }
        }
    }

    private fun mustExist(where: ById<*>, id: String?, place: Place) {
        if (id != null && !where.mayExist(id)) {
            report(ProblemKind.DOES_NOT_EXIST, place, "There is no ${ONE_OF[where.list]} \"$id\"")
        }
    }

    private fun mustAllExist(where: ById<*>, ids: List<String>?, place: Place) =
        ids.orEmpty().forEachIndexed { n, id -> mustExist(where, id, place + n) }

    private fun publicationFields() {
        val fields = listOf(
            "language" to course.language,
            "version" to course.version,
            "license" to course.license,
            "attribution" to course.attribution,
        )
        for ((field, value) in fields) {
            val alreadyReported = result.findings.any { it.place.path == listOf(field) }
            if (value.isNullOrBlank() && !alreadyReported) {
                report(
                    ProblemKind.NEEDED_TO_PUBLISH,
                    Place(result.mainFile, listOf(field)),
                    "\"$field\" is missing, and it is needed to publish the course",
                )
            }
        }
    }

    private fun checkMedia(media: List<Media>?, place: Place, field: String = "media") {
        media.orEmpty().forEachIndexed { n, one ->
            if (forPublication && one.description.isNullOrBlank() && isImage(one.file)) {
                report(
                    ProblemKind.NO_DESCRIPTION,
                    place + listOf(field, n),
                    "The image \"${one.file}\" has no \"description\", so whoever cannot see it will not know " +
                        "what it shows",
                )
            }
            if (result.mediaFiles?.contains(one.file) == false) {
                report(
                    ProblemKind.NO_MEDIA_FILE,
                    place + listOf(field, n, "file"),
                    whyNotFound(one.file, result.mediaFiles.orEmpty()),
                )
            }
        }
    }

    private fun isImage(file: String) = IMAGE_EXTENSIONS.any { file.endsWith(".$it", ignoreCase = true) }

    private fun whyNotFound(file: String, mediaFiles: Set<String>): String {
        val inside = file.removePrefix("$MEDIA_FOLDER/")
        return if (inside in mediaFiles) "Write \"$inside\", without the name of the folder \"$MEDIA_FOLDER\""
        else "There is no file \"$MEDIA_FOLDER/$file\""
    }

    private fun checkSections() {
        sections.reportRepeated()
        sections.all.forEachIndexed { n, section ->
            val place = result.place("sections", n) + "parent"
            mustExist(sections, section.parent, place)
            if (section.id in tree.insideThemselves) {
                report(ProblemKind.INSIDE_ITSELF, place, "The section is contained in itself")
            }
        }
    }

    private fun checkReadings() {
        readings.reportRepeated()
        readings.all.forEachIndexed { n, reading ->
            val place = result.place("readings", n)
            mustExist(sections, reading.section, place + "section")
            checkMedia(reading.media, place)
            val own = TextSet()
            reading.passages.forEachIndexed { m, passage ->
                if (!own.add(passage.id)) {
                    report(
                        ProblemKind.REPEATED_ID,
                        place + listOf("passages", m, "id"),
                        "Two passages of this reading have the identifier \"${passage.id}\"",
                    )
                }
            }
            reading.notices.orEmpty().forEachIndexed { m, notice ->
                notice.passages.orEmpty().forEachIndexed { k, id ->
                    if (id !in own) {
                        report(
                            ProblemKind.NO_SUCH_PASSAGE,
                            place + listOf("notices", m, "passages", k),
                            "This reading has no passage \"$id\"",
                        )
                    }
                }
            }
        }
    }

    private fun checkItems() {
        items.reportRepeated()
        val inUse = course.exercises.filter { it.retired != true }.map { it.item }
        val broken = result.broken["exercises"].orEmpty().map { it.text("item") }
        val asked = (inUse + broken.filterNotNull()).toTextSet()
        val isSomeItemUnknown = null in broken
        items.all.forEachIndexed { n, item ->
            val place = result.place("items", n)
            mustExist(sections, item.section, place + "section")
            mustAllExist(sections, item.alsoIn, place + "alsoIn")
            mustExist(readings, item.reading, place + "reading")
            mustAllExist(items, item.replacedBy, place + "replacedBy")
            checkMedia(item.introduction?.media, place + "introduction")
            // The text of a retired item may be gone, so the rest is not asked of it.
            if (item.retired == true) return@forEachIndexed
            val passages = readings[item.reading]?.byPassage
            if (passages != null || item.reading == null) {
                item.passages.orEmpty().forEachIndexed { m, id ->
                    val message =
                        if (passages == null) "It names a passage, but not the \"reading\" that contains it"
                        else "The reading \"${item.reading}\" has no passage \"$id\""
                    if (passages?.containsKey(id) != true) {
                        report(ProblemKind.NO_SUCH_PASSAGE, place + listOf("passages", m), message)
                    }
                }
            }
            if (item.id !in asked && !isSomeItemUnknown && result.isWhole) {
                report(ProblemKind.NO_EXERCISES, place, "It has no exercises in use, so it cannot be asked")
            }
        }
    }

    private fun checkExercise(n: Int, exercise: Exercise) {
        val place = result.place("exercises", n)
        mustExist(items, exercise.item, place + "item")
        val item = items[exercise.item]
        val task = exercise.task
        val ownReading = when (task) {
            is Task.QuestionSet -> task.reading
            is Task.External -> task.reading
            else -> null
        }
        mustExist(readings, ownReading, place + "reading")
        // The passage may have been removed, and with it the exercise was retired.
        if (exercise.retired != true && (item != null || ownReading != null)) {
            checkAfterPassage(exercise.afterPassage, ownReading ?: item?.reading, place)
        }
        checkMedia(exercise.media, place)
        checkMedia(exercise.answerMedia, place, "answerMedia")
        checkQuestion(task, exercise.citations, exercise.answerMedia, item, place)
        if (task is Task.QuestionSet) task.questions.forEachIndexed { m, question ->
            val own = place + listOf("questions", m)
            checkMedia(question.media, own)
            checkMedia(question.answerMedia, own, "answerMedia")
            checkQuestion(question.task, question.citations, question.answerMedia, item, own)
        }
        // The rules depend on the section of the item, so nothing is said if the item is not known.
        val section = item?.section
        if (item == null || !areRulesKnown) return
        if (citationsRules[section] == CitationsRule.REQUIRED) {
            // In a set, it is each question that needs its own.
            if (task is Task.QuestionSet) task.questions.forEachIndexed { m, question ->
                mustHaveCitation(question.citations, place + listOf("questions", m))
            } else mustHaveCitation(exercise.citations, place)
        }
    }

    private fun mustHaveCitation(citations: List<Citation>?, place: Place) {
        if (citations.isNullOrEmpty()) {
            report(ProblemKind.NO_CITATION, place, "It has no citation, and the rules require one")
        }
    }

    private fun checkAfterPassage(passage: String?, reading: String?, place: Place) {
        if (passage == null || reading != null && readings[reading] == null && readings.mayExist(reading)) return
        if (readings[reading]?.byPassage?.containsKey(passage) != true) {
            report(
                ProblemKind.NO_SUCH_PASSAGE,
                place + "afterPassage",
                "It goes after the passage \"$passage\", which is not in its reading",
            )
        }
    }

    private fun checkQuestion(
        task: Task, citations: List<Citation>?, answerMedia: List<Media>?, item: Item?, place: Place,
    ) {
        checkTask(task, hasAnotherAnswer = !citations.isNullOrEmpty() || !answerMedia.isNullOrEmpty(), place)
        if (isGradedByLanguage(task) && areRulesKnown && item != null && graders[item.section].isNullOrBlank()) {
            report(
                ProblemKind.UNANSWERABLE,
                place + "answerKind",
                "Sentences and dictations are graded by a language plug-in, and no \"grader\" rule applies to " +
                    "this item",
            )
        }
        citations.orEmpty().forEachIndexed { n, citation -> checkCitation(citation, place + listOf("citations", n)) }
        for ((field, positions) in task.citationPositions()) {
            positions.forEachIndexed { n, position ->
                if (position != null && position !in citations.orEmpty().indices) {
                    report(
                        ProblemKind.NO_SUCH_CITATION,
                        place + listOf(field, n, "citation"),
                        "It points to citation $position, but ${positionsOf(citations.orEmpty(), "citations")}",
                    )
                }
            }
        }
    }

    private fun checkCitation(citation: Citation, place: Place) {
        val reading = readings[citation.reading]
        if (reading == null && readings.mayExist(citation.reading)) return
        val isOfAnEarlierVersion = citation.version != null && citation.version != reading?.version
        if (isOfAnEarlierVersion && !areChangesKnown) return
        val text = earlierText(citation, reading) ?: reading?.byPassage?.get(citation.passage)?.text
        val isRight = text != null && citation.text.isNotBlank() && citation.text in text
        when {
            reading != null && !isRight && isOfAnEarlierVersion && hasUndatedChange(citation) -> {
                val kind = if (text == null) ProblemKind.NO_SUCH_PASSAGE else ProblemKind.MISQUOTED
                report(kind, place + "version", whyUndated(citation))
            }
            reading == null ->
                report(ProblemKind.NO_SUCH_PASSAGE, place + "reading", "There is no reading \"${citation.reading}\"")
            text == null ->
                report(
                    ProblemKind.NO_SUCH_PASSAGE,
                    place + "passage",
                    "The reading \"${citation.reading}\" has no passage \"${citation.passage}\"",
                )
            citation.text.isBlank() -> report(ProblemKind.MISQUOTED, place + "text", "The citation is empty")
            citation.text !in text -> report(ProblemKind.MISQUOTED, place + "text", whyMisquoted(citation, text))
        }
        citation.keywords.orEmpty().forEachIndexed { n, keyword ->
            if (keyword.isBlank() || keyword !in citation.text) {
                report(
                    ProblemKind.MISQUOTED,
                    place + listOf("keywords", n),
                    "The keyword \"$keyword\" is not in the citation as written, so it cannot be highlighted",
                )
            }
        }
    }

    /**
     * A citation of an earlier version is looked up in the text that was replaced by the first later change of that
     * passage, or by any of them if several were first.
     */
    private fun earlierText(citation: Citation, reading: Reading?): String? {
        val version = citation.version ?: return null
        if (version == reading?.version) return null
        val earlier = earlierTextsOf(citation)
        val first = earlier.firstOrNull { it.until != null && it.until > version } ?: return null
        // Nobody can know which of two changes with the same dates was first, so the text of either will do.
        val alike = earlier.filter { it.until == first.until && it.since == first.since }
        return (alike.firstOrNull { citation.text in it.text } ?: first).text
    }

    private fun earlierTextsOf(citation: Citation) = earlierTexts[keyOf(citation.reading, citation.passage)].orEmpty()

    private fun hasUndatedChange(citation: Citation) = earlierTextsOf(citation).any { it.until == null }

    private fun whyUndated(citation: Citation) =
        "It cites version ${citation.version}, and a change keeps an earlier text of this passage without saying its " +
            "own \"version\". Add it to the change, so that it is known which versions had that text"

    private fun whyMisquoted(citation: Citation, text: String): String {
        val message = "The passage \"${citation.passage}\" of \"${citation.reading}\" does not say exactly this"
        val wordsOfThePassage = passageWords.getOrPut(text) { words(text).joinToString(" ") }
        val hasTheWords = words(citation.text).joinToString(" ") in wordsOfThePassage
        val hint = "The words are there: a capital letter, an accent, a space or a punctuation mark is different"
        return if (hasTheWords) "$message. $hint" else message
    }

    private val passageWords = textMap<String>()

    /**
     * Reports whatever keeps the exercise from having a possible answer. [hasAnotherAnswer] is whether there is
     * something to show to a learner who judges the attempt, even if the task has no answer of its own.
     */
    private fun checkTask(task: Task, hasAnotherAnswer: Boolean, place: Place) {
        /** [field] is its name or, if it is inside another one, the path to it. */
        fun wrong(field: Any, message: String) {
            val own = if (field is List<*>) place + field.filterNotNull() else place + field
            report(ProblemKind.UNANSWERABLE, own, message)
        }
        checkParts(task, ::wrong)
        when (task) {
            is Task.Choice -> checkChoice(task, ::wrong)
            is Task.TrueFalse -> {
                if (task.wrongWords != null && (task.wrongWords.isBlank() || task.wrongWords !in task.statement)) {
                    wrong("wrongWords", "The wrong words are not in the statement")
                }
                if (task.wrongWords != null && task.wrongWords == task.correctWords) {
                    wrong("correctWords", "They are the same as the \"wrongWords\", so nothing is wrong")
                }
                if (task.isTrue && (task.wrongWords != null || task.correctWords != null)) {
                    wrong("isTrue", "It says that the statement is true, and also which of its words are wrong")
                }
            }
            is Task.GapFill -> checkGaps(task, ::wrong)
            is Task.ShortAnswer -> {
                if (task.answers.isEmpty()) wrong("answers", "It has no answers")
                if (task.answers.any(::isNothing)) wrong("answers", "One of its answers is empty")
                checkContradictions(task, ::wrong)
            }
            is Task.SpotError -> checkSpotError(task, ::wrong)
            is Task.Match -> checkMatch(task, ::wrong)
            is Task.Order ->
                if (task.steps.size == 1) wrong("steps", "There is only one step, so there is nothing to put in order")
            is Task.SelfAssessed ->
                if (task.answer.isNullOrBlank() && !hasAnotherAnswer) {
                    wrong("answer", "It has no \"answer\", nor a citation or \"answerMedia\" that gives it")
                }
            is Task.QuestionSet -> {
                val count = task.questions.size
                if (task.passMark !in 1..count) {
                    wrong("passMark", "\"passMark\" goes from 1 to the number of questions, which is $count")
                } else if ((task.nearPassMark ?: 0) > task.passMark) {
                    wrong("nearPassMark", "It is greater than \"passMark\"")
                }
                val ids = task.questions.map { it.id }
                val repeated = ids.repeated()
                for (n in repeated) {
                    report(
                        ProblemKind.REPEATED_ID,
                        place + listOf("questions", n, "id"),
                        "Two questions of this set have the same identifier",
                    )
                }
            }
            is Task.External, is Task.Generated -> Unit
        }
    }

    /** Its answer is a text and not a place, so what was changed cannot be somewhere else too. */
    private fun checkSpotError(task: Task.SpotError, wrong: (Any, String) -> Unit) {
        val word = "The changed word, \"${task.wrongWord}\","
        if (task.wrongWord.isBlank() || task.wrongWord !in task.text) {
            return wrong("wrongWord", "$word is not in the text")
        }
        when (placesOf(task.wrongWord, task.text).take(2).count()) {
            0 -> wrong("wrongWord", "$word is only a part of another one. Write the whole word")
            1 -> Unit
            else -> wrong(
                "wrongWord",
                "$word is in the text more than once, and nobody could tell which one was pointed at. Add to it the " +
                    "word that goes before it or after it, here and in the \"correctWord\"",
            )
        }
        if (task.wrongWord == task.correctWord) {
            wrong("correctWord", "It is the same as the \"wrongWord\", so nothing was changed")
        }
    }

    /** What the history stores of an answer has at most as many parts. See `docs/progress-format.md`. */
    private fun checkParts(task: Task, wrong: (Any, String) -> Unit) {
        val (field, count) = when (task) {
            is Task.GapFill -> "gaps" to task.gaps.size
            is Task.Match ->
                if (task.pairs != null) "pairs" to task.pairs.size else "entries" to task.entries.orEmpty().size
            is Task.Order -> "steps" to task.steps.size
            is Task.QuestionSet -> "questions" to task.questions.size
            else -> return
        }
        if (count > MOST_PARTS) {
            val rule = "an answer cannot be stored with more than $MOST_PARTS"
            wrong(field, "There are $count, and $rule. Split the exercise")
        }
    }

    private fun checkChoice(task: Task.Choice, wrong: (Any, String) -> Unit) {
        val field = if (task.correctOptions != null) "correctOptions" else "correct"
        val correct = task.correctOptions ?: listOfNotNull(task.correct)
        if (correct.isEmpty()) wrong(field, "It does not say which option is correct")
        for (position in correct.associateByText { "$it" }.values) {
            if (position !in task.options.indices) {
                wrong(field, "It says that option $position is correct, but ${positionsOf(task.options, "options")}")
            }
        }
        if (correct.repeated().isNotEmpty()) wrong(field, "The same option appears twice")
        if (task.correct != null && task.correctOptions != null) {
            wrong("correctOptions", "It has both \"correct\" and \"correctOptions\", and it can only have one of them")
        }
        if (task.options.size == 1) wrong("options", "There is only one option, so there is nothing to choose")
        for (n in task.options.map { WrittenText(it.text).look }.repeated()) {
            wrong(listOf("options", n), "Two options are the same")
        }
    }

    private fun checkGaps(task: Task.GapFill, wrong: (Any, String) -> Unit) {
        // Numbers too can be chosen to fall in the same place, so they are kept as texts.
        val marked = GAP_MARK.findAll(task.text).map { it.groupValues[1].toIntOrNull() ?: 0 }.toList()
            .associateByText { "$it" }
        task.gaps.forEachIndexed { n, accepted ->
            if ("${n + 1}" !in marked) wrong("text", "The mark of gap ${n + 1}, [[${n + 1}]], is not in the text")
            if (accepted.any(::isNothing)) {
                wrong(listOf("gaps", n), "One of the accepted answers of gap ${n + 1} is empty")
            }
            val options = task.gapOptions ?: return@forEachIndexed
            if (accepted.none { it in options.getOrNull(n).orEmpty() }) {
                wrong(
                    if (n in options.indices) listOf("gapOptions", n) else "gapOptions",
                    "The options of gap ${n + 1} include none of its accepted answers",
                )
            }
        }
        if (task.gapOptions.orEmpty().size > task.gaps.size) {
            wrong(
                "gapOptions",
                "There are options for ${task.gapOptions.orEmpty().size} gaps, but only ${task.gaps.size} gaps",
            )
        }
        for (mark in marked.values) {
            if (mark - 1 !in task.gaps.indices) {
                wrong("gaps", "The text has a gap [[$mark]], and nothing says what goes in it")
            }
        }
        checkContradictions(task, wrong)
    }

    /**
     * What a text has to have so that somebody who writes it is graded as if it were in a list, whatever the capital
     * letters, the spaces or the way of writing its numbers.
     */
    private inner class Listed(answers: List<String>, private val how: ReadAs, unit: String? = null) {
        private val decimalSign by lazy {
            writings.decimalSignIn(answers, areQuantities = how == ReadAs.NUMBERS) ?: writings.ownDecimalSign
        }
        private val unit = unit?.let(::WrittenText)
        private val known = mutableMapOf<WrittenText.Mode?, TextSet>()

        init {
            add(answers)
        }

        fun add(texts: List<String>) = texts.forEach { text ->
            for ((mode, keys) in WrittenText(text).keysIfAccepted(how, unit) { decimalSign }) {
                known.getOrPut(mode) { TextSet() } += keys
            }
        }

        operator fun contains(text: String): Boolean {
            val written = WrittenText(text)
            return known.any { (mode, keys) ->
                written.keysIfWritten(mode, how, unit) { decimalSign }.any { it in keys }
            }
        }
    }

    private fun isGradedByLanguage(task: Task) = task is Task.ShortAnswer &&
        (task.answerKind == AnswerKind.SENTENCE || task.answerKind == AnswerKind.DICTATION)

    /** Whether there is nothing in a text that somebody could write, such as an accent without its letter. */
    private fun isNothing(text: String) = WrittenText(text).isBlank

    /** If the same text were in two lists, one of them would say something that is not so. */
    private fun checkContradictions(task: Task.ShortAnswer, wrong: (Any, String) -> Unit) {
        if (isGradedByLanguage(task)) return
        val how = when (task.answerKind) {
            AnswerKind.NUMBER -> ReadAs.NUMBERS
            AnswerKind.EXACT -> ReadAs.EXACTLY
            else -> ReadAs.WORDS
        }
        val right = Listed(task.answers, how, task.unit)
        task.validButNotAsked.orEmpty().forEachIndexed { n, other ->
            if (isNothing(other)) wrong(listOf("validButNotAsked", n), EMPTY)
            else if (other in right) {
                wrong(listOf("validButNotAsked", n), "It is also one of the \"answers\", so it is what is asked for")
            }
        }
        right.add(task.validButNotAsked.orEmpty())
        task.confusables.orEmpty().forEachIndexed { n, other ->
            if (isNothing(other.value)) wrong(listOf("confusables", n, "value"), EMPTY)
            else if (other.value in right) {
                val message = "It is a wrong answer, and the exercise also says that it is right"
                wrong(listOf("confusables", n, "value"), message)
            }
        }
    }

    private fun checkContradictions(task: Task.GapFill, wrong: (Any, String) -> Unit) {
        val accepted = task.gaps.flatten()
        val right by lazy { Listed(accepted, ReadAs.WORDS) }
        task.nearMisses.orEmpty().forEachIndexed { n, other ->
            if (isNothing(other)) wrong(listOf("nearMisses", n), EMPTY)
            else if (other in right) {
                wrong(listOf("nearMisses", n), "It is almost right in every gap, and one of them accepts it as right")
            }
        }
        val exactly by lazy { accepted.map { WrittenText(it).look }.toTextSet() }
        task.distractors.orEmpty().forEachIndexed { n, other ->
            if (WrittenText(other).look in exactly) {
                wrong(listOf("distractors", n), "It is a wrong word, and one of the gaps accepts it")
            }
        }
    }

    private fun checkMatch(task: Task.Match, wrong: (Any, String) -> Unit) {
        when {
            task.pairs != null && (task.categories != null || task.entries != null) ->
                wrong(
                    "pairs",
                    "It has \"pairs\" and also \"categories\" or \"entries\", and only one of the two forms " +
                        "can be used",
                )
            task.pairs != null -> {
                if (task.pairs.isEmpty()) wrong("pairs", "It has no pairs")
                task.pairs.forEachIndexed { n, pair ->
                    if (isNothing(pair.right)) {
                        wrong(listOf("pairs", n, "right"), "It is empty, and so is the answer of whoever leaves it out")
                    }
                }
            }
            task.categories == null || task.entries.isNullOrEmpty() ->
                wrong("pairs", "It needs \"pairs\", or \"categories\" with their \"entries\"")
            else -> {
                for (n in task.categories.repeated()) {
                    wrong(listOf("categories", n), "Two categories have the same name, so nobody can tell them apart")
                }
                task.categories.forEachIndexed { n, category ->
                    if (isNothing(category)) {
                        wrong(listOf("categories", n), "It is empty, and so is the answer of whoever leaves it out")
                    }
                }
                task.entries.forEachIndexed { n, entry ->
                    if (entry.category !in task.categories.indices) {
                        wrong(
                            listOf("entries", n, "category"),
                            "It goes in category ${entry.category}, but ${positionsOf(task.categories, "categories")}",
                        )
                    }
                }
            }
        }
    }

    /** The version of the course can also be there, and be wrong. That is already reported. */
    private val isWithoutVersion =
        course.version == null && result.findings.none { it.place.path == listOf("version") }

    private fun checkChanges() = changes.forEachIndexed { n, change ->
        val place = result.place("changes", n)
        // It can name a passage that is no longer in the reading. That is how the text of a repealed passage is kept.
        mustExist(readings, change.reading, place + "reading")
        when {
            course.version == null -> if (isWithoutVersion && change.kind == ChangeKind.REVISION) {
                report(
                    ProblemKind.NOT_RELEASED,
                    place + "since",
                    "It is a revision, and the course does not say its \"version\". Without it, nobody can tell the " +
                        "answers to this text from those to the earlier one",
                )
            }
            change.since > course.version -> report(
                ProblemKind.NOT_RELEASED,
                place + "since",
                "It belongs to version ${change.since}, and the course is ${course.version}",
            )
        }
    }

    private fun checkMockExams() {
        // With something left out, a section may have more questions than can be seen.
        val canCount = result.isWhole &&
            listOf("sections", "items", "exercises").all { result.broken[it].isNullOrEmpty() } &&
            sections.all.map { it.id }.repeated().isEmpty()
        val questions by lazy { questionsBySection() }
        course.mockExams.orEmpty().forEachIndexed { n, exam ->
            val place = result.place("mockExams", n)
            exam.from.forEachIndexed { m, part ->
                mustExist(sections, part.section, result.place("mockExams", n) + listOf("from", m, "section"))
                val available = if (canCount) questions[part.section] else null
                if (available != null && part.count > available) {
                    report(
                        ProblemKind.WRONG_VALUE,
                        place + listOf("from", m, "count"),
                        "It asks for ${part.count} questions, and the section \"${part.section}\" has $available, " +
                            "with those of the sections inside it. Ask for fewer, or add exercises",
                    )
                }
            }
            checkPassMark(exam, place)
        }
    }

    private fun checkPassMark(exam: MockExam, place: Place) {
        val passMark = exam.passMark ?: return
        val marks = exam.marks ?: return
        val exact = exam.from.sumOf { it.count.toDouble() } * marks.correct
        // For a computer, three times 0.7 is 2.0999999999999996, and 2.1 can be obtained.
        val rounded = round(exact * MILLION) / MILLION
        val most = if (abs(rounded - exact) <= abs(exact) * ROUNDING_ERROR) rounded else exact
        if (passMark > most) {
            report(
                ProblemKind.WRONG_VALUE,
                place + "passMark",
                "The most that can be obtained is ${DecimalSerializer.plain(most)}, and " +
                    "${DecimalSerializer.plain(passMark)} are needed to pass",
            )
        }
    }

    /**
     * How many questions each section has, with those inside it. What is generated has no limit, so it counts as more
     * than can be asked for.
     *
     * The innermost ones go first, and each gives its items to the one that contains it, moving those of whichever has
     * fewer. So it takes little even if they are very deep, and an item that is in two of them counts once.
     */
    private fun questionsBySection(): Map<String, Long> {
        val tasks = course.exercises.filter { one -> one.retired != true }.groupByText({ it.item }) { it.task }
        val questionsOf = tasks.entries.associateByText({ it.key }) { (_, own) ->
            own.sumOf {
                when (it) {
                    is Task.QuestionSet -> it.questions.size.toLong()
                    is Task.Generated -> NO_LIMIT
                    else -> 1L
                }
            }
        }
        val itemsOf = course.items
            .filter { item -> item.retired != true }
            .flatMap { item -> (listOfNotNull(item.section) + item.alsoIn.orEmpty()).map { it to item.id } }
            .groupByText({ it.first }) { it.second }
        val inside = sections.all.groupByText({ it.parent.orEmpty() }) { it.id }
        // From the outermost to the innermost. Those that contain themselves are never reached.
        val downwards = sections.all.filter { sections[it.parent] == null }.mapTo(mutableListOf()) { it.id }
        var next = 0
        while (next < downwards.size) downwards += inside[downwards[next++]].orEmpty()

        class Gathered {
            val items = TextSet()
            var questions = 0L
            fun add(item: String) {
                if (items.add(item)) questions += questionsOf[item] ?: 0L
            }
        }

        val gathered = textMap<Gathered>()
        return downwards.asReversed().associateByText({ it }) { section ->
            var all = Gathered()
            itemsOf[section].orEmpty().forEach(all::add)
            for (one in inside[section].orEmpty()) {
                var other = checkNotNull(gathered[one])
                if (other.items.size > all.items.size) all = other.also { other = all }
                other.items.forEach(all::add)
            }
            gathered[section] = all
            all.questions
        }
    }

    private fun checkStudyPlan() {
        activities.reportRepeated()
        activities.all.forEachIndexed { n, activity ->
            mustAllExist(sections, activity.from, result.place("activities", n) + "from")
            if (activity.action == Action.REVIEW) mustBeDone(activity.perWeek, result.place("activities", n))
        }
        // Those that there are although the course does not say so.
        val usualActivities = activitiesOf(course).drop(activities.all.size)
        course.studyPlan?.phases.orEmpty().forEachIndexed { n, phase ->
            for ((id, override) in phase.overrides) {
                val own = result.place("phases", n) + listOf("overrides", id)
                val usual = usualActivities.firstOrNull { it.id == id }
                if (usual == null) mustExist(activities, id, own)
                mustAllExist(sections, override.from, own + "from")
                // What was already wrong before the phase is reported only once.
                val isChanged = override.action != null || override.perWeek != null
                val action = override.action ?: (usual ?: activities[id])?.action
                if (isChanged && action == Action.REVIEW) mustBeDone(override.perWeek ?: activities[id]?.perWeek, own)
            }
        }
    }

    /** What is due would never be reviewed, and nobody would notice. */
    private fun mustBeDone(perWeek: Int?, place: Place) {
        if (perWeek == 0) report(
            ProblemKind.WRONG_VALUE, place + "perWeek",
            "Reviews cannot be left out of the plan. To stop studying something, the learner says so for its section",
        )
    }

    private companion object {
        const val EMPTY = "It is empty"

        /** The most fields that an object of the history can have. */
        const val MOST_PARTS = 1000
        val GAP_MARK = Regex("""\[\[(\d+)\]\]""")
        val IMAGE_EXTENSIONS = listOf("avif", "bmp", "gif", "heic", "jpg", "jpeg", "png", "svg", "tif", "tiff", "webp")
        const val MILLION = 1_000_000.0

        /** How far from a short number a product of two of them can fall, compared with its size. */
        const val ROUNDING_ERROR = 1e-12

        /** More than a part of a mock exam can ask for, and small enough to add many. */
        const val NO_LIMIT = Int.MAX_VALUE.toLong()
    }
}

/** Which positions a list has, in words. */
private fun positionsOf(list: List<*>, what: String) =
    if (list.isEmpty()) "there are no $what" else "the $what go from 0 to ${list.lastIndex}"

/** The positions of the values that are also earlier in the list. They are compared as they are written. */
internal fun List<Any>.repeated(): List<Int> {
    val seen = TextSet()
    return indices.filter { !seen.add(this[it].toString()) }
}

/**
 * The sections, one inside another, and the rules that apply to each. Each section is visited once, however deep it is.
 */
@CourseInternal
class SectionTree(private val course: Course) {
    private val byId = course.sections.orEmpty().associateByText { it.id }

    /** The sections that contain themselves, directly or through others. */
    val insideThemselves: Set<String> by lazy {
        val visited = TextSet()
        val found = TextSet()
        for (section in byId.values) {
            val path = TextSet()
            var next: Section? = section
            while (next != null && next.id !in visited && path.add(next.id)) next = byId[next.parent]
            // It stopped at a section of this same path, so the path goes around in circles from there on.
            if (next != null && next.id !in visited) found += path.dropWhile { it != next.id }
            visited += path
        }
        found
    }

    /** A rule is taken from the section, then from those that contain it, and finally from the course. */
    inner class Rule<T : Any>(private val which: (Rules) -> T?) {
        private val known = textMap<Known<T>>()

        operator fun get(section: String?): T? {
            val path = TextSet()
            var next = byId[section]
            var found: T? = null
            while (found == null && next != null && known[next.id] == null && path.add(next.id)) {
                found = next.rules?.let(which)
                if (found == null) next = byId[next.parent]
            }
            val value = found ?: next?.let { known[it.id]?.value } ?: course.rules?.let(which)
            for (id in path) known[id] = Known(value)
            return value
        }
    }
}

/** What is known of a section, which may be that no rule applies to it. */
private class Known<T>(val value: T?)

/** The position of the citation that supports each option, pair, step and so on, if it has one. */
private fun Task.citationPositions(): Map<String, List<Int?>> = when (this) {
    is Task.Choice -> mapOf("options" to options.map { it.citation })
    is Task.ShortAnswer -> mapOf("confusables" to confusables.orEmpty().map { it.citation })
    is Task.Match ->
        mapOf("pairs" to pairs.orEmpty().map { it.citation }, "entries" to entries.orEmpty().map { it.citation })
    is Task.Order -> mapOf("steps" to steps.map { it.citation })
    else -> emptyMap()
}
