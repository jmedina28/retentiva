/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/. */

package retentiva.course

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
    private val graders = tree.Rule { it.grader }

    /** The passages of each reading. If two have the same identifier, the first one counts. */
    private val passagesOf = mutableMapOf<String, Map<String, Passage>>()
    private val Reading.byPassage: Map<String, Passage>
        get() = passagesOf.getOrPut(id) { passages.asReversed().associateBy { it.id } }

    /**
     * What each passage said before each change, from the oldest to the newest: the reading, the passage and the texts.
     */
    private val earlierTexts: Map<Pair<String, String>, List<EarlierVersion>> =
        buildMap<Pair<String, String>, MutableList<EarlierVersion>> {
            for (change in changes.sortedBy { it.version }) {
                for (passage in change.passages) {
                    val texts = getOrPut(change.reading to passage.id) { mutableListOf() }
                    texts += EarlierVersion(change.version, passage.before)
                }
            }
        }

    private class EarlierVersion(val until: String?, val text: String)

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
        course.mockExams.orEmpty().forEachIndexed { n, exam ->
            exam.from.forEachIndexed { m, part ->
                mustExist(sections, part.section, result.place("mockExams", n) + listOf("from", m, "section"))
            }
        }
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
    private inner class ById<T>(val list: String, val all: List<T>, private val idOf: (T) -> String) {
        private val repeatedIds = all.map(idOf).let { ids -> ids.repeated().map { ids[it] } }.toSet()
        private val byId = all.associateBy(idOf) - repeatedIds
        private val broken = result.broken[list].orEmpty()
        private val brokenIds = broken.map { it.text("id") }.toSet()

        operator fun get(id: String?): T? = byId[id]

        /**
         * Whatever is there but has something wrong was already reported. If its identifier is not even known, it may
         * be this one. And if a file could not be read, it may be there.
         */
        fun mayExist(id: String) =
            id in byId || id in repeatedIds || id in brokenIds || null in brokenIds || !result.isWhole

        fun reportRepeated() {
            // The rows of a spreadsheet were already compared while reading it.
            if (result.isSpreadsheet) return
            val seen = mutableSetOf<String?>(null)
            val wellFormed = all.mapIndexed { n, one -> idOf(one) to result.place(list, n) }
            for ((id, place) in wellFormed + broken.map { it.text("id") to it.place }) {
                if (!seen.add(id) && id != null) {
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
            if (value.isNullOrEmpty() && !alreadyReported) {
                report(
                    ProblemKind.NEEDED_TO_PUBLISH,
                    Place(result.mainFile, listOf(field)),
                    "\"$field\" is missing, and it is needed to publish the course",
                )
            }
        }
    }

    private fun checkMedia(media: List<Media>?, place: Place) = media.orEmpty().forEachIndexed { n, one ->
        if (forPublication && one.description.isNullOrBlank() && isImage(one.file)) {
            report(
                ProblemKind.NO_DESCRIPTION,
                place + listOf("media", n),
                "The image \"${one.file}\" has no \"description\", so whoever cannot see it will not know " +
                    "what it shows",
            )
        }
        if (result.mediaFiles?.contains(one.file) == false) {
            report(
                ProblemKind.NO_MEDIA_FILE,
                place + listOf("media", n, "file"),
                whyNotFound(one.file, result.mediaFiles.orEmpty()),
            )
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
            val own = mutableSetOf<String>()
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
        val asked = course.exercises.filter { it.retired != true }.map { it.item }.toSet() +
            result.broken["exercises"].orEmpty().map { it.text("item") }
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
            if (item.id !in asked && null !in asked && result.isWhole) {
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
        checkQuestion(task, exercise.citations, item, place)
        if (task is Task.QuestionSet) task.questions.forEachIndexed { m, question ->
            val own = place + listOf("questions", m)
            checkMedia(question.media, own)
            checkQuestion(question.task, question.citations, item, own)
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

    private fun checkQuestion(task: Task, citations: List<Citation>?, item: Item?, place: Place) {
        checkTask(task, citations, place)
        val isGradedByLanguage = task is Task.ShortAnswer &&
            (task.answerKind == AnswerKind.SENTENCE || task.answerKind == AnswerKind.DICTATION)
        if (isGradedByLanguage && areRulesKnown && item != null && graders[item.section].isNullOrEmpty()) {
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
     * passage.
     */
    private fun earlierText(citation: Citation, reading: Reading?): String? {
        val version = citation.version ?: return null
        if (version == reading?.version) return null
        return earlierTextsOf(citation).firstOrNull { it.until != null && it.until > version }?.text
    }

    private fun earlierTextsOf(citation: Citation) = earlierTexts[citation.reading to citation.passage].orEmpty()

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

    private val passageWords = mutableMapOf<String, String>()

    /** Reports whatever keeps the exercise from having a possible answer. */
    private fun checkTask(task: Task, citations: List<Citation>?, place: Place) {
        /** [field] is its name or, if it is inside another one, the path to it. */
        fun wrong(field: Any, message: String) {
            val own = if (field is List<*>) place + field.filterNotNull() else place + field
            report(ProblemKind.UNANSWERABLE, own, message)
        }
        when (task) {
            is Task.Choice -> checkChoice(task, ::wrong)
            is Task.TrueFalse -> {
                if (task.wrongWords != null && (task.wrongWords.isBlank() || task.wrongWords !in task.statement)) {
                    wrong("wrongWords", "The wrong words are not in the statement")
                }
                if (task.isTrue && (task.wrongWords != null || task.correctWords != null)) {
                    wrong("isTrue", "It says that the statement is true, and also which of its words are wrong")
                }
            }
            is Task.GapFill -> checkGaps(task, ::wrong)
            is Task.ShortAnswer -> {
                if (task.answers.isEmpty()) wrong("answers", "It has no answers")
                if (task.answers.any { it.isBlank() }) wrong("answers", "One of its answers is empty")
            }
            is Task.SpotError ->
                if (task.wrongWord.isBlank() || task.wrongWord !in task.text) {
                    wrong("wrongWord", "The changed word, \"${task.wrongWord}\", is not in the text")
                }
            is Task.Match -> checkMatch(task, ::wrong)
            is Task.Order ->
                if (task.steps.size == 1) wrong("steps", "There is only one step, so there is nothing to put in order")
            is Task.SelfAssessed ->
                if (task.answer.isNullOrBlank() && citations.isNullOrEmpty()) {
                    wrong("answer", "It has neither an \"answer\" nor a citation that gives it")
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

    private fun checkChoice(task: Task.Choice, wrong: (Any, String) -> Unit) {
        val field = if (task.correctOptions != null) "correctOptions" else "correct"
        val correct = task.correctOptions ?: listOfNotNull(task.correct)
        if (correct.isEmpty()) wrong(field, "It does not say which option is correct")
        for (position in correct.toSet()) {
            if (position !in task.options.indices) {
                wrong(field, "It says that option $position is correct, but ${positionsOf(task.options, "options")}")
            }
        }
        if (correct.repeated().isNotEmpty()) wrong(field, "The same option appears twice")
        if (task.correct != null && task.correctOptions != null) {
            wrong("correctOptions", "It has both \"correct\" and \"correctOptions\", and it can only have one of them")
        }
        if (task.options.size == 1) wrong("options", "There is only one option, so there is nothing to choose")
        for (n in task.options.map { it.text }.repeated()) wrong(listOf("options", n), "Two options are the same")
    }

    private fun checkGaps(task: Task.GapFill, wrong: (Any, String) -> Unit) {
        val marked = GAP_MARK.findAll(task.text).map { it.groupValues[1].toIntOrNull() ?: 0 }.toSet()
        task.gaps.forEachIndexed { n, accepted ->
            if (n + 1 !in marked) wrong("text", "The mark of gap ${n + 1}, [[${n + 1}]], is not in the text")
            if (accepted.any { it.isBlank() }) {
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
        for (mark in marked) {
            if (mark - 1 !in task.gaps.indices) {
                wrong("gaps", "The text has a gap [[$mark]], and nothing says what goes in it")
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
            task.pairs != null -> if (task.pairs.isEmpty()) wrong("pairs", "It has no pairs")
            task.categories == null || task.entries.isNullOrEmpty() ->
                wrong("pairs", "It needs \"pairs\", or \"categories\" with their \"entries\"")
            else -> task.entries.forEachIndexed { n, entry ->
                if (entry.category !in task.categories.indices) {
                    wrong(
                        listOf("entries", n, "category"),
                        "It goes in category ${entry.category}, but ${positionsOf(task.categories, "categories")}",
                    )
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

    private fun checkStudyPlan() {
        activities.reportRepeated()
        activities.all.forEachIndexed { n, activity ->
            mustAllExist(sections, activity.from, result.place("activities", n) + "from")
        }
        course.studyPlan?.phases.orEmpty().forEachIndexed { n, phase ->
            for ((id, override) in phase.overrides) {
                val own = result.place("phases", n) + listOf("overrides", id)
                mustExist(activities, id, own)
                mustAllExist(sections, override.from, own + "from")
            }
        }
    }

    private companion object {
        val GAP_MARK = Regex("""\[\[(\d+)\]\]""")
        val IMAGE_EXTENSIONS = listOf("avif", "bmp", "gif", "heic", "jpg", "jpeg", "png", "svg", "tif", "tiff", "webp")
    }
}

/** Which positions a list has, in words. */
private fun positionsOf(list: List<*>, what: String) =
    if (list.isEmpty()) "there are no $what" else "the $what go from 0 to ${list.lastIndex}"

/** The positions of the values that are also earlier in the list. */
internal fun List<*>.repeated(): List<Int> {
    val seen = mutableSetOf<Any?>()
    return indices.filter { !seen.add(this[it]) }
}

/**
 * The sections, one inside another, and the rules that apply to each. Each section is visited once, however deep it is.
 */
internal class SectionTree(private val course: Course) {
    private val byId = course.sections.orEmpty().associateBy { it.id }

    /** The sections that contain themselves, directly or through others. */
    val insideThemselves: Set<String> by lazy {
        val visited = mutableSetOf<String>()
        val found = mutableSetOf<String>()
        for (section in byId.values) {
            val path = linkedSetOf<String>()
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
        private val known = mutableMapOf<String, T?>()

        operator fun get(section: String?): T? {
            val path = linkedSetOf<String>()
            var next = byId[section]
            var found: T? = null
            while (found == null && next != null && next.id !in known && path.add(next.id)) {
                found = next.rules?.let(which)
                if (found == null) next = byId[next.parent]
            }
            val value = found ?: known[next?.id] ?: course.rules?.let(which)
            for (id in path) known[id] = value
            return value
        }
    }
}

/** The position of the citation that supports each option, pair, step and so on, if it has one. */
private fun Task.citationPositions(): Map<String, List<Int?>> = when (this) {
    is Task.Choice -> mapOf("options" to options.map { it.citation })
    is Task.ShortAnswer -> mapOf("confusables" to confusables.orEmpty().map { it.citation })
    is Task.Match ->
        mapOf("pairs" to pairs.orEmpty().map { it.citation }, "entries" to entries.orEmpty().map { it.citation })
    is Task.Order -> mapOf("steps" to steps.map { it.citation })
    else -> emptyMap()
}
