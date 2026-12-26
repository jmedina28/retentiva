/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/. */

package retentiva.course

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import retentiva.example.check
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** A document that nobody checks ends up being wrong. */
class DocumentationTest {
    /** The blocks of code of a document that are in a language. */
    private fun blocks(document: String, language: String): List<String> {
        val blocks = mutableListOf<String>()
        var block: StringBuilder? = null
        for (line in readProjectFile(document).lines()) {
            when {
                block == null -> if (line == "```$language") block = StringBuilder()
                line == "```" -> { blocks += block.toString(); block = null }
                else -> block.append(line).append('\n')
            }
        }
        return blocks
    }

    private fun problemsOf(course: JsonElement) =
        validate(readCourse(course.toString())).map { "${it.inOneLine()}: ${it.message}" }

    private val examples = blocks("docs/course-format.md", "json").map { Json.parseToJsonElement(it) as JsonObject }

    @Test
    fun theCompleteCoursesOfTheFormatAreCorrect() {
        val courses = examples.filter { "format" in it }
        assertEquals(2, courses.size)
        for (course in courses) assertEquals(emptyList(), problemsOf(course))
    }

    private val JsonElement.id: String get() = (this as JsonObject).text("id")

    /** The fragments are put together in one course, with whatever they mention and the document does not show. */
    @Test
    fun theFragmentsOfTheFormatAreCorrect() {
        val fragments = examples.filter { "format" !in it }
        val sample = examples.first { "readings" in it && "format" in it }
        fun all(list: String) = (listOf(sample) + fragments).flatMap { it[list] as? JsonArray ?: emptyList() }
        val exercises = (all("exercises") + fragments.filter { "type" in it }).distinctBy { it.id }
        assertTrue(exercises.size > 10, "Only ${exercises.size} exercises were found")
        val exams = fragments.filter { "from" in it && "name" in it }
        val plan = fragments.first { "activities" in it }
        val partsOfExams = exams.flatMap { it.getValue("from") as JsonArray }.map { (it as JsonObject).text("section") }
        val activities = plan.getValue("activities") as JsonArray
        val partsOfThePlan = activities.flatMap { (it as JsonObject)["from"] as? JsonArray ?: emptyList() }
        val mentionedSections = (partsOfExams + partsOfThePlan.map { it.asText!! }).map { named(it, "name") }
        val mentionedItems = exercises.map { named((it as JsonObject).text("item")) }
        // One of the examples belongs to a course that does not require citations, as the document says, and another
        // one needs a grader.
        val rules = mapOf("citations" to JsonPrimitive("optional"), "grader" to JsonPrimitive("fr"))
        // A mock exam asks for more questions than a document shows, so its sections also have generated ones.
        val generated = partsOfExams.map { section ->
            val id = JsonPrimitive("exam.$section")
            val item = mapOf("id" to id, "section" to JsonPrimitive(section))
            val exercise = mapOf(
                "id" to id,
                "item" to id,
                "type" to JsonPrimitive("generated"),
                "level" to JsonPrimitive("recall"),
                "prompt" to id,
                "generator" to id,
                "parameters" to JsonObject(emptyMap()),
            )
            JsonObject(item) to JsonObject(exercise)
        }
        val fields = mapOf(
            "version" to JsonPrimitive("2027-03-01"),
            "rules" to JsonObject(rules),
            "sections" to JsonArray((all("sections") + mentionedSections).distinctBy { it.id }),
            "readings" to JsonArray(all("readings") + fragments.filter { "passages" in it }),
            "items" to JsonArray((all("items") + mentionedItems).distinctBy { it.id } + generated.map { it.first }),
            "exercises" to JsonArray(exercises + generated.map { it.second }),
            "changes" to JsonArray(all("changes")),
            "mockExams" to JsonArray(exams),
            "studyPlan" to plan,
        )
        assertEquals(emptyList(), problemsOf(JsonObject(sample + fields)))
    }

    /** The fragment about rules is a course in itself, except for its contents. */
    @Test
    fun theRulesOfTheFormatAreCorrect() {
        val sample = examples.first { "readings" in it && "format" in it }
        val fragment = examples.first { "rules" in it && "format" !in it }
        val sections = listOf(sample, fragment).flatMap { it.getValue("sections") as JsonArray }
        assertEquals(emptyList(), problemsOf(JsonObject(sample + fragment + ("sections" to JsonArray(sections)))))
    }

    private fun named(id: String, vararg others: String): JsonElement =
        JsonObject((listOf("id") + others).associateWith { JsonPrimitive(id) })

    @Test
    fun theSheetsOfTheImportGuideAreCorrect() {
        val sheets = blocks("docs/spreadsheet-import.md", "csv")
        assertTrue(sheets.isNotEmpty())
        for (sheet in sheets) {
            val problems = validate(readSpreadsheet(sheet, "sheet.csv"), forPublication = false)
            assertEquals(emptyList(), problems.map { "${it.inOneLine()}: ${it.message}" })
        }
    }

    /** The headings of a document, as they are written in a link. */
    private fun headings(document: String): List<String> =
        readProjectFile(document).lines().filter { Regex("#{1,6} .*").matches(it) }.map { heading ->
            // The text of a link counts, and its address does not.
            val text = heading.trimStart('#').trim().replace(Regex("""\[([^\]]*)\]\([^)]*\)"""), "$1").lowercase()
            text.filter { it.isLetterOrDigit() || it in " -_" }.replace(' ', '-')
        }

    @Test
    fun everyWarningNamesItsSupport() {
        val headings = headings("docs/evidence.md")
        for (kind in WarningKind.entries) {
            if (kind.evidence.isEmpty()) assertTrue(kind.support.startsWith("A design choice"), kind.name)
            else assertContains(headings, kind.evidence, kind.name)
        }
    }

    @Test
    fun theKotlinExampleOfTheReadmeWorks() {
        val example = blocks("README.md", "kotlin").first()
        val source = readProjectFile("course/src/commonTest/kotlin/retentiva/example/ReadmeExample.kt")
        assertEquals(source.substring(source.indexOf("import retentiva")), example)
        val written = check(readProjectFile("examples/us-constitution/course.json"))
        assertEquals("Another name", readCourse(written!!).course!!.name)
        assertEquals(null, check("{"))
    }

    /** Every document that can be reached from the first two, and every link in them. */
    @Test
    fun everyLinkLeadsSomewhere() {
        val pending = ArrayDeque(listOf("README.md", "CONTRIBUTING.md"))
        val seen = pending.toMutableSet()
        val broken = mutableListOf<String>()
        while (pending.isNotEmpty()) {
            val document = pending.removeFirst()
            val links = Regex("""\]\(([^)\s]+)\)""").findAll(readProjectFile(document)).map { it.groupValues[1] }
            for (link in links.filter { !it.startsWith("https://") }) {
                val path = link.substringBefore('#')
                val target = if (path.isEmpty()) document else resolve(document.substringBeforeLast('/', ""), path)
                val isDocument = target.endsWith(".md")
                val leads = existsInProject(target) &&
                    ('#' !in link || isDocument && link.substringAfter('#') in headings(target))
                if (!leads) broken += "$document: $link" else if (isDocument && seen.add(target)) pending += target
            }
        }
        assertEquals(emptyList(), broken)
        assertEquals(10, seen.size, "$seen")
    }

    private fun resolve(folder: String, path: String): String {
        val steps = mutableListOf<String>()
        for (step in "$folder/$path".split('/')) {
            if (step == "..") steps.removeAt(steps.lastIndex) else if (step.isNotEmpty() && step != ".") steps += step
        }
        return steps.joinToString("/")
    }
}
