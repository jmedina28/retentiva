/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/. */

package retentiva.course

import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SpreadsheetTest {
    @Test
    fun everySheetGivesItsCourseOrSaysWhatIsMissing() = runCases("spreadsheets.json") { case ->
        val result = readSpreadsheet(case.text("sheet"), case["file"].asText ?: "sheet.csv")
        assertProblems(case, validate(result, forPublication = case.isTrue("forPublication")))
        val course = result.course
        case["course"]?.let { assertEquals(it, Json.parseToJsonElement(writeCourse(course!!))) }
        case.texts("items")?.let { expected -> assertEquals(expected, course!!.items.map { it.id }) }
        case.texts("answers")?.let { expected ->
            assertEquals(expected, course!!.exercises.map { (it.task as Task.SelfAssessed).answer })
        }
        case.texts("sections")?.let { expected -> assertEquals(expected, course!!.sections!!.map { it.id }) }
        case["extra"]?.let { assertEquals<Any?>(it, course!!.items.first().extra) }
        case.texts("warnings")?.let { expected ->
            assertEquals(expected, findWarnings(result).map { it.inOneLine() }.sorted())
        }
    }

    private val capitals =
        "question;answer\r\nCapital of France?;Paris\r\nCapital of Italy?;Rome\r\nCapital of Greece?;Athens\r\n"

    @Test
    fun aRowThatLostItsIdentifierCouldBeAnyOfThePublishedOnes() {
        fun read(vararg ids: String) = readSpreadsheet(
            "id;question;answer\n" + ids.withIndex().joinToString("") { (n, id) -> "$id;question $n;$n\n" },
            "sheet.csv",
        )
        val published = read("один", "два", "три").course!!
        val gone = compareWithPublished(read("??", "??", "??"), published).filter { it.kind == ProblemKind.DISAPPEARED }
        assertEquals(emptyList(), gone)
    }

    private fun identifiers(sheet: String) =
        readSpreadsheet(sheet, "sheet.csv").course!!.exercises.associate { it.prompt to it.item }

    @Test
    fun withoutIdentifiersSortingTheRowsChangesNone() {
        val (titles, france, italy, greece) = capitals.lines()
        val sorted = listOf(titles, greece, "Capital of Malta?;Valletta", france, italy).joinToString("\r\n")
        assertEquals(identifiers(capitals), identifiers(sorted).filterKeys { "Malta" !in it })
    }

    @Test
    fun withoutIdentifiersFixingAWordLosesTheProgressAndTheComparisonSaysSo() {
        val fixed = readSpreadsheet(capitals.replace("Capital of Greece", "The capital of Greece"), "sheet.csv")
        val problems = compareWithPublished(fixed, readSpreadsheet(capitals, "sheet.csv").course!!)
        assertEquals(listOf("DISAPPEARED items"), problems.map { it.inOneLine() })
    }

    @Test
    fun aRowWithAProblemIsNotReportedAsGoneToo() {
        val broken = readSpreadsheet(capitals.replace("Athens", ""), "sheet.csv")
        assertEquals(listOf("ROW row 4"), broken.problems.map { it.inOneLine() })
        assertEquals(
            emptyList(),
            compareWithPublished(broken, readSpreadsheet(capitals, "sheet.csv").course!!).map { it.inOneLine() },
        )
    }

    /** The classic accident: the column of identifiers is sorted and the others are not. */
    @Test
    fun identifiersThatMovedToOtherQuestionsAreNoticed() {
        val questions = listOf("Largest ocean?;Pacific", "Author of Hamlet?;Shakespeare", "Symbol for gold?;Au")
        val sheet = { ids: String ->
            "id;question;answer\n" + ids.toList().zip(questions).joinToString("") { (id, row) -> "$id;$row\n" }
        }
        val problems = compareWithPublished(
            readSpreadsheet(sheet("bca"), "s.csv"),
            readSpreadsheet(sheet("abc"), "s.csv").course!!,
        )
        assertEquals(List(3) { "REUSED_ID row ${it + 2} question" }, problems.map { it.inOneLine() })
    }

    /** Questions of the same sheet share many words, so it is not enough to look at whether they have any in common. */
    @Test
    fun sortingOnlyTheIdentifiersOfTheExampleIsNoticed() {
        val example = readProjectFile("examples/spreadsheet/capitals.csv")
        val rows = readTable(example.removePrefix("\uFEFF"), ',').rows
        val titles = rows.indexOfFirst { "question" in it.cells }
        val column = rows[titles].cells.indexOf("id")
        val sorted = rows.drop(titles + 1).map { it.cells[column] }.sorted()
        val moved = rows.map { row ->
            val n = row.number - titles - 2
            val cells = if (n < 0) row.cells else row.cells.toMutableList().also { it[column] = sorted[n] }
            writeRow(cells.map { if (it == "2027-01-15") "2027-02-15" else it }, ',')
        }
        val published = readSpreadsheet(example, "capitals.csv").course!!
        val new = readSpreadsheet(moved.joinToString("\n"), "capitals.csv")
        assertEquals(emptyList(), validate(new))
        val problems = compareWithPublished(new, published)
        val stayed = published.items.zip(new.course!!.items).count { (before, after) -> before.id == after.id }
        assertEquals(List(published.items.size - stayed) { ProblemKind.REUSED_ID }, problems.map { it.kind })
        assertTrue(problems.size >= 4)
        assertContains(problems.first().message, "Was one of the columns sorted without the others?")
    }

    private fun compare(before: String, after: String): List<Problem> =
        compareWithPublished(readSpreadsheet(after, "s.csv"), readSpreadsheet(before, "s.csv").course!!)

    @Test
    fun sortingOnlyTheQuestionsIsNoticedToo() {
        val sheet = "id;question;answer\nfr;Capital of France?;Paris\nit;Capital of Italy?;Rome\nes;Capital of " +
            "Spain?;Madrid\n"
        val (france, italy, spain) = listOf("France", "Italy", "Spain")
        val moved = sheet.replace(france, "1").replace(italy, "2").replace(spain, "3")
            .replace("1", spain).replace("2", france).replace("3", italy)
        assertEquals(List(3) { "REUSED_ID row ${it + 2} question" }, compare(sheet, moved).map { it.inOneLine() })
    }

    private val withPages =
        "id,question,answer,extra page\nfr,Capital of France?,Paris,10\nit,Capital of Italy?,Rome,11\n" +
        "es,Capital of Spain?,Madrid,12\n"

    /** The same sheet with one of its columns turned upside down. */
    private fun reversed(sheet: String, column: Int): String {
        val rows = sheet.trim().lines().map { it.split(',').toMutableList() }
        val moved = rows.drop(1).map { it[column] }.reversed()
        rows.drop(1).forEachIndexed { n, row -> row[column] = moved[n] }
        return rows.joinToString("\n") { it.joinToString(",") }
    }

    @Test
    fun theOtherColumnsDoNotHideAQuestionThatMoved() {
        val expected = listOf("REUSED_ID row 2 question", "REUSED_ID row 4 question")
        assertEquals(expected, compare(withPages, reversed(withPages, column = 1)).map { it.inOneLine() })
        // The identifiers were sorted in the same version that adds a column.
        val withoutPages = withPages.lines().joinToString("\n") { it.substringBeforeLast(',', "") }
        assertEquals(expected, compare(withoutPages, reversed(withPages, column = 0)).map { it.inOneLine() })
    }

    @Test
    fun questionsThatAreAllRepeatedAreFollowedToo() {
        val sheet = "id,question,answer\nbank1,bank,banco\nbank2,bank,orilla\nbat1,bat,murciélago\nbat2,bat,bate\n"
        assertEquals(
            List(4) { "REUSED_ID row ${it + 2} question" },
            compare(sheet, reversed(sheet, 1)).map { it.inOneLine() },
        )
        // Correcting the question of a row is something else, although others ask the same.
        assertEquals(emptyList(), compare(sheet, sheet.replace("bank1,bank,", "bank1,bat,")))
        val reworded = sheet.replace("bank1,bank,", "bank1,shore,").replace("bat1,bat,", "bat1,bank,")
        assertEquals(emptyList(), compare(sheet, reworded))
        // The first row still asks the same, and only its answer is another one.
        val exchanged = sheet.replace("banco", "banco (dinero)").replace("bank2,bank,", "bank2,bat,")
            .replace("bat1,bat,", "bat1,bank,")
        assertEquals(
            listOf("REUSED_ID row 3 question", "REUSED_ID row 4 question"),
            compare(sheet, exchanged).map { it.inOneLine() },
        )
    }

    @Test
    fun aRowThatIsGoneIsNotAskedToTakeTheIdentifierOfAnother() {
        val sheet = "id,question,answer\nbank1,bank,banco\nbank2,bank,orilla\nbat,bat,bate\n"
        val (problem) = compare(sheet, sheet.replace("bank1,bank,banco\n", ""))
        assertContains(problem.message, "\"bank1\" is gone. If it is no longer asked, keep the row")
    }

    private fun movedAnswers(before: String, after: String): List<String> =
        findWarnings(readSpreadsheet(after, "s.csv"), readSpreadsheet(before, "s.csv").course!!)
            .filter { it.kind == WarningKind.MOVED_ANSWER }.map { it.inOneLine() }

    /** It cannot be a problem: whoever corrects two answers that were exchanged does the same. */
    @Test
    fun answersSortedOnTheirOwnAreAWarning() {
        val sheet = "question,answer\nCapital of France?,Paris\nCapital of Italy?,Rome\nCapital of Spain?,Madrid\n"
        for (column in listOf(0, 1)) {
            assertEquals(emptyList(), compare(sheet, reversed(sheet, column)))
            assertEquals(listOf("MOVED_ANSWER 2/3 row 2 row 4"), movedAnswers(sheet, reversed(sheet, column)))
        }
        assertEquals(listOf("MOVED_ANSWER 2/3 row 2 row 4"), movedAnswers(withPages, reversed(withPages, column = 2)))
        // Whole rows moved to another identifier, which is an error of its own.
        assertEquals(emptyList(), movedAnswers(withPages, reversed(withPages, column = 0)))
        assertEquals(emptyList(), movedAnswers(sheet, sheet))
        assertEquals(emptyList(), movedAnswers(sheet, sheet.replace("Paris", "Lutetia")))
        // The other row still has it, so it has not moved.
        assertEquals(emptyList(), movedAnswers(sheet, sheet.replace("Paris", "Rome")))
        for (type in listOf("short-answer", "self-assessed")) {
            val withOthers = "type:,$type\nquestion,answer,other answer\nFrance?,Paris,Paree\nSpain?,Madrid,Madriz\n"
            val moved = withOthers.replace("Paris", "1").replace("Madrid", "Paris").replace("1", "Madrid")
            assertEquals(listOf("MOVED_ANSWER 2/2 row 3 row 4"), movedAnswers(withOthers, moved))
            assertEquals(emptyList(), movedAnswers(withOthers, withOthers.replace("Paree", "Lutetia")))
        }
        // The first answers are the same, and what moved is a whole cell.
        val sameStart = "question,answer\nspeed?,km / h\nfuel?,km / l\n"
        assertEquals(listOf("MOVED_ANSWER 2/2 row 2 row 3"), movedAnswers(sameStart, reversed(sameStart, column = 1)))
        val yesAndNo = "question,answer\none?,yes\ntwo?,yes\nthree?,no\nfour?,no\n"
        assertEquals(emptyList(), movedAnswers(yesAndNo, reversed(yesAndNo, column = 1)))
    }

    /** What the app shows with the question may be in a column that only it understands. */
    @Test
    fun answersThatWereTheWrongWayRoundCanBeCorrected() {
        val sheet = { one: String, other: String ->
            "id;question;answer;extra flag\nx;Whose is it?;$one;x.png\ny;Whose is it?;$other;y.png\n"
        }
        assertEquals(emptyList(), compare(sheet("Italy", "France"), sheet("France", "Italy")))
    }

    @Test
    fun aQuestionThatIsStillThereWithAnotherIdentifierIsFound() {
        val sheet = "id;question;answer\nfr;Capital of France?;Paris\nit;Capital of Italy?;Rome\n"
        val (renamed) = compare(sheet, sheet.replace("fr;", "fr1;"))
        assertContains(renamed.message, "with the identifier \"fr1\". Give it back the one it had")
        val (removed) = compare(sheet, sheet.lines().filter { "France" !in it }.joinToString("\n"))
        assertContains(removed.message, "The item \"fr\" is gone. If it is no longer asked, keep the row")
        val derived = sheet.lines().joinToString("\n") { it.substringAfter(';') }
        assertContains(compare(derived, derived.replace("Capital of", "Main city of")).first().message, "restore them")
    }

    @Test
    fun aCopyWithIdentifiersCanBeReadEvenIfItsTitlesEndInAColon() {
        val sheet = "Question:,Answer:\nhouse,casa\n"
        val copy = readSpreadsheet(addIdentifiers(sheet, "s.csv")!!, "s.csv")
        assertEquals(readSpreadsheet(sheet, "s.csv").course, copy.course)
    }

    @Test
    fun renamingASectionOfASheetLosesNothing() {
        val sheet = { section: String -> "question;answer;section\none;1;$section\n" }
        assertEquals(
            emptyList(),
            compareWithPublished(
                readSpreadsheet(sheet("New"), "s.csv"),
                readSpreadsheet(sheet("Old"), "s.csv").course!!,
            ),
        )
    }

    @Test
    fun addingIdentifiersKeepsThoseThatTheRowsHadAndThenQuestionsCanBeFixed() {
        val completed = assertNotNull(addIdentifiers(capitals, "sheet.csv"))
        val expected = "\uFEFFname:;sheet\r\nid:;sheet\r\nquestion;answer;id\r\n" +
            "Capital of France?;Paris;capital-of-france\r\nCapital of Italy?;Rome;capital-of-italy\r\n" +
            "Capital of Greece?;Athens;capital-of-greece\r\n"
        assertEquals(expected, completed)
        assertEquals(identifiers(capitals), identifiers(completed))
        val fixed = completed.replace("Capital of Greece?", "What is the Greek capital?")
        assertEquals("capital-of-greece", identifiers(fixed)["What is the Greek capital?"])
        assertEquals(completed, addIdentifiers(completed, "sheet.csv"))
    }

    /**
     * The copy has another name, and the identifier of the course comes from the name of the file unless the sheet says
     * it.
     */
    @Test
    fun theCopyWithIdentifiersIsTheSameCourseEvenIfItsFileHasAnotherName() {
        val withSettings = listOf("version:;2027-01-15", "name:;Two words").map { "$it\nquestion;answer\none;1\n" }
        for (sheet in listOf(capitals, "one,1\n") + withSettings) {
            val original = readSpreadsheet(sheet, "My capitals.csv")
            val copy = readSpreadsheet(addIdentifiers(sheet, "My capitals.csv")!!, "another.csv")
            assertEquals(original.course, copy.course)
            assertEquals(emptyList(), compareWithPublished(copy, original.course!!))
        }
    }

    /** Without that line nobody would know what separates the columns, if it is not one of the usual signs. */
    @Test
    fun theCopyWithIdentifiersStillSaysItsSeparator() {
        val sheet = "sep=:\nCapital of Spain?:Madrid\nCapital of France?:Paris\n"
        val copy = assertNotNull(addIdentifiers(sheet, "sheet.csv"))
        assertTrue(copy.startsWith("\uFEFFsep=:\r\n"))
        assertEquals(readSpreadsheet(sheet, "sheet.csv").course, readSpreadsheet(copy, "sheet.csv").course)
    }

    @Test
    fun addingIdentifiersFillsInTheMissingOnes() {
        val completed = addIdentifiers(
            "name:;X;\nid;question;answer\nmine;one;\"a;b\"\n;bank;\"he said \"\"no\"\"\"\n",
            "sheet.csv",
        )
        val expected = "\uFEFFname:;X;\r\nid:;x\r\nid;question;answer\r\nmine;one;\"a;b\"\r\nbank;bank;\"he said " +
            "\"\"no\"\"\"\r\n"
        assertEquals(expected, completed)
    }

    @Test
    fun addingIdentifiersToASheetWithoutTitlesAddsTheTitlesToo() {
        val completed = addIdentifiers("one,1\n", "sheet.csv")
        assertEquals("\uFEFFname:,sheet\r\nid:,sheet\r\nquestion,answer,id\r\none,1,one\r\n", completed)
        assertEquals(identifiers("one,1\n"), identifiers(completed!!))
    }

    /**
     * A copy would hide the problem. Of two rows with the same question nobody knows which one was studied, and a stray
     * cell could become an identifier.
     */
    @Test
    fun aSheetWithAProblemGetsNoIdentifiers() {
        val sheets = listOf(
            "one;two;three\n",
            "question,answer\nbank,banque\nbank,rive\n",
            "question,answer\nred, green or blue?,Blue\n",
        )
        for (sheet in sheets) assertNull(addIdentifiers(sheet, "sheet.csv"), sheet)
    }

    /** Every letter of the table, written in one piece and in two, in lowercase and in capitals. */
    @Test
    fun aLetterGivesTheSameIdentifierHoweverItsAccentIsWritten() {
        val blocks =
            listOf('\u00C0'..'\u024F', '\u0370'..'\u03FF', '\u0400'..'\u052F', '\u1E00'..'\u1FFF')
        val composed = blocks.flatten().map { it.toString() }.filter { normalize(it, "NFD") != it }
        assertTrue(composed.size > 700)
        for (letter in composed) {
            val identifiers =
                listOf(letter, normalize(letter, "NFC"), normalize(letter, "NFD")).map { identifierFrom("x${it}x") }
            assertEquals(1, identifiers.toSet().size, "$letter gives $identifiers")
            val isOfItsOwn = letter.lowercase() in LETTERS_IN_TWO_PIECES.values.map { it.toString() }
            val withoutAccents = normalize(letter, "NFD").filter { it !in '\u0300'..'\u036F' }
            assertEquals(!isOfItsOwn, identifiers.first() == identifierFrom("x${withoutAccents}x"), letter)
        }
    }

    /** Among them are the signs with a stroke, and the spaces and brackets that some programs change for others. */
    @Test
    fun aSignGivesTheSameIdentifierHoweverItIsWritten() {
        val signs = ('\u2000'..'\u2BFF').map { it.toString() }.filter { normalize(it, "NFD") != it }
        assertTrue(CROSSED_SIGNS.values.all { it.toString() in signs })
        for (sign in signs) {
            val identifiers =
                listOf(sign, normalize(sign, "NFC"), normalize(sign, "NFD")).map { identifierFrom("a $it b") }
            assertEquals(1, identifiers.toSet().size, "$sign gives $identifiers")
        }
    }

    @Test
    fun theThreeEncodingsOfSpreadsheetProgramsAreRead() {
        val text = "What is 1 €?;Año, “yes”…\r\n"
        fun bytes(vararg values: Int) = ByteArray(values.size) { values[it].toByte() }
        val windows = text.map { mapOf('€' to 0x80, '“' to 0x93, '”' to 0x94, '…' to 0x85)[it] ?: it.code }.toIntArray()
        val littleEndian = intArrayOf(0xFF, 0xFE) + text.flatMap { listOf(it.code and 0xFF, it.code shr 8) }
        val bigEndian = intArrayOf(0xFE, 0xFF) + text.flatMap { listOf(it.code shr 8, it.code and 0xFF) }
        val utf8 = text.encodeToByteArray()
        val files =
            listOf(bytes(*windows), utf8, bytes(0xEF, 0xBB, 0xBF) + utf8, bytes(*littleEndian), bytes(*bigEndian))
        val decoded = files.map { decodeText(it)!! }
        assertEquals(List(5) { text }, decoded.map { it.text })
        assertEquals(listOf("Windows-1252", "UTF-8", "UTF-8", "UTF-16", "UTF-16"), decoded.map { it.encoding })
    }

    @Test
    fun whatIsNotATextIsNotDecoded() =
        assertNull(decodeText(byteArrayOf(0x50, 0x4B, 0x03, 0x04, 0x81.toByte(), 0x8D.toByte())))
}
