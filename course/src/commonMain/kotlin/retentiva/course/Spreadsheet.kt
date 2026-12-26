/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/. */

package retentiva.course

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import retentiva.textmap.getOrPut
import retentiva.textmap.textMap

/*
 * A spreadsheet saved as CSV, with one question per row. Each row becomes an item with its exercise.
 * `docs/spreadsheet-import.md` explains it.
 *
 * Progress is tied forever to the identifier of the item, so where it comes from is what matters most here:
 *
 * - If the sheet has one, it is used.
 * - If not, it is taken from the question, never from the row number. Sorting the rows or inserting one never gives
 *   anybody the progress of another question. Fixing a word of the question does change it, and this is why there is a
 *   warning.
 */

/** Reads a sheet. [fileName] names the course if the sheet does not. */
fun readSpreadsheet(text: String, fileName: String): ReadResult = Spreadsheet(text, fileName).read()

/**
 * The same sheet with its column of identifiers, ready to be opened again. Identifiers that were there are kept, and
 * every other row gets the one that it had without the column. The name and the identifier of the course are written
 * too, because without them they come from the name of the file, and the copy has another one. That way no progress is
 * lost.
 *
 * `null` if any of its rows or columns has a problem. A copy would hide it: a stray cell could become an identifier,
 * and of two rows with the same question nobody knows which one was studied.
 */
fun addIdentifiers(text: String, fileName: String): String? = Spreadsheet(text, fileName).withIdentifiers()

/** Between the answer and the other ones, when they are shown together. */
internal const val BETWEEN_ANSWERS = " / "

/** What each column is, and the titles that it can have. */
private enum class Column(vararg val titles: String) {
    ID("id", "identifier"),
    QUESTION("question", "questions"),
    ANSWER("answer", "answers"),
    OTHER_ANSWER("other answer", "other answers"),
    WRONG("wrong", "wrong answer", "wrong option"),
    EXPLANATION("explanation"),
    SECTION("section"),
    TAGS("tags", "tag"),
    TYPE("type"),
    RETIRED("retired"),
    EXTRA("extra");

    /** There can be several of these: `wrong 1`, `wrong 2` and so on. */
    val repeats get() = this == OTHER_ANSWER || this == WRONG || this == EXTRA
}

/** A column, and its title as it was written. */
private class Title(val column: Column, val written: String) {
    /** What comes after `extra`. */
    val extraName: String get() = written.drop(Column.EXTRA.titles.first().length).trimStart(' ', ':', '.', '-', '_')
}

private class Spreadsheet(textWithMark: String, private val fileName: String) {
    private val findings = mutableListOf<Finding>()
    private val settings = mutableMapOf<String, String>()
    private var settingRows = emptyList<Row>()
    private var separator = ';'

    /** Whether the sheet says which separator it uses, in a first line of its own. */
    private var isSeparatorDeclared = false
    private var rows = emptyList<Row>()
    private var longCells = emptyList<LongCell>()
    private var titles = emptyList<Title?>()

    init {
        open(textWithMark.removePrefix("\uFEFF"))
    }

    private fun report(kind: ProblemKind, row: Int?, message: String) {
        findings += Finding(kind, if (row == null) Place(fileName) else atRow(row), message)
    }

    private fun atRow(row: Int) = Place(fileName, listOf(ROW, row))

    private fun open(text: String) {
        // Some spreadsheet programs write the separator in a first line of their own, which they do not show as a row.
        val first = text.lineSequence().first()
        isSeparatorDeclared = first.startsWith(SEPARATOR_LINE) && first.length == SEPARATOR_LINE.length + 1
        val sheet = if (isSeparatorDeclared) text.drop(first.length).removePrefix("\r").removePrefix("\n") else text
        separator = if (isSeparatorDeclared) first.last() else guessSeparator(sheet)
        val table = readTable(sheet, separator)
        if (table.fault != null) return report(ProblemKind.ROW, table.rows.last().number, table.fault)
        longCells = table.longCells
        val all = table.rows.filter { !it.isBlank }
        settingRows = settingsOf(all)
        rows = all.drop(settingRows.size)
        if (rows.isEmpty()) return reportNoQuestions()
        settingRows.forEach(::readSetting)
        readTitles()
        if (rows.isEmpty()) reportNoQuestions()
    }

