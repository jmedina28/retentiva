/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/. */

package retentiva.course

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlin.time.measureTimedValue

/**
 * Files made to take forever, by accident or on purpose. Each one takes a few seconds at most, and took minutes, or all
 * the memory, when the time grew with the square of the size.
 */
class HostileCourseTest {
    private fun <T> soon(limit: Duration = 30.seconds, test: () -> T): T {
        val (value, time) = measureTimedValue(test)
        assertTrue(time < limit, "It took $time")
        return value
    }

    @Test
    fun aVeryLongQuestionGivesAnIdentifier() {
        val identifier = soon { identifierFrom("word ".repeat(300_000)) }
        assertEquals("word-word-word-word-word-word-word-word-word-", identifier.dropLast(8))
    }

    @Test
    fun aLineOfDashesIsRead() {
        val dashes = "- ".repeat(1_000_000) + "-".repeat(1_000_000)
        assertEquals("what", soon { identifierFrom("What $dashes") })
    }

    @Test
    fun sectionsInsideSectionsAreRead() {
        val sections = List(40_000) { n -> Section("$n", "$n", parent = if (n == 0) null else "${n - 1}") }
        val items = sections.map { Item(it.id, section = it.id) }
        val exercises = items.map { Exercise(it.id, it.id, Task.SelfAssessed("a"), Level.RECALL, "A?") }
        val course = Course(1, "x", "X", sections = sections, items = items, exercises = exercises)
        assertEquals(emptyList(), soon { validate(course, forPublication = false) })
        val circle = listOf(sections.first().copy(parent = "39999")) + sections.drop(1)
        val problems = soon { validate(course.copy(sections = circle), forPublication = false) }
        assertEquals(40_000, problems.count { it.kind == ProblemKind.INSIDE_ITSELF })
    }

    @Test
    fun manyQuestionsWithTheSamePromptAreCompared() {
        fun sheet(more: String) = List(20_000) { "$it,Translate,answer $it$more" }
            .joinToString("\n", prefix = "id,question,answer\n")
        val published = readSpreadsheet(sheet(""), "s.csv").course!!
        val new = readSpreadsheet(sheet(" more"), "s.csv")
        assertEquals(emptyList(), soon { compareWithPublished(new, published) })
        assertEquals(emptyList(), soon { findWarnings(new, published) }.filter { it.kind == WarningKind.MOVED_ANSWER })
    }

    @Test
    fun manyCitationsOfManyPassagesAreLookedUp() {
        val passages = List(20_000) { Passage("$it", "Passage number $it") }
        val changes = passages.map {
            val before = listOf(EarlierText(it.id, "Old ${it.id}"))
            Change(it.id, ChangeKind.CORRECTION, "2027-01-01", "r", "2027", before)
        }
        val citations = passages.map { Citation("r", it.id, "Old ${it.id}", version = "2026") }
        val exercise = Exercise("a-1", "a", Task.SelfAssessed(), Level.RECALL, "A?", citations = citations)
        val readings = listOf(Reading("r", "R", version = "2027", passages = passages))
        val course = Course(
            1,
            "x",
            "X",
            readings = readings,
            items = listOf(Item("a")),
            exercises = listOf(exercise),
            changes = changes,
        )
        assertEquals(emptyList(), soon { validate(course, forPublication = false) })
    }

    /*
     * The tables of Kotlin for JavaScript put all these names in the same place: `Aa` and `BB` have the same hash code,
     * and so do the names made of them. Java compares them, unless each is a key of several parts that it cannot.
     */
    private fun chosen(n: Int, one: String = "Aa", other: String = "BB", parts: Int = 15) =
        n.toString(2).padStart(parts, '0').replace("0", one).replace("1", other)

    /** The same in small letters, for what is compared without capitals. */
    private fun chosenWord(n: Int) = chosen(n, "ая", "ба")

    /** With a long start in common, so that telling two apart takes longer, and fewer are needed. */
    private fun longChosen(n: Int, start: Int) = "x".repeat(start) + chosen(n)

    private fun exercise(id: String, item: String = id) =
        Exercise(id, item, Task.SelfAssessed("a"), Level.RECALL, "A?")

    private fun courseOf(names: List<String>) =
        Course(1, "x", "X", items = names.map { Item(it) }, exercises = names.map { exercise(it) })

