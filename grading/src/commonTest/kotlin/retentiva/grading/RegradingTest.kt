/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/. */

package retentiva.grading

import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import retentiva.course.Course
import retentiva.course.Task
import retentiva.memory.ENGINE_VERSION
import retentiva.memory.ReviewCalendar
import retentiva.memory.openSnapshot
import retentiva.memory.syllabus
import retentiva.memory.writeSnapshot
import retentiva.progress.AnswerReference
import retentiva.progress.AnswerResult
import retentiva.progress.AnswerResult.CORRECT
import retentiva.progress.AnswerResult.INCORRECT
import retentiva.progress.AnswerResult.NOT_ASKED
import retentiva.progress.AnswerResult.PARTIAL
import retentiva.progress.Event
import retentiva.progress.Fact
import retentiva.progress.History
import retentiva.progress.VoidTarget
import retentiva.progress.WholeHistoryNeededException
import retentiva.progress.reference
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

private const val DAY = 86_400_000L
private const val FIRST_DAY = 20_000

/** A device with its history, and the version of the course that it has at each moment. */
private class Device(val name: String, course: Course, private val languages: Map<String, Language> = emptyMap()) {
    val history = History("s")
    var course = course
        private set
    lateinit var calendar: ReviewCalendar
        private set
    lateinit var grader: Grader
        private set
    var clock = FIRST_DAY * DAY

    init {
        open(course)
    }

    fun open(version: Course) {
        course = version
        calendar = ReviewCalendar(history, "c", version.syllabus())
        grader = Grader(version, languages)
    }

    fun record(fact: Fact): Event {
        clock += 1000
        val event = calendar.eventFor(fact, clock, name)
        calendar.update(history.add("c", listOf(event)))
        return event
    }

    fun answer(attempt: Attempt, exercise: String = "x", change: (Fact.Answer) -> Fact.Answer = { it }): Event =
        record(change(grader.grade(exercise, attempt).answerOn((clock / DAY).toInt())))

    fun answer(text: String, exercise: String = "x", change: (Fact.Answer) -> Fact.Answer = { it }): Event =
        answer(Attempt(JsonPrimitive(text)), exercise, change)

    /** Grades everything again and records what comes of it, as an app does. */
    fun regrade(generate: Generator? = null): Regrading =
        grader.regrade(calendar, generate).also { it.amendments.forEach(::record) }

    fun receive(other: Device) = calendar.update(history.add("c", other.history.log("c").events))

    /** What each answer is worth now, by its device and its time. */
    fun results(): Map<String, AnswerResult> = buildMap {
        for (event in history.log("c").valid) when (val fact = event.fact) {
            is Fact.Answer -> put("${event.device} ${event.time}", fact.result)
            is Fact.Amendment -> put("${fact.answer.device} ${fact.answer.time}", fact.result)
            else -> Unit
        }
    }

    fun resultOf(answer: Event) = results().getValue("${answer.device} ${answer.time}")
}

private fun version(day: Int, exercise: String, more: String = "", items: String = """{ "id": "x" }"""): Course =
    courseWith(
        json(exercise) as JsonObject,
        json("""{ "version": "2027-01-${day.toString().padStart(2, '0')}", "items": [$items] $more }""") as JsonObject,
    )

private fun asking(day: Int, vararg answers: String, more: String = "", course: String = ""): Course = version(
    day, """{ "type": "short-answer", "answers": [${answers.joinToString { "\"$it\"" }}] $more }""", course,
)

class RegradingTest {
    private fun Regrading.asText() = amendments.map { "${it.result.written} ${it.by}" }

    @Test
    fun whatIsAcceptedNowCountsForTheAnswersOfBefore() {
        val device = Device("a", asking(1, "voiture"))
        val answer = device.answer("auto")
        assertEquals(INCORRECT, device.resultOf(answer))
        val due = device.calendar.state("x")!!.due
        assertEquals(emptyList(), device.regrade().amendments)
        device.open(asking(2, "voiture", "auto"))
        assertEquals(listOf("correct course"), device.regrade().asText())
        assertEquals(CORRECT, device.resultOf(answer))
        assertTrue(device.calendar.state("x")!!.due > due)
        // Once is enough.
        assertEquals(emptyList(), device.regrade().amendments)
    }

    @Test
    fun whatIsNoLongerAcceptedCountsFromNowOn() {
        val device = Device("a", asking(1, "voiture", "auto"))
        val answer = device.answer("auto")
        device.open(asking(2, "voiture"))
        assertEquals(emptyList(), device.regrade().amendments)
        assertEquals(CORRECT, device.resultOf(answer))
        assertEquals(INCORRECT, device.resultOf(device.answer("auto")))
    }

    @Test
    fun theConditionsStayAsTheyWere() {
        val device = Device("a", asking(1, "voiture"))
        val answers = listOf(
            Attempt(JsonPrimitive("auto"), hints = 1), Attempt(JsonPrimitive("auto"), hints = 2),
            Attempt(JsonPrimitive("auto"), isDoubtful = true), Attempt(JsonPrimitive("auto"), isBlank = true),
        ).map { device.answer(it) }
        device.open(asking(2, "voiture", "auto"))
        assertEquals(listOf("partial course", "partial course"), device.regrade().asText())
        assertEquals(listOf(PARTIAL, INCORRECT, PARTIAL, INCORRECT), answers.map(device::resultOf))
    }

    /** What is right but was not asked for is better than a mistake, and worse than what is asked for. */
    @Test
    fun anotherRightAnswer() {
        val device = Device("a", asking(1, "voiture"))
        val wrong = device.answer("auto")
        val almost = device.answer("voitrue")
        device.open(asking(2, "voiture", more = """, "validButNotAsked": ["auto", "voitrue"]"""))
        assertEquals(listOf("not-asked course"), device.regrade().asText())
        assertEquals(PARTIAL, device.resultOf(almost))
        val later = device.answer("auto")
        assertEquals(NOT_ASKED, device.resultOf(later))
        device.open(asking(3, "voiture", "auto"))
        assertEquals(listOf("correct course", "correct course"), device.regrade().asText())
        assertEquals(listOf(CORRECT, CORRECT), listOf(wrong, later).map(device::resultOf))
    }

    private fun Device.appeal(answer: Event, parts: Set<String>? = null) =
        record(grader.appeal(calendar, answer, parts)!!)