    private fun reportNoQuestions() {
        val hint = ". The rows that end in a colon were taken as settings. If they are questions, add a row with the " +
            "titles question and answer above them"
        report(ProblemKind.ROW, null, "The sheet has no questions" + if (settingRows.isEmpty()) "" else hint)
    }

    /** A sheet read with one of the possible separators, without its settings. */
    private inner class Candidate(val separator: Char, sheet: String) {
        private val table = readTable(sheet, separator)

        /**
         * If something in it cannot be read, these are the rows up to there. They are enough to recognize the titles.
         */
        private val rows = table.rows.filter { !it.isBlank }.let { it.drop(settingsOf(it).size) }
        val hasTitles = rows.firstOrNull()?.let { it.cells.size > 1 && it.isTitleRow } == true

        /** Whether it leaves the same number of cells in every row, and more than one. */
        val isRegular = table.fault == null && rows.isNotEmpty() && rows.first().cells.size > 1 &&
            rows.all { it.cells.size == rows.first().cells.size }
        val rowsWithSeveralCells = table.rows.count { it.cells.size > 1 }

        /**
         * Whether it could be the right one, although a badly quoted cell keeps the sheet from being read with it:
         * every line has the same number of separators outside the quotation marks.
         */
        val isPossible = table.fault != null && separatorsOutsideQuotes(sheet).let { counts ->
            counts.isNotEmpty() && counts.first() > 0 && counts.all { it == counts.first() }
        }

        /** How many there are in each line that is not blank. */
        private fun separatorsOutsideQuotes(sheet: String): List<Int> {
            val counts = mutableListOf<Int>()
            var count = 0
            var isBlank = true
            var isQuoted = false
            for (character in sheet + "\n") {
                if (character == '"') isQuoted = !isQuoted
                if ((character == '\n' || character == '\r') && !isQuoted) {
                    if (!isBlank) counts += count
                    count = 0
                    isBlank = true
                } else {
                    if (character == separator && !isQuoted) count++
                    isBlank = isBlank && (character.isWhitespace() || character == separator)
                }
            }
            return counts
        }
    }

    /**
     * The one that leaves a row of titles that is understood. If there are no titles, the one that leaves the same
     * number of cells in every row. Taking the first one that appears would fail as soon as a question had a comma.
     */
    private fun guessSeparator(sheet: String): Char {
        val candidates = SEPARATORS.map { Candidate(it, sheet) }
        val withTitles = candidates.firstOrNull { it.hasTitles }
        val regular = candidates.filter { it.isRegular }
        val possible = regular + candidates.filter { it.isPossible }
        if (withTitles == null && regular.isNotEmpty() && possible.size > 1) {
            val separators = possible.joinToString(" or ") { "\"${it.separator}\"" }
            report(
                ProblemKind.COLUMN,
                null,
                "It is not clear whether $separators separates the columns. " +
                    "Add a first row with the titles question and answer",
            )
        }
        return (withTitles ?: regular.firstOrNull() ?: candidates.maxBy { it.rowsWithSeveralCells }).separator
    }

    // Settings

    /**
     * Above the titles, a row whose first cell ends in a colon says something about the whole sheet: `name:`,
     * `language:`.
     */
    private fun settingsOf(rows: List<Row>): List<Row> {
        val candidates = rows.takeWhile { it.canBeSetting }
        // Without titles below and without any known name, they are only questions that end in a colon.
        val areSettings = rows.getOrNull(candidates.size)?.isTitleRow == true ||
            candidates.any { it.settingName in SETTINGS }
        return if (areSettings) candidates else emptyList()
    }

    /** A row of titles may also have colons: `Id:`, `Question:`, `Answer:`. */
    private val Row.canBeSetting: Boolean
        get() = cells.first().trim().let { it.endsWith(":") && it.length > 1 } &&
            !(hasBothTitles || isTitleRow && settingName !in SETTINGS)

    private val Row.hasBothTitles: Boolean
        get() = cells.map(::columnFor).containsAll(listOf(Column.QUESTION, Column.ANSWER))

    /** What is left after pasting a sheet below another one. */
    private val Row.hasTitlesAgain: Boolean
        get() = hasBothTitles && cells.all { it.isBlank() || columnFor(it) != null }

    private val Row.settingName: String get() = words(cells.first()).joinToString(" ")