    private fun read(course: Course) = readCourse(writeCourse(course))

    @Test
    fun itemsAndExercisesWithChosenIdentifiersAreRead() {
        val course = read(courseOf(List(6_000) { chosen(it) }))
        assertEquals(emptyList(), soon(5.seconds) { validate(course, forPublication = false) })
        val warnings = soon(5.seconds) { findWarnings(course) }
        assertEquals(6_000, warnings.single { it.kind == WarningKind.SINGLE_EXERCISE }.count)
    }

    @Test
    fun sectionsWithChosenIdentifiersAreRead() {
        val names = List(5_000) { chosen(it) }
        val sections = names.mapIndexed { n, name -> Section(name, "s", parent = names.getOrNull(n - 1)) }
        val course = courseOf(names).copy(sections = sections, items = names.map { Item(it, section = it) })
        assertEquals(emptyList(), soon { validate(course, forPublication = false) })
    }

    @Test
    fun aCircleOfSectionsWithChosenIdentifiersIsFound() {
        val names = List(8_000) { chosen(it) }
        val sections = names.mapIndexed { n, name -> Section(name, "s", parent = names[(n + 1) % names.size]) }
        val course = courseOf(listOf("a")).copy(sections = sections)
        val problems = soon { validate(course, forPublication = false) }
        assertEquals(8_000, problems.count { it.kind == ProblemKind.INSIDE_ITSELF })
    }

    @Test
    fun citationsOfPassagesWithChosenIdentifiersAreLookedUp() {
        val names = List(5_000) { longChosen(it, 1_000) }
        val changes = names.map {
            Change(it, ChangeKind.CORRECTION, "2027-01-01", "r", "2027", listOf(EarlierText(it, "Old")))
        }
        val citations = names.map { Citation("r", it, "Old", version = "2026") }
        val passages = names.map { Passage(it, "Passage") }
        val course = courseOf(listOf("a")).copy(
            readings = listOf(Reading("r", "R", version = "2027", passages = passages)),
            exercises = listOf(exercise("a").copy(task = Task.SelfAssessed(), citations = citations)),
            changes = changes,
        )
        assertEquals(emptyList(), soon(5.seconds) { validate(course, forPublication = false) })
    }

    @Test
    fun readingsWithChosenIdentifiersAreLookedUp() {
        val names = List(6_000) { chosen(it) }
        val readings = names.map { Reading(it, "R", passages = listOf(Passage("p", "t"))) }
        val items = names.map { Item(it, reading = it, passages = listOf("p")) }
        val course = courseOf(names).copy(readings = readings, items = items)
        assertEquals(emptyList(), soon { validate(course, forPublication = false) })
    }

    @Test
    fun repeatedIdentifiersChosenToCollideAreFound() {
        val names = List(5_000) { chosen(it) }
        val course = read(courseOf(names + names))
        val problems = soon { validate(course, forPublication = false) }
        assertEquals(10_000, problems.count { it.kind == ProblemKind.REPEATED_ID })
    }

    @Test
    fun wrongElementsWithChosenIdentifiersAreNotReportedAsMissing() {
        val names = List(8_000) { chosen(it) }
        val wrong = names.joinToString { """{"id": "$it", "priority": 9}""" }
        val course = read(courseOf(names)).understood
        val text = writeCourse(course.copy(items = emptyList())).replace("\"items\": []", "\"items\": [$wrong]")
        val problems = soon { validate(readCourse(text), forPublication = false) }
        assertEquals(List(8_000) { ProblemKind.WRONG_VALUE }, problems.map { it.kind })
    }

    @Test
    fun exercisesOfMissingItemsWithChosenIdentifiersAreFound() {
        val names = List(10_000) { chosen(it) }
        val course = read(courseOf(listOf("a")).copy(exercises = names.map { exercise(it) }))
        val problems = soon(5.seconds) { validate(course, forPublication = false) }
        assertEquals(10_000, problems.count { it.kind == ProblemKind.DOES_NOT_EXIST })
    }

    @Test
    fun optionsChosenToCollideAreCompared() {
        val task = Task.Choice(List(30_000) { Option(chosen(it)) }, correct = 0)
        val course = courseOf(listOf("a")).copy(exercises = listOf(exercise("a").copy(task = task)))
        assertEquals(emptyList(), soon { validate(course, forPublication = false) })
    }

