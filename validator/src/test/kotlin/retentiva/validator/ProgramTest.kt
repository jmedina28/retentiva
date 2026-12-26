/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/. */

package retentiva.validator

import java.io.ByteArrayOutputStream
import java.io.File
import java.io.PrintStream
import java.io.RandomAccessFile
import java.nio.charset.Charset
import kotlin.io.path.createTempDirectory
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ProgramTest {
    private val root = File(System.getProperty("root"))
    private val constitution = File(root, "examples/us-constitution/course.json")
    private val capitals = File(root, "examples/spreadsheet/capitals.csv")
    private val folder = createTempDirectory("validate").toFile()

    @AfterTest
    fun cleanUp() {
        folder.deleteRecursively()
    }

    private class Outcome(val exitCode: Int, val output: String, val errors: String)

    private fun validate(vararg arguments: String, input: String = ""): Outcome {
        val (output, errors) = List(2) { ByteArrayOutputStream() }
        val exitCode = run(
            arguments.toList(),
            input.byteInputStream(),
            PrintStream(output, true, "UTF-8"),
            PrintStream(errors, true, "UTF-8"),
        )
        return Outcome(exitCode, output.toString("UTF-8"), errors.toString("UTF-8"))
    }

    private fun file(name: String, text: String, encoding: String = "UTF-8") =
        File(folder, name).apply { parentFile.mkdirs(); writeText(text, Charset.forName(encoding)) }.path

    @Test
    fun theExamplesAreCorrectAndItEndsWithZero() {
        for (example in listOf(constitution, File(root, "examples/french"), capitals)) {
            val outcome = validate(example.path)
            assertEquals(CORRECT, outcome.exitCode, outcome.output)
            assertContains(outcome.output, "The course is correct.")
        }
        assertContains(
            validate(constitution.path).output,
            "It has 2 readings, 5 items, 5 exercises of 5 types, 5 citations.",
        )
    }

    @Test
    fun withProblemsItEndsWithOneAndSaysWhereAllOfThemAre() {
        val broken = constitution.readText()
            .replace("\"level\": \"recognize\"", "\"level\": \"easy\"")
            .replace("\"priority\": 1", "\"priority\": 9")
        val outcome = validate(file("broken.json", broken))
        assertEquals(WITH_PROBLEMS, outcome.exitCode)
        assertContains(outcome.output, "There are 2 problems.")
        assertContains(
            outcome.output,
            Regex(
                "broken\\.json\\R {2}line \\d+ · item a1\\.s1\\.text · priority\\R {4}It is 9, but it must be a " +
                    "whole number from 1 to 3\\.",
            ),
        )
        assertContains(outcome.output, "· exercise a1.s1.vesting-1 · level")
    }

    @Test
    fun itReadsACourseOrASpreadsheetFromTheStandardInput() {
        assertEquals(CORRECT, validate("-", input = constitution.readText()).exitCode)
        assertContains(
            validate("-", "--personal", input = "question;answer\none;1\n").output,
            "It has 1 item, 1 exercise.",
        )
    }

    /** A count can be shared without sharing the course: not a word of it comes out, however it is broken. */
    @Test
    fun countingShowsNothingThatTheCourseSays() {
        val word = "SARSAPARILLA"
        val text = File(root, "course/src/commonTest/cases/complete.json").readText()
        val quoted = Regex("\"[^\"]+\"").findAll(text).map { it.range }.toList()
        val broken = quoted.indices.step(5).map { n -> text.replaceRange(quoted[n], "\"$word$n\"") } +
            listOf(
                text.replace("\"id\"", "\"$word\""),
                text.replaceFirst("{", "{ $word"),
                "$word;$word\n;$word\n",
                "$word:;$word\nquestion;$word\n",
            )
        for (one in broken) {
            val outcome = validate("-", "--count", "--all", input = one)
            assertFalse(word in outcome.output + outcome.errors, outcome.output + outcome.errors)
        }
        val withoutLevel = text.replaceFirst("\"level\": \"recognize\"", "\"level\": \"$word\"")
        val wrongLevel = validate("-", "--count", "--no-warnings", input = withoutLevel).output
        assertEquals(
            "There is 1 problem.\n  1: a field has a wrong value, in an exercise (level)\n",
            wrongLevel.replace("\r\n", "\n"),
        )
    }

    @Test
    fun whatIsWrittenCanBeReadAgainAndIsTheSame() {
        val outcome = validate(constitution.path, "--write", "-")
        assertEquals(constitution.readText(), outcome.output)
        assertContains(outcome.errors, "The course is correct.")
    }

    @Test
    fun aSpreadsheetCanBeSavedAsACourse() {
        val target = File(folder, "capitals.json")
        assertEquals(CORRECT, validate(capitals.path, "--write", target.path).exitCode)
        assertEquals(CORRECT, validate(target.path).exitCode)
        assertContains(target.readText(), "\"What is the capital of the Netherlands?\"")
    }

    @Test
    fun itNeverOverwritesAnything() {
        val sheet = file("sheet.csv", "one;1\n")
        val outcome = validate(sheet, "--personal", "--add-ids", sheet)
        assertEquals(NOT_READ, outcome.exitCode)
        assertContains(outcome.errors, "nothing is ever overwritten")
        assertEquals("one;1\n", File(sheet).readText())
    }

    @Test
    fun itAddsIdentifiersToACopyOfTheSpreadsheet() {
        val target = File(folder, "new.csv")
        assertEquals(
            CORRECT,
            validate(file("sheet.csv", "Año?;1902\n", "windows-1252"), "--personal", "--add-ids", target.path).exitCode,
        )
        assertEquals("\uFEFFname:;sheet\r\nid:;sheet\r\nquestion;answer;id\r\nAño?;1902;ano\r\n", target.readText())
        assertEquals(
            CORRECT,
            validate(target.path, "--personal", "--published", File(folder, "sheet.csv").path).exitCode,
        )
        val toOutput = validate(File(folder, "sheet.csv").path, "--personal", "--add-ids", "-")
        assertEquals(target.readText(), toOutput.output)
        assertContains(toOutput.errors, "The course is correct.")
    }

    /**
     * In many countries spreadsheet programs separate the cells with semicolons, save in Windows-1252 and pad the short
     * rows.
     */
    @Test
    fun aSpreadsheetSavedInWindows1252IsReadAndItSaysSo() {
        val sheet = "name:;Capitales de España;\r\nquestion;answer;explanation\r\n" +
            "¿Capital de España?;Madrid;\"Está en el centro;\nes la mayor.\"\r\n¿Y de Galicia?;Santiago;\r\n"
        val outcome = validate(file("capitales.csv", sheet, "windows-1252"), "--personal")
        assertContains(outcome.output, "It was saved as Windows-1252.")
        assertContains(outcome.output, "The course is correct.")
        val written = validate(File(folder, "capitales.csv").path, "--personal", "--write", "-").output
        assertContains(written, "\"Está en el centro;\\nes la mayor.\"")
        assertContains(written, "\"Capitales de España\"")
    }

    @Test
    fun aCourseSpreadOverAFolder() {
        file("c/course.json", """{ "format": 1, "id": "x", "name": "X" }""")
        val media = """[{ "file": "yes.mp3" }, { "file": "maps/no.mp3" }]"""
        file("c/items/a.json", """[{ "id": "a", "introduction": { "text": "a", "media": $media } }]""")
        file(
            "c/exercises/a.json",
            """[{ "id": "a-1", "item": "a", "type": "self-assessed", "level": "recall", "prompt": "A?" }]""",
        )
        file("c/media/yes.mp3", "")
        file("c/README.txt", "This is not part of the course")
        file("c/.git/config.json", "nor is this")
        val outcome = validate(File(folder, "c").path, "--personal")
        assertEquals(WITH_PROBLEMS, outcome.exitCode)
        assertContains(outcome.output, "There are 2 problems.")
        assertContains(outcome.output, Regex("exercises/a\\.json\\R {2}line 1 · exercise a-1 · answer"))
        assertContains(outcome.output, "There is no file \"media/maps/no.mp3\".")
    }

    @Test
    fun aFileThatCannotBeReadDoesNotHideTheOthers() {
        file("c/course.json", """{ "format": 1, "id": "x", "name": "X" }""")
        file("c/items/a.json", """[{ "id": "año" }]""", "windows-1252")
        file(
            "c/exercises/a.json",
            """[{ "id": "a-1", "item": "a", "type": "self-assessed", "level": "recall", "prompt": "A?" }]""",
        )
        File(folder, "c/images").mkdirs()
        File(folder, "c/images/map.png").writeBytes(byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x81.toByte()))
        val outcome = validate(File(folder, "c").path, "--personal")
        assertEquals(WITH_PROBLEMS, outcome.exitCode)
        assertContains(outcome.output, "There are 2 problems.")
        val label = Regex("items/a\\.json\\R {2}the whole file\\R {4}It is saved as Windows-1252, and it must be UTF-8")
        assertContains(outcome.output, label)
        assertContains(outcome.output, "exercise a-1 · answer")
    }

    /** Runs [test] while the system does not let the file be read, as when another program has it open. */
    private fun whileLocked(file: File, test: () -> Unit) {
        if (!System.getProperty("os.name").startsWith("Windows")) {
            // Whoever is the administrator can read everything, and then there is nothing to test.
            if (file.setReadable(false) && !file.canRead()) test()
            return
        }
        RandomAccessFile(file, "rw").use { open ->
            open.channel.lock().use { test() }
        }
    }

    @Test
    fun aFileThatTheSystemDoesNotLetReadIsNotABugInTheProgram() {
        val sheet = File(file("sheet.csv", "one,1\n"))
        whileLocked(sheet) {
            val outcome = validate(sheet.path)
            assertEquals(NOT_READ, outcome.exitCode)
            assertContains(outcome.errors, "It cannot be read. Is it open in another program?")
            assertFalse("bug" in outcome.errors)
        }
        file("c/course.json", """{ "format": 1, "id": "x", "name": "X", "exercises": [] }""")
        whileLocked(File(file("c/items/a.json", "[]"))) {
            val outcome = validate(File(folder, "c").path, "--personal")
            assertEquals(WITH_PROBLEMS, outcome.exitCode)
            assertContains(outcome.output, Regex("items/a\\.json\\R {2}the whole file\\R {4}It cannot be read\\."))
        }
    }

    @Test
    fun whatIsNotPartOfTheCourseIsIgnoredAndAMisplacedJsonIsNot() {
        file("c/course.json", """{ "format": 1, "id": "x", "name": "X", "items": [{ "id": "a" }] }""")
        file("c/drafts/ideas.txt", "Ideas")
        file("c/docs/x.pdf", "%PDF")
        file("c/exercise/a.json", "año", "windows-1252")
        val outcome = validate(File(folder, "c").path, "--personal")
        assertContains(outcome.output, "There is 1 problem.")
        assertContains(
            outcome.output,
            Regex("exercise/a\\.json\\R {2}the whole file\\R {4}This JSON file is out of place"),
        )
    }

    @Test
    fun aCourseThatLacksWhatPublishingNeedsMayBePersonal() {
        val sheet = file("sheet.csv", "id:,s\nid,question,answer\none,one,1\n")
        assertContains(validate(sheet).output, "If you are not going to publish this course, use --personal.")
        assertFalse("--personal" in validate(sheet, "--personal").output)
    }

    @Test
    fun theFolderInWhichOneIsCanBeChecked() {
        val here = File(root, "examples/french/items")
        assertContains(validate(File(here, "..").path).output, "The course is correct.")
        assertContains(validate(File(here, "../.").path).output, "It has 2 sections, 6 items")
    }

    @Test
    fun theImagesOfACourseInASingleFileAreLookedForOnlyIfThereIsAFolderForThem() {
        val course = """{
            "format": 1, "id": "x", "name": "X",
            "items": [{ "id": "a", "introduction": { "text": "a", "media": [{ "file": "a.mp3" }] } }],
            "exercises": [
                { "id": "a-1", "item": "a", "type": "self-assessed", "level": "recall", "prompt": "A?", "answer": "a" }
            ]
        }"""
        assertEquals(CORRECT, validate(file("alone/a.json", course), "--personal").exitCode)
        file("alone/media/b.mp3", "")
        assertEquals(WITH_PROBLEMS, validate(file("alone/a.json", course), "--personal").exitCode)
    }

    @Test
    fun aSpreadsheetThatStartsWithABracketIsStillASpreadsheet() {
        assertEquals(
            CORRECT,
            validate(file("s.csv", "[Formal] Hello?,Bonjour\nBye?,Au revoir\n"), "--personal").exitCode,
        )
    }

    /** They could move the cursor or change the colors of the terminal. */
    @Test
    fun controlCharactersOfTheCourseDoNotReachTheConsole() {
        val outcome = validate(
            "-",
            input = constitution.readText().replace("\"id\": \"a1.s2.age\"", "\"id\": \"\\u001b[31mred\""),
        )
        assertEquals(WITH_PROBLEMS, outcome.exitCode)
        assertContains(outcome.output, "?[31mred")
        assertFalse('\u001b' in outcome.output)
    }

    @Test
    fun aMessageThatIsAQuestionDoesNotEndInAPeriod() {
        val outcome = validate("-", input = constitution.readText().replaceFirst("\"level\"", "\"levle\""))
        assertContains(outcome.output, Regex("Did you mean \"level\"\\?\\R"))
    }

    @Test
    fun itComparesWithThePublishedVersion() {
        val text = constitution.readText()
            .replace("2027-01-15", "2027-02-01")
            .replace("shall chuse their Speaker", "shall choose their Speaker")
        val new = file("new.json", text)
        val outcome = validate(new, "--published", constitution.path)
        assertEquals(WITH_PROBLEMS, outcome.exitCode)
        assertContains(outcome.output, "The text is different, and \"changes\" does not say so.")
        assertEquals(CORRECT, validate(constitution.path, "--published", constitution.path).exitCode)
    }

    @Test
    fun ifItCannotEvenStartItEndsWithTwoAndSaysWhatToDo() {
        val cases = mapOf(
            listOf("missing.json") to "\"missing.json\" does not exist",
            listOf(file("sheet.xlsx", "PK")) to "Save As",
            listOf(file("old.json", "{ \"name\": \"Año\" }", "windows-1252")) to "must be UTF-8",
            listOf(File(folder, "empty").apply { mkdirs() }.path) to "\"course.json\" is missing",
            listOf(constitution.path, "--fast") to "Unknown option \"--fast\"",
            listOf(constitution.path, "--published") to "\"--published\" needs a file name after it",
            listOf(constitution.path, "other.json") to "Only one course",
            listOf("--count") to "Which course?",
            listOf(constitution.path, "--write", File(folder, "missing/x.json").path) to "Does its folder exist?",
            listOf(file("twice.csv", "one,1\none,2\n"), "--add-ids", File(folder, "ids.csv").path) to
                "before adding identifiers",
            listOf("-", "--add-ids", File(folder, "ids.csv").path) to "needs the name of the file",
            listOf(constitution.path, "--add-ids", "x.csv") to "Only a spreadsheet",
            listOf(constitution.path, "--published", file("broken.json", "{")) to "Check it on its own",
        )
        for ((arguments, says) in cases) {
            val outcome = validate(*arguments.toTypedArray(), input = "one,1\n")
            assertEquals(NOT_READ, outcome.exitCode, "$arguments")
            assertContains(outcome.errors, says)
        }
    }

    @Test
    fun theHelpListsEveryOption() {
        val help = validate("--help")
        assertEquals(CORRECT, help.exitCode)
        val options = "--personal --published --no-warnings --all --count --write --add-ids --help".split(' ')
        for (option in options) assertContains(help.output, option)
        assertEquals(NOT_READ, validate().exitCode)
    }

    @Test
    fun warningsAreNotProblemsAndCanBeSilenced() {
        val output = validate(constitution.path).output
        assertContains(output, "Items with a single exercise: 5 of 5.")
        assertContains(output, "docs/evidence.md#asking-for-the-same-item-in-several-ways")
        assertFalse("Warnings" in validate(constitution.path, "--no-warnings").output)
        assertContains(output, "They are more than half, so they are not listed. Use --all to see them.")
        val all = validate(constitution.path, "--all").output
        assertEquals(5, Regex(" {4}- line \\d+ · item a1").findAll(all).count())
        assertFalse("--all" in all)
        assertContains(
            validate(File(root, "examples/french").path).output,
            Regex("- items/food\\.json, line \\d+ · item le-poison"),
        )
    }

    @Test
    fun aSheetThatDoesNotSayWhichCourseItIsGetsAWarningThatIsASentence() {
        val output = validate(file("s.csv", "one,1\n"), "--personal").output
        assertContains(
            output,
            Regex(" {2}This spreadsheet does not set an identifier for the course\\.\\R {4}It is taken from"),
        )
        assertContains(output, "Rows without an identifier: 1 of 1.")
    }

    @Test
    fun itPointsAtEveryAnswerThatSeemsToHaveMoved() {
        val old = file("old.csv", "id:,s\nquestion,answer\none?,1\ntwo?,2\n")
        val outcome = validate(
            file("new.csv", "id:,s\nquestion,answer\none?,2\ntwo?,1\n"),
            "--personal",
            "--published",
            old,
        )
        assertEquals(CORRECT, outcome.exitCode)
        assertContains(outcome.output, "Rows whose answer used to be that of another row: 2 of 2.")
        assertContains(outcome.output, Regex(" {4}- row 3\\R {4}- row 4"))
    }

    @Test
    fun aStreamGoesToAConsoleOnlyIfTheSystemShowsIt() {
        fun check(expected: Boolean, encoding: String?, ofOutput: String?, native: String?, isTerminal: Boolean) =
            assertEquals(
                expected,
                goesToConsole(encoding, ofOutput, native, isTerminal),
                "$encoding, output $ofOutput, native $native, terminal $isTerminal",
            )
        // A console with an encoding of its own, even if Java does not see it because the input is redirected.
        check(true, "cp850", "cp850", "Cp1252", false)
        check(true, "cp437", "cp437", "Cp1252", true)
        // The errors on the screen and the output in a file.
        check(true, "cp850", "Cp1252", "Cp1252", false)
        // The errors in a file and the output on the screen.
        check(false, "Cp1252", "cp850", "Cp1252", true)
        check(false, "Cp1252", "cp850", "Cp1252", false)
        // The same encoding, so only Java can tell.
        check(true, "UTF-8", "UTF-8", "UTF-8", true)
        check(false, "UTF-8", "UTF-8", "UTF-8", false)
        // Something is missing, so only Java can tell.
        for (isTerminal in listOf(true, false)) {
            check(isTerminal, null, "cp850", "Cp1252", isTerminal)
            check(isTerminal, "cp850", "cp850", null, isTerminal)
            check(isTerminal, null, null, null, isTerminal)
        }
        check(true, "Cp1252", null, "Cp1252", true)
        check(false, "Cp1252", null, "Cp1252", false)
    }

    /** The tests above give the program streams in UTF-8, so only another process shows what it does on its own. */
    @Test
    fun whatIsSentToAFileIsInUtf8() {
        val id = "日本-ñ-€"
        val renamed = constitution.readText().replace("a1.s1.text", id)
        val good = file("good.json", renamed)
        val broken = file("broken.json", renamed.replace("\"priority\": 1", "\"priority\": 9"))
        val runs = listOf(listOf(broken), listOf(good, "--write", "-"), listOf(File(folder, "missing.json").path))
        for (arguments in runs) {
            val expected = validate(*arguments.toTypedArray())
            assertContains(expected.output + expected.errors, if (arguments[0].endsWith("missing.json")) "missing" else id)
            val output = File(folder, "output.txt")
            val errors = File(folder, "errors.txt")
            val java = File(System.getProperty("java.home"), "bin/java").path
            val program = listOf(java, "-cp", System.getProperty("java.class.path"), "retentiva.validator.MainKt")
            val builder = ProcessBuilder(program + arguments).redirectOutput(output).redirectError(errors)
            // So that a system in UTF-8 cannot hide a mistake. Windows ignores it and has an encoding of its own.
            builder.environment()["LC_ALL"] = "C"
            val process = builder.start()
            assertEquals(expected.exitCode, process.waitFor())
            assertContentEquals(expected.output.encodeToByteArray(), output.readBytes(), output.readText())
            assertContentEquals(expected.errors.encodeToByteArray(), errors.readBytes(), errors.readText())
        }
    }

    /** Old code pages lack some characters, and those come out as question marks. */
    @Test
    fun whatTheProgramSaysCanBeSeenInAWindowsConsole() {
        val outcomes = listOf(
            validate("--help"),
            validate(constitution.path),
            validate(capitals.path),
            validate(file("broken.json", constitution.readText().replace("\"id\"", "\"ide\""))),
        )
        for (page in listOf("IBM437", "IBM850", "windows-1252")) {
            val console = Charset.forName(page).newEncoder()
            // The section sign belongs to the course, not to the program.
            for (outcome in outcomes) {
                assertTrue(
                    console.canEncode(outcome.output),
                    "$page: " + outcome.output.filterNot { console.canEncode(it) },
                )
            }
        }
    }
}