    private fun readSetting(row: Row) {
        val written = row.cells.first().trim().dropLast(1)
        val setting = row.settingName
        val values = row.cells.drop(1).map { it.trim() }.filter { it.isNotEmpty() }
        when {
            setting !in SETTINGS ->
                report(
                    ProblemKind.COLUMN,
                    row.number,
                    "Unknown setting \"$written\". You can use: ${SETTINGS.joinToString()}",
                )
            values.isEmpty() ->
                report(
                    ProblemKind.COLUMN,
                    row.number,
                    "The setting \"$written\" has no value. Write it in the next cell",
                )
            values.size > 1 ->
                report(
                    ProblemKind.COLUMN,
                    row.number,
                    "The setting \"$written\" has more than one value. If the value contains \"$separator\", " +
                        "put it in quotation marks",
                )
            setting in settings -> report(ProblemKind.COLUMN, row.number, "The setting \"$written\" appears twice")
            setting == "type" && typeOf(values.single()) !in TYPES ->
                report(ProblemKind.COLUMN, row.number, noSuchType(values.single()))
            setting == "section" && !canBeSection(values.single()) ->
                report(ProblemKind.COLUMN, row.number, noSectionId(values.single()))
            setting == "version" && !isDate(values.single(), yearIsEnough = false) ->
                report(
                    ProblemKind.COLUMN,
                    row.number,
                    "The version must be a date such as 2027-01-15. If the spreadsheet program rewrites it, " +
                        "format the cell as text",
                )
            else -> settings[setting] = values.single()
        }
    }

    // Columns

    private fun columnFor(title: String): Column? {
        val all = words(title)
        if (all.size > 1 && all.first() == EXTRA) return Column.EXTRA
        val (whole, withoutNumber) =
            listOf(all, if (endsInNumber(all)) all.dropLast(1) else all).map { it.joinToString(" ") }
        // Only what can be repeated has a number, as in `wrong 2`. `Question 1` is a question.
        return Column.entries.find { whole in it.titles || it.repeats && withoutNumber in it.titles }
    }

    private fun endsInNumber(words: List<String>) = words.size > 1 && words.last().all { it in '0'..'9' }

    private val Row.isTitleRow: Boolean
        get() = cells.any { cell -> columnFor(cell).let { it == Column.QUESTION || it == Column.ANSWER } }

    /** Without this, a sheet with a typo in its titles would get one more question, and nobody would notice. */
    private val Row.hasMisspelledTitles: Boolean
        get() = cells
            .zip(listOf(Column.QUESTION, Column.ANSWER))
            .all { (cell, column) ->
                val said = words(cell)
                !endsInNumber(said) && editDistance(said.joinToString(" "), column.titles.first()) <= MOST_TYPOS
            }

    private fun readTitles() {
        val first = rows.first()
        // Spreadsheet programs fill the rows with empty cells.
        val width = first.cells.indexOfLast { it.isNotBlank() } + 1
        val isUntitled = width == 2 && settingRows.isEmpty()
        val isHalfTitled = isUntitled && first.cells.take(2).count { columnFor(it) != null } == 1
        val titlesBelow = rows.drop(1).find { it.hasBothTitles }
        when {
            isHalfTitled && first.isTitleRow -> report(
                ProblemKind.COLUMN,
                first.number,
                "Only one of these two cells is the title of a column. If this row has the titles, they must be " +
                    "\"question\" and \"answer\". If it is a question, add a row with those titles above it",
            )
            first.isTitleRow -> {
                rows = rows.drop(1)
                useTitles(first)
            }
            // The whole sheet was sorted with its titles, or the settings above them do not end in a colon.
            isUntitled && titlesBelow != null ->
                report(
                    ProblemKind.COLUMN,
                    titlesBelow.number,
                    "These are the titles of the columns, and there are rows above them. If those are questions, " +
                        "move the titles to the first row. If they are settings, each one must end in a colon, " +
                        "such as \"name:\"",
                )
            isUntitled && first.hasMisspelledTitles ->
                report(
                    ProblemKind.COLUMN,
                    first.number,
                    "This row looks like the titles of the columns, but they must be \"question\" and \"answer\"",
                )
            isUntitled -> titles = listOf(Column.QUESTION, Column.ANSWER).map { Title(it, it.titles.first()) }
            width == 1 && rows.any { row -> row.cells.drop(1).any { it.isNotBlank() } } ->
                report(
                    ProblemKind.COLUMN,
                    first.number,
                    "This row is neither the titles of the columns nor a setting. Remove it, or write it as " +
                        "\"name:\" with its value in the next cell",
                )
            width == 1 ->
                report(
                    ProblemKind.COLUMN,
                    first.number,
                    "There is only one column. At least two are needed: the question and the answer",
                )
            else -> {
                val why =
                    if (settingRows.isEmpty()) ""
                    else "The rows above end in a colon, so they are taken as settings. "
                report(
                    ProblemKind.COLUMN,
                    first.number,
                    "${why}This row must have the title of each column. $COLUMNS_THAT_EXIST",
                )
            }
        }
    }