    @Test
    fun aFolderWithFileNamesChosenToCollideIsReadAndWritten() {
        val main = """{"format": 1, "id": "x", "name": "X"}"""
        val exercises = """[{"id": "e", "item": "0", "type": "self-assessed", "level": "recall",
            "prompt": "A?", "answer": "a"}]"""
        val parts = List(32_000) { "items/${chosen(it)}.json" to """[{"id": "$it"}]""" }
        val files = (parts + ("course.json" to main) + ("exercises/a.json" to exercises))
            .associateByText({ it.first }) { it.second }
        assertEquals(files.size, soon { readCourseFolder(files).write() }.size)
    }

    @Test
    fun aNewVersionWithChosenIdentifiersIsCompared() {
        val names = List(4_000) { longChosen(it, 200) }
        fun version(date: String, text: String) = courseOf(names).copy(
            version = date,
            readings = listOf(Reading("r", "R", passages = names.map { Passage(it, text) })),
        )
        val changes = names.map {
            Change(it, ChangeKind.CORRECTION, "2027-01-01", "r", passages = listOf(EarlierText(it, "Old")))
        }
        val published = version("2026-01-01", "Old")
        val new = read(version("2027-01-01", "New").copy(changes = changes))
        assertEquals(emptyList(), soon(5.seconds) { compareWithPublished(new, published) })
    }

    @Test
    fun rowsWhoseTextsAreChosenToCollideAreCompared() {
        fun sheet(shift: Int) =
            List(5_000) { "${chosen(it)},${chosenWord(it)},${chosenWord((it + shift) % 5_000)}" }
                .joinToString("\n", prefix = "id,question,answer\n")
        val published = readSpreadsheet(sheet(0), "s.csv").course!!
        val new = readSpreadsheet(sheet(1), "s.csv")
        soon(5.seconds) { compareWithPublished(new, published) }
        val moved = soon(5.seconds) { findWarnings(new, published) }.single { it.kind == WarningKind.MOVED_ANSWER }
        assertEquals(5_000, moved.count)
    }

    @Test
    fun tagsAndSectionsOfASheetChosenToCollideAreRead() {
        val tags = List(20_000) { chosen(it) }.joinToString()
        val rows = List(5_000) { "$it,q$it,a,${chosen(it)}," }.joinToString("\n")
        val sheet = "id,question,answer,section,tags\n$rows\nb,q,a,,\"$tags\""
        val course = soon(5.seconds) { readSpreadsheet(sheet, "s.csv") }.course!!
        assertEquals(5_000, course.sections!!.size)
        assertEquals(20_000, course.items.last().tags!!.size)
    }

    @Test
    fun wordsChosenToCollideAreSearchedInWhatIsShown() {
        val names = List(600) { "$it" }
        val course = courseOf(names).copy(
            readings = listOf(Reading("r", "R", passages = listOf(Passage("p", "t")))),
            items = names.map { Item(it, reading = "r") },
            exercises = names.mapIndexed { n, name ->
                val words = List(40) { chosenWord(n * 40 + it) }.joinToString(" ")
                exercise(name).copy(prompt = words, task = Task.SelfAssessed(words))
            },
        )
        val read = read(course)
        val warnings = soon(5.seconds) { findWarnings(read) }
        assertEquals(emptyList(), warnings.filter { it.kind == WarningKind.VISIBLE_ELSEWHERE })
    }

    /** As many objects as wanted, each with all the fields that one can have. */
    private fun objectsOf(count: Int, value: String, join: (String) -> String): String {
        val fields = List(1_000) { "\"${chosen(it, parts = 10)}\": $value" }.joinToString(prefix = "{", postfix = "}")
        return List(count) { join(fields) }.joinToString(prefix = "[", postfix = "]")
    }

    @Test
    fun objectsWithManyChosenNamesAreRead() {
        val start = writeCourse(courseOf(listOf("a"))).trimEnd().removeSuffix("}") + ","
        val extra = objectsOf(400, "0") { it }
        assertEquals(emptyList(), soon { readCourse("$start\"extra\": $extra}") }.problems)
        val phases = objectsOf(200, "{}") { """{"name": "p", "weeksBefore": 1, "overrides": $it}""" }
        assertEquals(emptyList(), soon { readCourse("$start\"studyPlan\": {\"phases\": $phases}}") }.problems)
    }
}