    @Test
    fun whatTheLearnerAppealedStays() {
        val device = Device("a", asking(1, "voiture"))
        val answer = device.answer(Attempt(JsonPrimitive("auto"), hints = 1))
        device.appeal(answer)
        assertEquals(PARTIAL, device.resultOf(answer))
        device.open(asking(2, "voiture", "auto"))
        assertEquals(emptyList(), device.regrade().amendments)
        // An answer that somebody else corrected is not touched either.
        val other = Device("b", asking(1, "voiture"))
        val corrected = other.answer("auto")
        val reference = AnswerReference(corrected.time, corrected.order, corrected.device)
        other.record(Fact.Amendment("x", reference, INCORRECT, "teacher"))
        other.open(asking(2, "voiture", "auto"))
        assertEquals(emptyList(), other.regrade().amendments)
    }

    /** A device that did not know what the learner said can record something worse later. */
    @Test
    fun whatTheLearnerAppealedComesBack() {
        val phone = Device("phone", asking(1, "voiture"))
        val computer = Device("computer", asking(1, "voiture"))
        val answer = phone.answer("voitre")
        assertEquals(PARTIAL, phone.resultOf(answer))
        val wrong = phone.answer("autmobile")
        computer.receive(phone)
        phone.appeal(wrong)
        computer.clock += DAY
        computer.open(asking(2, "voiture", "automobile"))
        assertEquals(listOf("partial course"), computer.regrade().asText())
        for ((one, other) in listOf(phone to computer, computer to phone)) one.receive(other)
        assertEquals(PARTIAL, phone.resultOf(wrong))
        phone.clock += 2 * DAY
        assertEquals(listOf("correct learner"), phone.regrade().asText())
        computer.receive(phone)
        assertEquals(CORRECT, computer.resultOf(wrong))
        assertEquals(emptyList(), computer.regrade().amendments)
    }