    private fun useTitles(row: Row) {
        titles = row.cells.mapIndexed { n, written ->
            val column = columnFor(written)
            // Spreadsheet programs leave behind a column without a title or contents after deleting it.
            val isLeftover = written.isBlank() && rows.all { it.cells.getOrNull(n).isNullOrBlank() }
            if (column == null && !isLeftover) {
                report(
                    ProblemKind.COLUMN,
                    row.number,
                    "Column ${n + 1} has an unknown title, \"${written.trim()}\". $COLUMNS_THAT_EXIST",
                )
            }
            column?.let { Title(it, written.trim()) }
        }
        for ((column, own) in titles.filterNotNull().groupBy { it.column }) {
            if (own.size > 1 && !column.repeats) {
                report(
                    ProblemKind.COLUMN,
                    row.number,
                    "There are ${own.size} columns called \"${column.titles.first()}\", and there can only be one",
                )
            }
        }
        val extras = titles.filter { it?.column == Column.EXTRA }.map { it!!.extraName }
        if ("" in extras) {
            report(
                ProblemKind.COLUMN,
                row.number,
                "A column called \"extra\" needs a name after it, such as \"extra page\"",
            )
        }
        if (extras.toTextSet().size < extras.size) {
            report(
                ProblemKind.COLUMN,
                row.number,
                "Two columns called \"extra\" have the same name, and one of them would be lost",
            )
        }
        for (column in listOf(Column.QUESTION, Column.ANSWER)) {
            if (titles.none { it?.column == column }) {
                report(ProblemKind.COLUMN, row.number, "The column \"${column.titles.first()}\" is missing")
            }
        }
    }

    // Rows

    private fun Row.all(column: Column): List<String> =
        titles.indices
            .filter { titles[it]?.column == column }
            .map { cells.getOrNull(it).orEmpty().trim() }
            .filter { it.isNotEmpty() }

    private fun Row.one(column: Column): String? = all(column).firstOrNull()

    /** The one that the row has or, if it has none, the one that comes from its question. */
    private val Row.identifier: String?
        get() = one(Column.ID) ?: one(Column.QUESTION)?.let(::identifierFrom)?.ifEmpty { null }

    /** The cells that are asked for, or that say which question it is. */
    private fun Row.askedCells(): List<String> =
        listOf(Column.ID, Column.QUESTION, Column.ANSWER, Column.OTHER_ANSWER, Column.WRONG).flatMap { all(it) }

    private val Row.hasLostLetters: Boolean get() = askedCells().any(::isOnlyQuestionMarks)

    /** In a row or two, `??` can be what is meant. In more, the file was saved without its letters. */
    private val isSavedWithoutLetters by lazy { rows.count { it.hasLostLetters } >= ROWS_THAT_TELL }

    private fun isOnlyQuestionMarks(cell: String) = cell.length >= 2 && cell.all { it == '?' }

    /** What a formula that did not work leaves in its cell, such as `#REF!`. */
    private fun isErrorOfTheProgram(cell: String) = cell in NOT_AVAILABLE ||
        cell.startsWith('#') && (cell.endsWith('!') || cell.endsWith('?')) &&
        cell.none { it.isWhitespace() || it.isLowerCase() }

    /** The questions already read, and what they share. */
    private inner class Contents {
        val sections = textMap<Section>()
        val items = mutableListOf<Item>()
        val exercises = mutableListOf<Exercise>()
        val places = mutableListOf<Place>()
        val withoutIdentifier = mutableListOf<Place>()

        /** Rows with a problem. They are kept in order not to say as well that their questions have disappeared. */
        val broken = mutableListOf<Broken>()
        private val rowOf = textMap<Int>()
        private val givenIds = rows.mapNotNull { it.one(Column.ID) }.toTextSet()

        fun add(row: Row) {
            val before = items.size
            read(row)
            if (items.size == before) {
                // A lost identifier could be any of those that were published.
                val id = row.identifier?.takeUnless(::isOnlyQuestionMarks)
                broken += Broken(JsonObject(id?.let { mapOf("id" to JsonPrimitive(it)) }.orEmpty()), atRow(row.number))
            }
        }

        private fun read(row: Row) {
            // Whatever else was said about the row would be wrong.
            if (isSavedWithoutLetters && row.hasLostLetters) {
                return report(
                    ProblemKind.ROW,
                    row.number,
                    "It has a cell with only question marks: the spreadsheet program lost its letters when it saved " +
                        "the file. Go back to the original and save it as \"CSV UTF-8\"",
                )
            }
            if (row.hasTitlesAgain) {
                return report(
                    ProblemKind.ROW,
                    row.number,
                    "The titles of the columns are here again. Remove this row, and check that the columns below it " +
                        "are in the same order. If it is a question, give it an identifier",
                )
            }
            if (row.cells.drop(titles.size).any { it.isNotBlank() }) {
                return report(
                    ProblemKind.ROW,
                    row.number,
                    "It has more cells than there are columns. A cell that contains \"$separator\" must be " +
                        "in quotation marks",
                )
            }
            val question = row.one(Column.QUESTION)
                ?: return report(ProblemKind.ROW, row.number, "The question is missing")
            val given = row.one(Column.ID)
            if (given == null) withoutIdentifier += atRow(row.number)
            val id = row.identifier.orEmpty()
            if (id.isEmpty()) {
                return report(
                    ProblemKind.ROW,
                    row.number,
                    "The question has no letters or digits, so no identifier can be taken from it. " +
                        "Give it one, in a column called \"id\"",
                )
            }
            val earlier = rowOf.getOrPut(id) { row.number }
            if (earlier != row.number) {
                return report(ProblemKind.REPEATED_ID, row.number, whyRepeated(id, earlier, isGiven = given != null))
            }
            val task = taskOf(row) ?: return
            val written = row.one(Column.SECTION)
            if (written != null && !canBeSection(written)) {
                return report(ProblemKind.ROW, row.number, noSectionId(written))
            }
            val section = (written ?: settings["section"])?.let(::addSection)
            items += Item(
                id,
                section = section,
                tags = tagsOf(row).ifEmpty { null },
                retired = isRetired(row),
                extra = extraOf(row),
            )
            exercises += Exercise(
                "$id-1",
                id,
                task,
                if (task is Task.Choice) Level.RECOGNIZE else Level.RECALL,
                question,
                explanation = row.one(Column.EXPLANATION),
            )
            places += atRow(row.number)
        }

        private fun whyRepeated(id: String, earlier: Int, isGiven: Boolean) =
            if (isGiven || id in givenIds)
                "Row $earlier already has the identifier \"$id\". Progress is tied to it, so each row needs its own"
            else
                "Row $earlier has the same question, or one that differs only in accents, capital letters or " +
                    "punctuation. Say in the question what tells them apart, as in \"bank (of a river)\". If they " +
                    "ask for the same thing, remove one. If the difference is only an accent, give each one its own " +
                    "identifier, in a column called \"id\""

        /** `World > Europe` is a section inside another one. */
        private fun addSection(written: String): String? {
            var parent: String? = null
            for (name in sectionNames(written)) {
                val id = listOfNotNull(parent, identifierFrom(name)).joinToString("/")
                if (sections[id] == null) sections[id] = Section(id, name, parent)
                parent = id
            }
            return parent
        }
    }

    private fun sectionNames(written: String) = written.split('>').map { it.trim() }.filter { it.isNotEmpty() }

    private fun canBeSection(written: String): Boolean = sectionNames(written).let { names ->
        names.size in 1..DEEPEST_SECTION + 1 && names.none { identifierFrom(it).isEmpty() }
    }

    private fun noSectionId(written: String) =
        if (sectionNames(written).size > DEEPEST_SECTION + 1) {
            "A section cannot be inside more than $DEEPEST_SECTION others"
        }
        else "The section \"$written\" has no letters or digits, so no identifier can be taken from it"