    /** The best of what two devices recorded is the one that holds, whoever was the last to do it. */
    @Test
    fun theBestThatWasRecordedComesBack() {
        fun joined(one: Device, other: Device): List<String> {
            for ((to, from) in listOf(one to other, other to one)) to.receive(from)
            one.clock = maxOf(one.clock, other.clock) + DAY
            return one.regrade().asText().also { other.receive(one); assertEquals(one.results(), other.results()) }
        }
        fun devices(course: Course, response: JsonElement): Triple<Device, Device, Event> {
            val (one, other) = Device("a", course) to Device("b", course)
            val answer = one.answer(Attempt(response))
            other.receive(one)
            other.clock = one.clock + DAY
            return Triple(one, other, answer)
        }
        // One of them never had the version that accepted it.
        run {
            val (one, other, answer) = devices(asking(1, "coche"), JsonPrimitive("automovil"))
            one.open(asking(2, "coche", "automovil"))
            assertEquals(listOf("correct course"), one.regrade().asText())
            for (device in listOf(one, other)) device.open(asking(3, "coche", "automóvil"))
            assertEquals(listOf("partial course"), other.regrade().asText())
            assertEquals(listOf("correct course"), joined(one, other))
            assertEquals(CORRECT, one.resultOf(answer))
            assertEquals(emptyList(), other.regrade().amendments)
        }
        val gaps = """{ "type": "gap-fill", "text": "[[1]] [[2]]", "gaps": [["hogar"], ["música"]] }"""
        val response = json("""["nido", "musica"]""")
        // One gap that was appealed later is worth less than what the course says.
        run {
            val (one, other, answer) = devices(version(1, gaps), response)
            one.open(version(2, gaps.replace(""""hogar"""", """"hogar", "nido"""")))
            assertEquals(listOf("partial course"), one.regrade().asText())
            one.open(version(3, gaps.replace(""""hogar"""", """"hogar", "nido"""").replace("música", "musica")))
            assertEquals(emptyList(), one.regrade().amendments)
            other.appeal(answer, setOf("1"))
            assertEquals(emptyList(), joined(one, other))
        }
        // And one gap is worth less than the whole answer.
        run {
            val (one, other, answer) = devices(version(1, gaps), response)
            one.appeal(answer)
            other.appeal(answer, setOf("1"))
            assertEquals(listOf("correct learner"), joined(one, other))
            assertEquals(CORRECT, other.resultOf(answer))
        }
    }

    /** They come from a program that only stored the day, so they have the same time and no device. */
    @Test
    fun twoAnswersOfTheSameTime() {
        fun course(day: Int, one: String, other: String) = version(
            day, """{ "type": "short-answer", "answers": [$one] }""", """, "exercises": [
                { "id": "y", "item": "y", "level": "recall", "prompt": "?", "type": "short-answer",
                  "answers": [$other] }
            ]""", """{ "id": "x" }, { "id": "y" }""",
        )
        val first = course(1, """"casa"""", """"coche"""")
        fun start(vararg answers: Pair<String, AnswerResult>) = Device("a", first).apply {
            val noon = FIRST_DAY * DAY + DAY / 2
            val events = answers.zip(listOf("x", "y")) { (text, result), item ->
                val response = JsonPrimitive(text)
                val fact = Fact.Answer(
                    item = item, exercise = item, day = FIRST_DAY, result = result, response = response,
                    version = "2027-01-01",
                )
                Event(noon, fact)
            }
            calendar.update(history.add("c", events))
            clock = noon
        }
        val device = start("hogar" to INCORRECT, "auto" to INCORRECT)
        device.open(course(2, """"casa", "hogar"""", """"coche""""))
        assertEquals(listOf("x"), device.regrade().amendments.map { it.item })
        device.open(course(3, """"casa", "hogar"""", """"coche", "auto""""))
        assertEquals(listOf("y"), device.regrade().amendments.map { it.item })
        assertEquals(emptyList(), device.regrade().amendments)
        // What is said of one is not taken as said of the other.
        val appealing = start("hogar" to INCORRECT, "auto" to INCORRECT)
        for (event in appealing.history.log("c").valid) appealing.appeal(event)
        assertEquals(listOf("x", "y"), appealing.grader.appeals(appealing.history.log("c")).map { it.item }.sorted())
        // The one that was right is not touched when the other one is undone.
        val undoing = start("hogar" to INCORRECT, "auto" to INCORRECT)
        undoing.open(course(2, """"casa", "hogar"""", """"coche", "auto""""))
        val ofOne = undoing.record(undoing.grader.regrade(undoing.calendar).amendments.first { it.item == "x" })
        undoing.record(Fact.Void(VoidTarget.OneEvent(ofOne.reference)))
        assertEquals(listOf("y"), undoing.regrade().amendments.map { it.item })
    }

    /** The answer has what goes in each gap by its position, and the author can move the gaps. */
    @Test
    fun gapsThatChangedPlaces() {
        fun gaps(day: Int, one: String, other: String) = version(
            day, """{ "type": "gap-fill", "text": "[[1]] [[2]]", "gaps": [[$one], [$other]] }""",
        )
        fun regraded(response: String, before: Course, after: Course, change: (Fact.Answer) -> Fact.Answer = { it }) =
            Device("a", before).run {
                answer(Attempt(json(response)), change = change)
                open(after)
                regrade().let { it.asText() to it.notGraded }
            }
        val first = gaps(1, """"cat"""", """"mouse"""")
        val moved = gaps(2, """"mouse"""", """"cat"""")
        assertEquals(emptyList<String>() to 1, regraded("""["mouse", "cat"]""", first, moved))
        // One that was right would be wrong now, and another one the other way round.
        assertEquals(emptyList<String>() to 1, regraded("""["cat", "cat"]""", first, moved))
        // Only one answer more is accepted, so nothing has moved.
        val more = gaps(2, """"cat", "kitten"""", """"mouse"""")
        assertEquals(listOf("correct course") to 0, regraded("""["kitten", "mouse"]""", first, more))
        assertEquals(emptyList<String>() to 0, regraded("""["kitten", "dog"]""", first, more))
        // If what each gap was worth is not known, neither is this.
        val unknown = regraded("""["kitten", "mouse"]""", first, more) { it.copy(parts = null) }
        assertEquals(emptyList<String>() to 1, unknown)
        val three = """{ "type": "gap-fill", "text": "[[1]] [[2]] [[3]]", "gaps": [["kitten"], ["mouse"], ["x"]] }"""
        assertEquals(emptyList<String>() to 1, regraded("""["kitten", "mouse"]""", first, version(2, three)))
        // With the same version of the course, everything is where it was: what changes is the engine.
        val same = Device("a", first)
        same.answer(Attempt(json("""["cat", "mouse"]"""))) {
            it.copy(result = INCORRECT, parts = mapOf("1" to INCORRECT, "2" to INCORRECT))
        }
        assertEquals(listOf("correct course"), same.regrade().asText())
    }

    /** In a set only the result of each question is stored, and not that of each of its gaps. */
    @Test
    fun gapsInASet() {
        fun set(day: Int, one: String, other: String?) = version(
            day, """{ "type": "question-set", "reading": "r", "passMark": 1, "questions": [
                { "id": "1", "type": "gap-fill", "prompt": "?", "text": "[[1]] ${if (other == null) "" else "[[2]]"}",
                  "gaps": [[$one]${if (other == null) "" else ", [$other]"}] }
            ] }""", """, "readings": [{ "id": "r", "title": "R", "passages": [] }]""",
        )
        fun regraded(response: String, before: Course, after: Course) = Device("a", before).run {
            answer(Attempt(json("""{ "1": $response }""")))
            open(after)
            regrade().asText()
        }
        val two = set(1, """"cat"""", """"mouse"""")
        assertEquals(emptyList(), regraded("""["mouse", "cat"]""", two, set(2, """"mouse"""", """"cat"""")))
        val more = set(2, """"cat", "kitten"""", """"mouse"""")
        assertEquals(emptyList(), regraded("""["kitten", "mouse"]""", two, more))
        val single = set(2, """"cat", "kitten"""", null)
        assertEquals(listOf("correct course"), regraded("""["kitten"]""", set(1, """"cat"""", null), single))
    }

    /** What was stored of a question is what its gap has to be better than, to be distrusted. */
    @Test
    fun aGapInASetThatIsNotBetterIsGraded() {
        fun set(day: Int, gap: String, answers: String) = version(
            day, """{ "type": "question-set", "reading": "r", "passMark": 2, "questions": [
                { "id": "q", "type": "gap-fill", "prompt": "?", "text": "[[1]]", "gaps": [["$gap"]] },
                { "id": "w", "type": "short-answer", "prompt": "?", "answers": $answers }
            ] }""", """, "readings": [{ "id": "r", "title": "R", "passages": [] }]""",
        )
        val device = Device("a", set(1, "mondey", """["voiture"]"""))
        device.answer(Attempt(json("""{ "q": ["mondey"], "w": "auto" }""")))
        // Now it is only almost right. It can be graded, although what was right in a set stays so.
        device.open(set(2, "monday", """["voiture", "auto"]"""))
        val answer = device.history.log("c").valid.single().fact as Fact.Answer
        assertEquals(PARTIAL, device.grader.gradeAgain(answer, null)?.result)
        assertEquals(listOf("correct course"), device.regrade().asText())
    }

    /** Nobody chooses a word with a typing error. */
    @Test
    fun aWordThatCouldBeChosen() {
        fun gap(day: Int, more: String) =
            version(day, """{ "type": "gap-fill", "text": "[[1]]", "gaps": [["maison"]] $more }""")
        val device = Device("a", gap(1, """, "distractors": ["maizon", "voiture"]"""))
        device.answer(Attempt(json("""["maizon"]""")))
        device.open(gap(2, ""))
        assertEquals(listOf<Any>(emptyList<Fact>(), 1), device.regrade().run { listOf(amendments, notGraded) })
        // Nor can another word be graded with those of now.
        val choosing = Device("c", gap(1, """, "distractors": ["maizon", "voiture"]"""))
        choosing.answer(Attempt(json("""["voiture"]""")))
        choosing.open(gap(2, """, "distractors": ["maizon"]"""))
        assertEquals(1, choosing.regrade().notGraded)
        // The same in a question of a set.
        fun set(day: Int, more: String) = version(
            day, """{ "type": "question-set", "reading": "r", "passMark": 1, "questions": [
                { "id": "q", "type": "gap-fill", "prompt": "?", "text": "[[1]]", "gaps": [["maison"]] $more }
            ] }""", """, "readings": [{ "id": "r", "title": "R", "passages": [] }]""",
        )
        val answering = Device("b", set(1, """, "distractors": ["maizon", "voiture"]"""))
        answering.answer(Attempt(json("""{ "q": ["maizon"] }""")))
        answering.open(set(2, ""))
        assertEquals(emptyList(), answering.regrade().amendments)
        // The author says that it is almost right.
        device.open(gap(3, """, "nearMisses": ["maizon"]"""))
        assertEquals(listOf("partial course"), device.regrade().asText())
    }

    /** A wrong word that was chosen can differ from the right one only in what is forgiven when it is typed. */
    @Test
    fun aGapOnlyGetsBetterWithExactlyWhatIsAccepted() {
        fun gap(day: Int, accepted: List<String>, more: String = "") = version(
            day, """{ "type": "gap-fill", "text": "[[1]]",
                "gaps": [[${accepted.joinToString { "\"$it\"" }}]] $more }""",
        )
        fun regraded(
            text: String, before: Course, after: Course, languages: Map<String, Language> = emptyMap(),
            change: (Fact.Answer) -> Fact.Answer = { it },
        ) = Device("a", before, languages).run {
            answer(Attempt(json("""["$text"]""")), change = change)
            open(after)
            regrade().let { it.asText() to it.notGraded }
        }
        val refused = emptyList<String>() to 1
        for ((good, wrong) in listOf("Monday" to "monday", "1.5" to "1,5", "Dr." to "Dr", "Yes!" to "Yes?")) {
            val listed = gap(1, listOf(good), """, "distractors": ["$wrong"]""")
            assertEquals(refused, regraded(wrong, listed, gap(2, listOf(good))), wrong)
        }
        fun typed(text: String, before: String, after: String) =
            regraded(text, gap(1, listOf(before)), gap(2, listOf(before, after)))
        val better = listOf("correct course") to 0
        assertEquals(better, typed("color", "colour", "color"))
        assertEquals(better, typed(" ice  pop ", "ice cream", "ice pop"))
        assertEquals(better, typed("can't", "cannot", "can’t"))
        assertEquals(refused, typed("color", "colour", "Color"))
        // The same of what comes close.
        fun close(text: String) =
            regraded(text, gap(1, listOf("Monday")), gap(2, listOf("Monday"), """, "nearMisses": ["moon"]"""))
        assertEquals(listOf("partial course") to 0, close("moon"))
        assertEquals(refused, close("Moon"))
        // What was almost right is not right with a capital letter either.
        val before = gap(1, listOf("Monday"), """, "nearMisses": ["tuesday"]""")
        assertEquals(refused, regraded("tuesday", before, gap(2, listOf("Monday", "Tuesday"))))
        // And neither if nobody stored what it was worth.
        val unknown = regraded("color", gap(1, listOf("colour")), gap(2, listOf("colour", "Color"))) {
            it.copy(parts = null)
        }
        assertEquals(refused, unknown)
        // What the plug-in says is equivalent looks different.
        val equivalent = object : Language {
            override fun areEquivalent(written: String, accepted: String, asked: Asked) = true
        }
        val plugged = version(
            2, """{ "type": "gap-fill", "text": "[[1]]", "gaps": [["colour"]] }""",
            """, "rules": { "grader": "en" }""",
        )
        assertEquals(refused, regraded("hue", gap(1, listOf("colour")), plugged, mapOf("en" to equivalent)))
    }

    /** What was right of a sentence can be wrong of the one that is there now. */
    @Test
    fun aSentenceThatCouldBeAnother() {
        fun statement(day: Int, isTrue: Boolean) =
            version(day, """{ "type": "true-false", "statement": "The Senate has it", "isTrue": $isTrue }""")
        fun changed(day: Int, wrong: String) =
            version(day, """{ "type": "spot-error", "text": "one two", "wrongWord": "$wrong", "correctWord": "-" }""")
        val cases = listOf(
            Triple(JsonPrimitive(true), statement(1, false), listOf(statement(1, true), statement(2, true))),
            Triple(JsonPrimitive("one"), changed(1, "two"), listOf(changed(1, "one"), changed(2, "one"))),
        )
        for ((response, before, after) in cases) {
            val results = after.map { course ->
                Device("a", before).run { answer(Attempt(response)); open(course); regrade() }
            }
            assertEquals(listOf(listOf("correct course"), emptyList()), results.map { it.asText() })
            assertEquals(listOf(0, 1), results.map { it.notGraded })
        }
    }

    @Test
    fun whatTheLearnerUndidIsNotDoneAgain() {
        val device = Device("a", asking(1, "voiture"))
        val answer = device.answer("auto")
        device.open(asking(2, "voiture", "auto"))
        val amendment = device.record(device.grader.regrade(device.calendar).amendments.single())
        val undo = device.record(Fact.Void(VoidTarget.OneEvent(amendment.reference)))
        assertEquals(INCORRECT, device.resultOf(answer))
        assertEquals(emptyList(), device.regrade().amendments)
        // Unless it is undone in turn.
        device.record(Fact.Void(VoidTarget.OneEvent(undo.reference)))
        assertEquals(CORRECT, device.resultOf(answer))
        // A period that is undone says nothing about this amendment in particular.
        val another = Device("b", asking(1, "voiture"))
        val wrong = another.answer("auto")
        another.open(asking(2, "voiture", "auto"))
        val own = another.record(another.grader.regrade(another.calendar).amendments.single())
        val range = VoidTarget.Range("b", own.order..own.order, own.time..own.time)
        another.record(Fact.Void(range))
        assertEquals(INCORRECT, another.resultOf(wrong))
        assertEquals(listOf("correct course"), another.regrade().asText())
    }

    @Test
    fun whatDoesNotCountIsLeftAlone() {
        val reading = """"readings": [{ "id": "r", "title": "R", "passages": [{ "id": "1", "text": "New." }] }]"""
        val items = """{ "id": "x", "reading": "r" }, { "id": "y" }"""
        val word = """"type": "short-answer", "level": "recall", "prompt": "?""""
        fun course(day: Int, answers: String, more: String = "") = version(
            day, """{ "type": "short-answer", "answers": $answers }""",
            """, $reading, "exercises": [
                { "id": "y", "item": "y", $word, "answers": $answers },
                { "id": "y2", "item": "y", $word, "answers": $answers }
            ] $more""", items,
        )
        val device = Device("a", course(1, """["voiture"]"""))
        // The text of its item is revised, the exercise is faulty, and the item is started over.
        device.answer("auto")
        device.answer("auto", "y2")
        device.answer("auto", "y")
        device.record(Fact.Withdrawal("y2"))
        device.record(Fact.Reset(listOf("y")))
        device.answer("auto", "y") { it.copy(counts = false) }
        device.answer("auto", "y") { it.copy(isRepeat = true) }
        val change = """, "changes": [{
            "id": "c", "kind": "revision", "since": "2027-01-02", "reading": "r",
            "passages": [{ "id": "1", "before": "Old." }]
        }]"""
        device.open(course(2, """["voiture", "auto"]""", change))
        assertEquals(emptyList(), device.regrade().amendments)
        // One that a baseline already reflects changes nothing.
        val before = Device("b", course(1, """["voiture"]"""))
        val answer = before.answer("auto", "y")
        val baseline = Fact.Baseline("y", FIRST_DAY, answer.order, FIRST_DAY + 9, stability = 9.0, difficulty = 5.0)
        before.calendar.update(before.history.add("c", listOf(Event(answer.time, baseline))))
        before.open(course(2, """["voiture", "auto"]"""))
        assertEquals(emptyList(), before.regrade().amendments)
    }

    @Test
    fun whatAnotherDeviceGradedWithSomethingNewerIsLeftAlone() {
        val phone = Device("phone", asking(3, "voiture"))
        phone.answer("auto")
        val old = Device("computer", asking(2, "voiture", "auto"))
        old.receive(phone)
        assertEquals(emptyList(), old.regrade().amendments)
        // The same with a newer engine, which can have another rule.
        for ((engine, isRegraded) in listOf("99.0" to false, "0.0.9" to true, "0.1" to true, "x" to true)) {
            val device = Device("a", asking(1, "voiture"))
            val event = device.calendar.eventFor(device.grader.write("auto").answerOn(FIRST_DAY), device.clock, "a")
            val fact = (event.fact as Fact.Answer).copy(engine = engine)
            device.history.add("c", listOf(event.copy(fact = fact)))
            device.open(asking(1, "voiture", "auto"))
            assertEquals(if (isRegraded) 1 else 0, device.regrade().amendments.size, "Graded with $engine")
        }
        // And if this course does not say its version, nobody knows which one is newer.
        val without = Device("a", asking(1, "voiture"))
        without.answer("auto")
        without.open(courseAsking("voiture", "auto"))
        assertEquals(emptyList(), without.regrade().amendments)
    }

    /** It may have been right to say that it is worth less, by a rule that this one does not have. */
    @Test
    fun whatANewerVersionAmendedIsLeftAlone() {
        fun amended(vararg amendments: Triple<AnswerResult, String?, String?>): Pair<Device, Event> {
            val device = Device("a", asking(2, "voiture"))
            val answer = device.answer("auto")
            val reference = AnswerReference(answer.time, answer.order, answer.device)
            for ((result, version, engine) in amendments) {
                val fact = Fact.Amendment("x", reference, result, "course", version = version, engine = engine)
                device.history.add("c", listOf(Event(++device.clock, fact, device = "b")))
            }
            device.open(asking(2, "voiture", "auto"))
            return device to answer
        }
        val cases = listOf(
            Triple("2027-01-03", null, false), Triple(null, "99.0", false), Triple("2027-01-02", ENGINE_VERSION, true),
            Triple("2027-01-01", "0.2", true), Triple(null, null, true),
        )
        for ((version, engine, isRegraded) in cases) {
            val (device) = amended(Triple(INCORRECT, version, engine))
            assertEquals(if (isRegraded) 1 else 0, device.regrade().amendments.size, "Amended with $version, $engine")
        }
        // Any of those that hold, and not only the last one.
        val (device) = amended(Triple(INCORRECT, null, "99.0"), Triple(INCORRECT, null, null))
        assertEquals(emptyList(), device.regrade().amendments)
        // The learner decides all the same.
        val (appealed, answer) = amended(Triple(INCORRECT, "2027-01-03", "99.0"))
        assertEquals(CORRECT, appealed.grader.appeal(appealed.calendar, answer)?.result)
    }

    /** And whoever records it again says with what, and not who did it first. */
    @Test
    fun theBestThatANewerVersionRecordedStillHolds() {
        val device = Device("a", asking(1, "voiture"))
        val answer = device.answer("auto")
        val reference = AnswerReference(answer.time, answer.order, answer.device)
        fun amendment(result: AnswerResult, version: String?, engine: String?) =
            Fact.Amendment("x", reference, result, "course", version = version, engine = engine)
        for (fact in listOf(amendment(CORRECT, "2027-01-03", "99.0"), amendment(PARTIAL, null, null))) {
            device.history.add("c", listOf(Event(++device.clock, fact, device = "b")))
        }
        device.open(asking(1, "voiture"))
        val again = device.grader.regrade(device.calendar).amendments.single()
        assertEquals(amendment(CORRECT, null, null), again)
        assertEquals(amendment(CORRECT, "2027-01-01", ENGINE_VERSION), device.record(again).fact)
    }

    @Test
    fun whatCannotBeGradedAgainStays() {
        fun choice(day: Int, options: String, more: String = "") =
            version(day, """{ "type": "choice", "options": $options, "correct": 0 $more }""")
        val device = Device("a", choice(1, """["one", "two"]"""))
        val answer = device.answer("two")
        device.open(choice(2, """["one", "three"]"""))
        assertEquals(1, device.regrade().notGraded)
        device.open(choice(3, """["two", "one"]"""))
        assertEquals(CORRECT, device.run { regrade(); resultOf(answer) })
        // The exercise is of another type, or of another item.
        val other = Device("b", asking(1, "one"))
        other.answer("two")
        other.open(version(2, """{ "type": "order", "steps": ["two", "one"] }"""))
        assertEquals(1, other.regrade().notGraded)
        other.open(version(2, """{ "type": "short-answer", "answers": ["two"], "item": "y" }""",
            items = """{ "id": "x" }, { "id": "y" }"""))
        assertEquals(1, other.regrade().notGraded)
        // Only the learner can judge it.
        val own = Device("c", version(1, """{ "type": "self-assessed", "answer": "one" }"""))
        own.answer(Attempt(assessment = SelfAssessment(knewIt = false)))
        assertEquals(1, own.regrade().notGraded)
    }

    /** The plug-in could say that what looks like a slip is another word, and results do not get worse again. */
    @Test
    fun withoutItsLanguageASlipIsNotGradedAgain() {
        val strict = object : Language {
            override fun isAnotherWord(slip: Slip, asked: Asked) = true
        }
        val other = """, "validButNotAsked": ["camion"]"""
        fun course(day: Int, vararg answers: String) =
            asking(day, *answers, more = other, course = """, "rules": { "grader": "fr" }""")
        val device = Device("a", course(1, "voiture"), mapOf("fr" to strict))
        val answers = listOf("voitrue", "camoin", "auto").map(device::answer)
        assertEquals(List(3) { INCORRECT }, answers.map(device::resultOf))
        assertEquals(Regrading(emptyList(), 0).asText(), device.regrade().asText())
        fun regradedWithNone(version: Course) =
            Grader(version).regrade(ReviewCalendar(device.history, "c", version.syllabus()))
        val without = regradedWithNone(course(2, "voiture", "auto"))
        assertEquals(listOf("correct course"), without.asText())
        assertEquals(2, without.notGraded)
        // A course that asks for no plug-in lacks none.
        val free = regradedWithNone(asking(2, "voiture"))
        assertEquals(listOf("partial course"), free.asText())
    }

    /** What they give would be recorded with the version of the calendar, and would stop counting. */
    @Test
    fun aGraderAndACalendarOfDifferentVersionsAreRefused() {
        val device = Device("a", asking(1, "voiture"))
        val answer = device.answer("auto")
        val newer = Grader(asking(2, "voiture", "auto"))
        val expected = "The grader has the version 2027-01-02 of the course, and the calendar the version " +
            "2027-01-01. Make both from the same course"
        assertEquals(expected, assertFailsWith<IllegalArgumentException> { newer.regrade(device.calendar) }.message)
        assertEquals(
            expected, assertFailsWith<IllegalArgumentException> { newer.appeal(device.calendar, answer) }.message,
        )
        // Only one of them says its version.
        val without = Grader(courseAsking("voiture"))
        assertTrue("no version of the course, and the calendar the version" in
            assertFailsWith<IllegalArgumentException> { without.regrade(device.calendar) }.message!!)
        device.open(courseAsking("voiture"))
        assertTrue("and the calendar no version" in
            assertFailsWith<IllegalArgumentException> { newer.appeal(device.calendar, answer) }.message!!)
        // Without a version in either of them, nothing is in the way.
        assertEquals(emptyList(), without.regrade(device.calendar).amendments)
        assertEquals(CORRECT, without.appeal(device.calendar, answer)?.result)
    }

    /** A gap whose words to choose are others now: nobody knows whether it was typed. */
    @Test
    fun aWordThatIsNoLongerOffered() {
        fun gap(day: Int, wrong: String) = version(
            day, """{ "type": "gap-fill", "text": "[[1]]", "gaps": [["Congress"]], "distractors": ["$wrong"] }""",
        )
        val device = Device("a", gap(1, "Congrss"))
        val answer = device.answer(Attempt(json("""["Congrss"]""")))
        device.open(gap(2, "The Senate"))
        assertEquals(1, device.regrade().notGraded)
        assertEquals(INCORRECT, device.resultOf(answer))
    }

    /** The answer to a `match` goes in the order of the course, which can be another one now. */
    @Test
    fun pairsAreGradedAgainOnlyWithTheSameCourse() {
        fun pairs(day: Int, vararg rights: String) = version(day, """{ "type": "match", "pairs": [${
            rights.withIndex().joinToString { (n, right) -> """{ "left": "l$n", "right": "$right" }""" }
        }] }""")
        val device = Device("a", pairs(1, "a", "b"))
        val answer = device.answer(Attempt(json("""["b", "a"]""")))
        device.open(pairs(2, "b", "a"))
        assertEquals(1, device.regrade().notGraded)
        device.open(pairs(1, "b", "a"))
        assertEquals(listOf("correct course"), device.regrade().asText())
        assertEquals(CORRECT, device.resultOf(answer))
    }

    private fun set(day: Int, answers: String) = version(
        day, """{ "type": "question-set", "reading": "r", "passMark": 2, "questions": [
            { "id": "own", "type": "self-assessed", "prompt": "?", "answer": "a" },
            { "id": "word", "type": "short-answer", "prompt": "?", "answers": $answers }
        ] }""", """, "readings": [{ "id": "r", "title": "R", "passages": [] }]""",
    )

    /** What the learner judged is worth what it was. */
    @Test
    fun aSetWithAQuestionThatTheLearnerJudged() {
        val device = Device("a", set(1, """["voiture"]"""))
        val (known, unknown) = listOf(true, false).map { knewIt ->
            val questions = mapOf("own" to Supplied(SelfAssessment(knewIt)))
            device.answer(Attempt(json("""{ "word": "auto" }"""), questions = questions))
        }
        device.open(set(2, """["voiture", "auto"]"""))
        assertEquals(listOf("correct course"), device.regrade().asText())
        assertEquals(listOf(CORRECT, INCORRECT), listOf(known, unknown).map(device::resultOf))
    }

    /** A set of short answers, each with its identifier and what it accepts. */
    private fun answersOfASet(day: Int, vararg questions: Pair<String, String>, marks: String = """"passMark": 2""") =
        setWith(day, questions.joinToString { (id, answers) ->
            val accepted = answers.split(" ").joinToString { "\"$it\"" }
            """{ "id": "$id", "type": "short-answer", "prompt": "?", "answers": [$accepted] }"""
        }, marks)

    private fun setWith(day: Int, questions: String, marks: String = """"passMark": 2""") = version(
        day, """{ "type": "question-set", "reading": "r", $marks, "questions": [$questions] }""",
        """, "readings": [{ "id": "r", "title": "R", "passages": [] }]""",
    )

    /** What is recorded on getting each version in turn, after answering with the first one. */
    private fun recorded(response: String, vararg versions: Course, hints: Int = 0, isDoubtful: Boolean = false) =
        Device("a", versions.first()).run {
            answer(Attempt(json(response), hints = hints, isDoubtful = isDoubtful))
            versions.drop(1).map { open(it); regrade().asText().also { assertEquals(emptyList(), regrade().asText()) } }
        }

    private val both = """{ "a": "one", "b": "two" }"""
    private val correct = listOf("correct course")
    private val partial = listOf("partial course")
    private val nothing = emptyList<String>()

    @Test
    fun whatWasRightInASetStaysRight() {
        val first = answersOfASet(1, "a" to "one", "b" to "other")
        // The second question is accepted, and the first one no longer is.
        val swapped = answersOfASet(2, "a" to "other", "b" to "two")
        assertEquals(listOf(correct), recorded(both, first, swapped))
        // The same in two steps, whichever of the two changes goes first.
        val neither = answersOfASet(2, "a" to "other", "b" to "other")
        val accepting = answersOfASet(2, "a" to "one", "b" to "two")
        val last = answersOfASet(3, "a" to "other", "b" to "two")
        assertEquals(listOf(nothing, correct), recorded(both, first, neither, last))
        assertEquals(listOf(correct, nothing), recorded(both, first, accepting, last))
        // A question that was never right is not kept.
        assertEquals(listOf(nothing), recorded(both, answersOfASet(1, "a" to "other", "b" to "other"), swapped))
    }

    @Test
    fun whatIsKeptInASetIsScoredAsAlways() {
        val marks = """"passMark": 3, "nearPassMark": 2"""
        fun course(day: Int, a: String, b: String, c: String) =
            answersOfASet(day, "a" to a, "b" to b, "c" to c, marks = marks)
        val first = course(1, "one", "x", "x")
        val response = """{ "a": "one", "b": "two", "c": "three" }"""
        assertEquals(listOf(partial), recorded(response, first, course(2, "x", "two", "x")))
        assertEquals(listOf(correct), recorded(response, first, course(2, "x", "two", "three")))
        // With the hints and the doubt that it had.
        val all = course(2, "x", "two", "three")
        assertEquals(listOf(partial), recorded(response, first, all, hints = 1))
        assertEquals(listOf(partial), recorded(response, first, all, isDoubtful = true))
        assertEquals(listOf(nothing), recorded(response, first, all, hints = 2))
    }

    /** A question that is taken out does not count, and one that is added was left blank. */
    @Test
    fun theQuestionsOfASetCanChange() {
        val first = answersOfASet(1, "a" to "one", "b" to "x")
        // One that was answered and is taken out leaves a set that cannot be graded again.
        val device = Device("a", first)
        device.answer(Attempt(json(both)))
        device.open(answersOfASet(2, "b" to "two", "c" to "x"))
        assertEquals(nothing to 1, device.regrade().let { it.asText() to it.notGraded })
        // One that was not answered can be taken out.
        val three = answersOfASet(1, "a" to "one", "b" to "x", "c" to "x")
        assertEquals(listOf(correct), recorded(both, three, answersOfASet(2, "a" to "x", "b" to "two")))
        val added = answersOfASet(2, "a" to "x", "b" to "two", "c" to "x")
        assertEquals(listOf(correct), recorded(both, first, added))
        // Nothing was stored of the one that is new, so it is worth what it is worth now.
        val renamed = answersOfASet(2, "c" to "one", "b" to "two")
        assertEquals(listOf(nothing), recorded(both, first, renamed))
        assertEquals(listOf(nothing), recorded("""{ "b": "two" }""", first, renamed))
    }

    /** Of two that are worth the same, what was stored stays, as in an appeal. */
    @Test
    fun whatIsNeitherBetterNorWorseStaysAsItWas() {
        fun course(day: Int, a: String, b: String) = setWith(day, """
            { "id": "a", "type": "short-answer", "prompt": "?", $a },
            { "id": "b", "type": "short-answer", "prompt": "?", "answers": ["$b"] }""")
        val almost = """"answers": ["house"]"""
        val notAsked = """"answers": ["x"], "validButNotAsked": ["huose"]"""
        val response = """{ "a": "huose", "b": "two" }"""
        assertEquals(listOf(partial), recorded(response, course(1, almost, "x"), course(2, notAsked, "two")))
    }

    @Test
    fun anOrderOrAMatchInASetIsKeptOnlyAsAWhole() {
        fun texts(all: String) = all.split(" ").map { "\"$it\"" }
        fun order(steps: String) = """"type": "order", "steps": [${texts(steps).joinToString()}]"""
        fun match(rights: String) = """"type": "match", "pairs": [${
            rights.split(" ").withIndex().joinToString { (n, right) -> """{ "left": "l$n", "right": "$right" }""" }
        }]"""
        fun course(day: Int, first: String, other: String) = setWith(day, """
            { "id": "a", "prompt": "?", $first },
            { "id": "b", "type": "short-answer", "prompt": "?", "answers": ["$other"] }""")
        val response = """{ "a": ["b", "a", "c", "d"], "b": "two" }"""
        // It was right as a whole, and the order of now is another one.
        val right = course(1, order("b a c d"), "x")
        assertEquals(listOf(correct), recorded(response, right, course(2, order("a b c d"), "two")))
        // Every step was right in one of the two, and the order never was.
        val half = course(1, order("a b c d"), "x")
        assertEquals(listOf(nothing), recorded(response, half, course(2, order("b a d c"), "two")))
        // The version of a match is the same, because with another one it cannot be graded again.
        val pairs = """{ "a": ["b", "a"], "b": "two" }"""
        assertEquals(listOf(correct), recorded(pairs, course(1, match("b a"), "x"), course(1, match("a b"), "two")))
    }

    @Test
    fun outsideASetThePartsAreNotKept() {
        fun order(day: Int, steps: String) = version(day, """{ "type": "order", "steps": [$steps] }""")
        fun match(one: String, other: String) = version(1, """{ "type": "match", "pairs": [
            { "left": "l", "right": "$one" }, { "left": "m", "right": "$other" }] }""")
        fun gaps(one: String, other: String) =
            version(1, """{ "type": "gap-fill", "text": "[[1]] [[2]]", "gaps": [["$one"], ["$other"]] }""")
        val (before, after) = order(1, """"a", "b", "c", "d"""") to order(2, """"b", "a", "d", "c"""")
        assertEquals(listOf(nothing), recorded("""["b", "a", "c", "d"]""", before, after))
        val words = """["cat", "dog"]"""
        assertEquals(listOf(nothing), recorded("""["x", "x"]""", match("x", "y"), match("y", "x")))
        assertEquals(listOf(nothing), recorded(words, gaps("cat", "x"), gaps("x", "dog")))
    }

    /** What the course says now is not what was right then. */
    @Test
    fun appealingASetAsksWhatTheCourseSaysNow() {
        val device = Device("a", answersOfASet(1, "a" to "one", "b" to "x"))
        val answer = device.answer(Attempt(json(both)))
        device.open(answersOfASet(2, "a" to "x", "b" to "two"))
        device.appeal(answer, setOf("b"))
        assertEquals(CORRECT, device.resultOf(answer))
        assertEquals(listOf(false), device.grader.appeals(device.history.log("c")).map { it.isAcceptedNow })
    }

    @Test
    fun whatIsLeftAloneInASetStaysSo() {
        val first = answersOfASet(1, "a" to "one", "b" to "x")
        val swapped = answersOfASet(2, "a" to "x", "b" to "two")
        fun answered(change: (Fact.Answer) -> Fact.Answer = { it }) = Device("a", first).let { device ->
            device to device.answer(Attempt(json(both)), change = change)
        }
        fun Device.regraded() = run { open(swapped); regrade().let { it.asText() to it.notGraded } }
        val left = nothing to 0
        assertEquals(left, answered { it.copy(isBlank = true) }.first.regraded())
        assertEquals(left, answered { it.copy(version = "2027-01-03") }.first.regraded())
        val (corrected, answer) = answered()
        val reference = AnswerReference(answer.time, answer.order, answer.device)
        corrected.record(Fact.Amendment("x", reference, INCORRECT, "teacher"))
        assertEquals(left, corrected.regraded())
        val (undoing) = answered()
        undoing.open(swapped)
        val amendment = undoing.record(undoing.grader.regrade(undoing.calendar).amendments.single())
        undoing.record(Fact.Void(VoidTarget.OneEvent(amendment.reference)))
        assertEquals(left, undoing.regraded())
    }

    @Test
    fun whatWasGeneratedIsGeneratedAgain() {
        fun course(day: Int) = version(day, """{ "type": "generated", "generator": "sum", "parameters": 1 }""")
        fun sum(vararg answers: String) = Task.ShortAnswer(answers = answers.toList())
        val device = Device("a", course(1))
        val answer = device.answer(Attempt(JsonPrimitive("four"), generated = sum("4"))) {
            it.copy(inputs = json("""{ "a": 2, "b": 2 }"""))
        }
        device.open(course(2))
        assertEquals(1, device.regrade().notGraded)
        val seen = mutableListOf<JsonElement?>()
        val found = device.regrade { exercise, _, inputs ->
            seen += inputs
            assertEquals("x", exercise.id)
            sum("4", "four")
        }
        assertEquals(listOf("correct course"), found.asText())
        assertEquals(listOf<JsonElement?>(json("""{ "a": 2, "b": 2 }""")), seen)
        assertEquals(CORRECT, device.resultOf(answer))
        // In a set, each question has its own inputs.
        val sets = listOf(1, 2).map { day ->
            version(day, """{ "type": "question-set", "reading": "r", "passMark": 1, "questions": [
                { "id": "q", "type": "generated", "prompt": "?", "generator": "sum", "parameters": 1 }
            ] }""", """, "readings": [{ "id": "r", "title": "R", "passages": [] }]""")
        }
        val another = Device("b", sets[0])
        val questions = mapOf("q" to Supplied(generated = sum("4")))
        another.answer(Attempt(json("""{ "q": "four" }"""), questions = questions)) {
            it.copy(inputs = json("""{ "q": { "a": 2 } }"""))
        }
        another.open(sets[1])
        val again = another.regrade { _, question, inputs ->
            assertEquals("q" to json("""{ "a": 2 }"""), question to inputs)
            sum("4", "four")
        }
        assertEquals(listOf("correct course"), again.asText())
    }

    @Test
    fun itNeedsTheWholeHistory() {
        val device = Device("a", asking(1, "voiture"))
        device.answer("auto")
        val text = writeSnapshot(listOf(device.calendar), "")
        val quick = openSnapshot(text, "s", mapOf("c" to device.course.syllabus()))!!.calendars.getValue("c")
        assertFailsWith<WholeHistoryNeededException> { device.grader.regrade(quick) }
    }

    /**
     * Two devices that get the new course at different moments, answer, appeal, undo and grade again on their own. Once
     * they know the same, both end with the same results, nothing is worth less than it was, and there is nothing more
     * to record.
     */
    @Test
    fun twoDevicesEndWithTheSame() {
        val changed = tryAll(1..STUDIES, ::endWithTheSame)
        assertTrue(changed.sum() > STUDIES, "Only ${changed.sum()} results changed")
    }

    private val words = listOf("voiture", "auto", "voitur", "voitre", "voitrue", "autmobile", "automobile", "char", "")

    private fun Random.version(day: Int): Course {
        val accepted = (listOf("voiture") + words.filter { it != "" && nextInt(4) == 0 }).distinct()
        val others = (words - accepted.toSet() - "").filter { nextInt(5) == 0 }
        fun list(texts: List<String>) = texts.joinToString(prefix = "[", postfix = "]") { "\"$it\"" }
        val gaps = """"gaps": [${list(accepted)}, ${list(accepted.reversed())}]"""
        val more = if (others.isEmpty()) "" else """, "validButNotAsked": ${list(others)}"""
        return asking(day, *accepted.toTypedArray(), more = more, course = """, "exercises": [
            { "id": "g", "item": "x", "type": "gap-fill", "level": "recall", "prompt": "?",
              "text": "[[1]] [[2]]", $gaps }
        ]""")
    }

    private fun rank(result: AnswerResult) = when (result) {
        INCORRECT -> 0
        PARTIAL, NOT_ASKED -> 1
        else -> 2
    }

    /** Gives how many results are not the ones that were given at first. */
    private fun endWithTheSame(seed: Int): Int = with(Random(seed)) {
        val versions = List(3) { version(it + 1) }
        val devices = listOf("a", "b").map { Device(it, versions[0]) }
        val appealed = mutableMapOf<String, AnswerResult>()
        val undone = mutableSetOf<String>()
        fun nameOf(answer: AnswerReference) = "${answer.device} ${answer.time}"
        repeat(nextInt(10, 40)) {
            val device = devices.random(this)
            device.clock += nextLong(DAY)
            when (nextInt(10)) {
                in 0..4 -> {
                    val isGap = nextInt(3) == 0
                    val texts = List(2) { JsonPrimitive(words.random(this)) }
                    val response = if (isGap) json(texts.toString()) else JsonPrimitive(words.random(this))
                    val attempt = Attempt(response, hints = maxOf(0, nextInt(4) - 1), isDoubtful = nextInt(8) == 0)
                    device.answer(attempt, if (isGap) "g" else "x")
                }
                5 -> {
                    val answers = device.history.log("c").valid.filter { it.fact is Fact.Answer }
                    val answer = answers.randomOrNull(this) ?: return@repeat
                    val fact = device.grader.appeal(device.calendar, answer) ?: return@repeat
                    device.record(fact)
                    appealed[nameOf(fact.answer)] = fact.result
                }
                6 -> {
                    val own = device.history.log("c").valid.filter { (it.fact as? Fact.Amendment)?.by == BY_COURSE }
                    val amendment = own.randomOrNull(this) ?: return@repeat
                    device.record(Fact.Void(VoidTarget.OneEvent(amendment.reference)))
                    undone += nameOf((amendment.fact as Fact.Amendment).answer)
                }
                7 -> device.receive((devices - device).single())
                8 -> versions.getOrNull(versions.indexOf(device.course) + 1)?.let(device::open)
                else -> device.regrade()
            }
        }
        // Each one grades again on its own, before knowing what the other one did.
        for (device in devices) { device.open(versions.last()); device.clock += 50 * DAY }
        for (device in devices) device.regrade()
        for (device in devices) device.receive((devices - device).single())
        for (device in devices) {
            device.clock += 50 * DAY
            for (other in devices) device.receive(other)
            device.regrade()
        }
        for (device in devices) device.receive((devices - device).single())
        val (one, other) = devices.map { it.results() }
        assertEquals(one, other, "The results, with seed $seed")
        for (device in devices) {
            val left = device.grader.regrade(device.calendar).amendments
            assertEquals(emptyList(), left, "What is left to record, with seed $seed")
        }
        val given = devices[0].history.log("c").valid.filter { it.fact is Fact.Answer }
            .associate { "${it.device} ${it.time}" to it.fact as Fact.Answer }
        for ((name, answer) in given) {
            val now = one.getValue(name)
            assertTrue(rank(now) >= rank(answer.result), "$name was ${answer.result} and is $now, with seed $seed")
            appealed[name]?.let { assertTrue(rank(now) >= rank(it), "$name was appealed, with seed $seed") }
            if (name in undone || name in appealed) continue
            // Of several gaps that are better at once, nobody knows whether they changed places.
            val again = devices[0].grader.gradeAgain(answer, null)?.result ?: continue
            val best = if (isBetter(again, than = answer.result)) again else answer.result
            assertTrue(rank(now) >= rank(best), "$name could be $best and is $now, with seed $seed")
        }
        given.count { (name, answer) -> one.getValue(name) != answer.result }
    }
}