    private val courseName: String
        get() = settings["name"] ?: fileName.substringAfterLast('/').substringAfterLast('\\').substringBeforeLast('.')
    private val courseId: String get() = settings["id"] ?: identifierFrom(courseName)

    fun read(): ReadResult {
        // If the columns are not understood, whatever was said about the rows would be wrong.
        if (findings.isEmpty() && courseName.isBlank()) {
            report(
                ProblemKind.COLUMN,
                null,
                "The course has no name, and the name of the file gives none. " +
                    "Add the setting \"name\" above the titles",
            )
        }
        if (findings.isEmpty() && courseId.isEmpty()) {
            report(
                ProblemKind.COLUMN,
                null,
                "The course has no identifier, and its name has no letters or digits to take one from. " +
                    "Add the setting \"id\"",
            )
        }
        val isUnderstood = findings.isEmpty()
        val contents = Contents()
        if (isUnderstood) rows.forEach(contents::add)
        val course = Course(
            format = 1,
            id = courseId,
            name = courseName,
            language = settings["language"],
            teaches = settings["teaches"],
            version = settings["version"],
            license = settings["license"],
            attribution = settings["attribution"],
            sections = ByText(contents.sections).values.toList().ifEmpty { null },
            items = contents.items,
            exercises = contents.exercises,
        )
        val places = mapOf("items" to contents.places, "exercises" to contents.places)
        val nameless = if ("id" in settings) null else Warning(WarningKind.NO_COURSE_IDENTIFIER, 1, 1) { emptyList() }
        val warnings =
            listOfNotNull(longCells(), lostText(), nameless, missingIdentifiers(contents.withoutIdentifier))
        val broken = mapOf("items" to contents.broken, "exercises" to contents.broken)
        return ReadResult(
            course, findings, places, broken, isIdentified = isUnderstood, isWhole = isUnderstood, mediaFiles = null,
            mainFile = fileName, stretches = emptyList(), ::locate, warnings, isSpreadsheet = true,
        )
    }

    private fun longCells(): Warning? {
        if (longCells.isEmpty()) return null
        return Warning(WarningKind.LONG_CELL, longCells.size, rows.size) {
            longCells.map { cell ->
                Location(fileName, cell.row, ROW, null, "a cell with ${cell.lines} lines", listOf(ROW, cell.row))
            }
        }
    }

    private fun lostText(): Warning? {
        val lost = rows.filter { row ->
            val cells = row.askedCells()
            // If they are already an error, nothing else is said about the row.
            if (cells.any(::isOnlyQuestionMarks)) !isSavedWithoutLetters else cells.any(::isErrorOfTheProgram)
        }.map { atRow(it.number) }
        return if (lost.isEmpty()) null else Warning(WarningKind.LOST_TEXT, lost.size, rows.size) { locate(lost) }
    }

    private fun missingIdentifiers(places: List<Place>): Warning? =
        if (places.isEmpty()) null else Warning(WarningKind.NO_IDENTIFIER, places.size, rows.size) { locate(places) }

    private fun locate(places: List<Place>) = places.map { place ->
        val row = place.path.getOrNull(1).takeIf { place.path.firstOrNull() == ROW } as? Int
        val field = place.path.drop(if (row == null) 0 else 2).filterIsInstance<String>()
            .joinToString { COLUMN_OF_FIELD[it] ?: it }
        Location(fileName, row, if (row == null) "" else ROW, null, field, place.path)
    }

    private fun taskOf(row: Row): Task? {
        val answer = row.one(Column.ANSWER)
        val others = row.all(Column.OTHER_ANSWER)
        val wrong = row.all(Column.WRONG)
        val written = row.one(Column.TYPE) ?: settings["type"].takeIf { wrong.isEmpty() }
        val type = written?.let(::typeOf) ?: if (wrong.isEmpty()) SELF_ASSESSED else CHOICE
        val problem = when {
            answer == null -> "The answer is missing"
            type !in TYPES -> noSuchType(written.orEmpty())
            type == CHOICE && wrong.isEmpty() -> "A \"$CHOICE\" needs other options, in columns called \"wrong\""
            type == CHOICE && others.isNotEmpty() ->
                "A \"$CHOICE\" has a single answer, and this row also has an \"other answer\""
            type != CHOICE && wrong.isNotEmpty() ->
                "It has wrong options, so its type must be \"$CHOICE\", not \"$type\""
            else -> null
        }
        if (answer == null || problem != null) {
            report(ProblemKind.ROW, row.number, problem.orEmpty())
            return null
        }
        return when (type) {
            CHOICE -> Task.Choice((listOf(answer) + wrong).map { Option(it) }, correct = 0)
            SHORT_ANSWER -> Task.ShortAnswer(answers = listOf(answer) + others)
            else -> Task.SelfAssessed((listOf(answer) + others).joinToString(BETWEEN_ANSWERS))
        }
    }

    /** `Short answer` is `short-answer`. */
    private fun typeOf(written: String) = words(written).joinToString("-")

    private fun noSuchType(written: String) = "Unknown type \"$written\". It can be ${TYPES.joinToString(" or ")}"

    private fun tagsOf(row: Row): List<String> =
        listOf(row.one(Column.TAGS), settings["tags"])
            .flatMap { it.orEmpty().split(',') }
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .toTextSet()
            .toList()

    private fun isRetired(row: Row): Boolean? {
        val said = row.one(Column.RETIRED) ?: return null
        val answer = words(said).joinToString(" ")
        if (answer !in YES && answer !in NO) {
            report(ProblemKind.ROW, row.number, "\"retired\" must be yes or no, and it says \"$said\"")
        }
        return if (answer in YES) true else null
    }

    private fun extraOf(row: Row): JsonObject? {
        val fields = titles.withIndex().filter { it.value?.column == Column.EXTRA }.mapNotNull { (n, title) ->
            val value = row.cells.getOrNull(n)?.trim()?.takeIf { it.isNotEmpty() }
            value?.let { title!!.extraName to JsonPrimitive(it) }
        }
        return if (fields.isEmpty()) null else JsonObject(fields.associateByText({ it.first }) { it.second })
    }

    fun withIdentifiers(): String? {
        if (read().findings.isNotEmpty()) return null
        val existing = titles.indexOfFirst { it?.column == Column.ID }
        val column = if (existing >= 0) existing else titles.size
        val completed = rows.map { row ->
            val cells = MutableList(maxOf(row.cells.size, column + 1)) { row.cells.getOrNull(it).orEmpty() }
            if (cells[column].isBlank()) cells[column] = row.identifier.orEmpty()
            cells
        }
        val names = titles.map { it?.written.orEmpty() } + if (existing >= 0) emptyList() else listOf("id")
        val missing = listOf("name" to courseName, "id" to courseId).filter { it.first !in settings }
        val written = settingRows.map { it.cells } + missing.map { (setting, value) -> listOf("$setting:", value) }
        val declaration = if (isSeparatorDeclared) "$SEPARATOR_LINE$separator\r\n" else ""
        // The mark at the beginning tells spreadsheet programs that the file is UTF-8.
        return "\uFEFF" + declaration +
            (written + listOf(names) + completed).joinToString("") { writeRow(it, separator) + "\r\n" }
    }

    private companion object {
        const val ROW = "row"
        const val EXTRA = "extra"
        const val MOST_TYPOS = 2
        const val DEEPEST_SECTION = 20

        /** With fewer rows of question marks, they may be what the author wrote. */
        const val ROWS_THAT_TELL = 3

        /** The errors of a spreadsheet program that do not end in `!` or `?`. */
        val NOT_AVAILABLE = listOf("#N/A", "#N/D", "#NV")

        /** The column that each field of an exercise comes from, if it has another name. */
        val COLUMN_OF_FIELD = mapOf("prompt" to "question", "answers" to "answer", "options" to "wrong")
        const val SEPARATOR_LINE = "sep="
        const val SELF_ASSESSED = "self-assessed"
        const val SHORT_ANSWER = "short-answer"
        const val CHOICE = "choice"
        val TYPES = listOf(SELF_ASSESSED, SHORT_ANSWER, CHOICE)
        val SEPARATORS = listOf(';', '\t', ',', '|')
        val SETTINGS =
            listOf("name", "id", "language", "teaches", "version", "license", "attribution", "section", "tags", "type")
        val YES = listOf("yes", "x", "true", "1")
        val NO = listOf("no", "false", "0")
        const val COLUMNS_THAT_EXIST =
            "You can use: id, question, answer, other answer, wrong, explanation, section, tags, type, retired " +
                "and any that starts with \"extra\""
    }
}
