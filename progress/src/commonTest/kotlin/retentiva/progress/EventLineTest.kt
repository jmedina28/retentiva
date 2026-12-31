/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/. */

package retentiva.progress

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.JsonUnquotedLiteral
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class EventLineTest {
    private fun read(line: String): Event = readEvent(line).run { assertNotNull(event, "$problem: $line") }

    private val answer = Fact.Answer("a", "a-1", 20833, AnswerResult.CORRECT)
    private fun lineOf(fact: Fact) = writeEvent(Event(1, fact))
    private fun answerWith(field: String) =
        """{"kind":"answer","time":1,"item":"a","exercise":"a-1","day":20833,"result":"correct",$field}"""

    @Test
    fun aDamagedLineSaysWhatIsWrong() = runCases("damaged-events.json") { case ->
        val reading = readEvent(case.text("line"))
        assertNull(reading.event)
        assertContains(assertNotNull(reading.problem), case.text("says"))
    }

    /** What this version does not know is kept, and goes back as it was. */
    @Test
    fun anEventFromANewerVersionIsNotLost() = runCases("newer-events.json") { case ->
        val event = read(case.text("line"))
        assertEquals(case.isTrue("isUnderstood"), event.fact !is Fact.Unknown)
        assertEquals(case.text("line"), writeEvent(event))
        assertEquals(event, read(writeEvent(event)))
    }

    @Test
    fun theSameEventWrittenInAnotherWayIsTheSame() = runCases("equivalent-events.json") { case ->
        assertEquals(case.text("written"), writeEvent(read(case.text("line"))))
    }

    @Test
    fun anUnknownKindKeepsWhatEveryEventHas() {
        val line = """{"kind":"badge","time":5,"order":9,"device":"d","badge":"x","origin":["i"],"skippable":true}"""
        val event = read(line)
        assertEquals(listOf(5L, 9L), listOf(event.time, event.order))
        assertEquals(listOf("d", "badge"), listOf(event.device, event.fact.kind))
        assertTrue(event.isSkippable)
        assertEquals(setOf("badge"), assertIs<Fact.Unknown>(event.fact).fields.keys)
        // It can therefore arrive in a file of another study, like any other event.
        val imported = event.copy(origin = event.origin + "j")
        assertEquals(line.replace("[\"i\"]", "[\"i\",\"j\"]"), writeEvent(imported))
    }

    @Test
    fun whatIsLeftOutHasItsUsualValue() {
        val event = read(answerWith("\"extra\":null"))
        assertEquals(Event(1, answer, extra = JsonNull), event)
        assertEquals(1, event.order)
        val fact = assertIs<Fact.Answer>(event.fact)
        assertEquals(SessionKind.DAILY, fact.session)
        assertTrue(fact.counts)
        assertNull(fact.due)
        assertNull(fact.knownTargetChange)
        // An explicit null is a value, and is not the same as leaving it out.
        assertEquals(JsonNull, (read(answerWith("\"response\":null")).fact as Fact.Answer).response)
        assertNull(fact.response)
    }

    @Test
    fun whatAnAppBuildsIsWrittenInOneWay() {
        val event = Event(
            time = 1_800_000_000_000,
            fact = answer.copy(
                response = JsonPrimitive("a \"b\"\n\u2028\\"),
                due = NEVER,
                targetRetention = 0.1 + 0.75,
                personalFactor = 1.0 / 3,
                knownTargetChange = 0,
            ),
            order = 1_800_000_000_001,
            device = "d",
            deviceType = DeviceType.PHONE,
        )
        val line = "{\"kind\":\"answer\",\"time\":1800000000000,\"order\":1800000000001,\"device\":\"d\"," +
            "\"deviceType\":\"phone\",\"item\":\"a\",\"exercise\":\"a-1\",\"day\":20833," +
            "\"response\":\"a \\\"b\\\"\\n\u2028\\\\\",\"result\":\"correct\",\"due\":\"never\"," +
            "\"targetRetention\":0.85,\"personalFactor\":0.333333,\"knownTargetChange\":0}"
        assertEquals(line, writeEvent(event))
        assertEquals(NEVER, (read(line).fact as Fact.Answer).due)
    }

    @Test
    fun aDecimalIsWrittenAndReadTheSameOnEveryPlatform() {
        val numbers = mapOf(
            0.85 to "0.85", 0.5 to "0.5", 1.0 to "1", 0.000001 to "0.000001", 0.0000005 to "0.000001",
            999.9999994 to "999.999999", 1000.0 to "1000", 2.675 to "2.675", 1.1000004 to "1.1",
            1.0000005 to "1.000001", 0.1 + 0.2 to "0.3",
        )
        for ((number, text) in numbers) {
            val line = lineOf(answer.copy(personalFactor = number))
            assertContains(line, "\"personalFactor\":$text}")
            assertEquals(text.toDouble(), (read(line).fact as Fact.Answer).personalFactor, text)
        }
        // Every number of six decimals is the closest one to its text, whoever reads it.
        for (n in 1..999_999 step 7) {
            val text = "0." + n.toString().padStart(6, '0').trimEnd('0')
            assertEquals(text.toDouble(), Factor.read(JsonUnquotedLiteral(text)))
            assertEquals(text, buildString { Factor.write(text.toDouble(), this) })
        }
        val large = 999_999.999999
        assertEquals("999999.999999", buildString { Stability.write(large, this) })
        assertEquals(large, Stability.read(JsonUnquotedLiteral("999999.999999")))
    }

    /** It could not be read again, so whoever calls finds out before saving it. */
    @Test
    fun whatCouldNotBeReadAgainIsNotWritten() {
        val deep = (1..200).fold<Int, JsonElement>(JsonNull) { inside, _ -> JsonArray(listOf(inside)) }
        fun fields(count: Int) = JsonObject((1..count).associate { "f$it" to JsonNull })
        val reference = AnswerReference(1)
        fun referenceTo(subject: JsonObject) =
            Fact.Void(VoidTarget.OneEvent(EventReference("answer", 1, subject = subject)))
        val wrong = mapOf(
            "an empty item" to answer.copy(item = ""),
            "half a character in an item" to answer.copy(item = HALF_A_CHARACTER),
            "a day that does not exist" to answer.copy(day = NEVER),
            "a due date that does not exist" to answer.copy(due = NEVER - 1),
            "negative milliseconds" to answer.copy(milliseconds = -1),
            "negative hints" to answer.copy(hints = -1),
            "a target retention that is rounded to 1" to answer.copy(targetRetention = 0.9999996),
            "a target retention that is not a number" to answer.copy(targetRetention = Double.NaN),
            "an infinite factor" to answer.copy(personalFactor = Double.POSITIVE_INFINITY),
            "a factor that is rounded to 0" to answer.copy(personalFactor = 0.0000001),
            "a response that is not a number" to answer.copy(response = JsonPrimitive(Double.NaN)),
            "a response that is not JSON" to answer.copy(response = JsonUnquotedLiteral("a\nb")),
            "an empty response without quotation marks" to answer.copy(response = JsonUnquotedLiteral("")),
            "too many lists inside one another" to answer.copy(response = deep),
            "too many fields" to answer.copy(inputs = fields(1001)),
            "half a character in a name" to answer.copy(inputs = JsonObject(mapOf(HALF_A_CHARACTER to JsonNull))),
            "too many parts" to answer.copy(parts = (1..1001).associate { "$it" to AnswerResult.CORRECT }),
            "half a character in the name of a part" to
                answer.copy(parts = mapOf(HALF_A_CHARACTER to AnswerResult.CORRECT)),
            "an order that is too large" to
                Fact.Amendment("a", reference.copy(order = Long.MAX_VALUE), AnswerResult.CORRECT),
            "a reference to an empty device" to Fact.Amendment("a", reference.copy(device = ""), AnswerResult.CORRECT),
            "a reference to an empty checksum" to
                Fact.Amendment("a", reference.copy(checksum = ""), AnswerResult.CORRECT),
            "an empty range" to Fact.Void(VoidTarget.Range(null, 2L..1L, 1L..2L)),
            "a range of times that do not exist" to Fact.Void(VoidTarget.Range(null, 1L..2L, 1L..Long.MAX_VALUE)),
            "a range of an empty device" to Fact.Void(VoidTarget.Range("", 1L..2L, 1L..2L)),
            "a reference to an empty kind" to Fact.Void(VoidTarget.OneEvent(EventReference("", 1))),
            "a reference with a field twice" to referenceTo(JsonObject(mapOf("time" to JsonNull))),
            "a reference with too many fields" to referenceTo(fields(998)),
            "a reset of nothing" to Fact.Reset(emptyList()),
            "a target retention in percent" to Fact.Setting("targetRetention", JsonPrimitive(85)),
            "a setting of an app without a dot" to Fact.Setting("speed", JsonPrimitive(3)),
            "a stability without a difficulty" to Fact.Baseline("a", 1, 1, 1, stability = 1.0),
            "a period backwards" to Fact.Summary(2, 1),
            "an empty kind" to Fact.Unknown("", NO_FIELDS),
            "an unknown kind with a field twice" to Fact.Unknown("badge", JsonObject(mapOf("time" to JsonNull))),
            "an unknown kind with its kind twice" to Fact.Unknown("badge", JsonObject(mapOf("kind" to JsonNull))),
            "an unknown kind with too many fields" to Fact.Unknown("badge", fields(999)),
        )
        for ((what, fact) in wrong) assertFailsWith<IllegalArgumentException>(what) { lineOf(fact) }
        for (event in listOf(
            Event(Long.MAX_VALUE, answer),
            Event(1, answer, order = Long.MIN_VALUE),
            Event(1, answer, device = ""),
            Event(1, answer, origin = listOf("")),
            Event(1, answer, extra = deep),
            Event(1, answer, unknownFields = JsonObject(mapOf("item" to JsonNull))),
            Event(1, answer, unknownFields = JsonObject(mapOf("new" to deep))),
            Event(1, answer, unknownFields = JsonObject(mapOf(HALF_A_CHARACTER to JsonNull))),
            Event(1, answer, unknownFields = fields(995)),
            Event(1, Fact.Unknown("badge", NO_FIELDS), unknownFields = fields(1)),
        )) assertFailsWith<IllegalArgumentException>("$event") { writeEvent(event) }
        // At the limit, it can be written and read.
        val inside = (deep as JsonArray).single()
        for (fact in listOf(
            answer.copy(response = inside),
            answer.copy(inputs = fields(1000)),
            answer.copy(parts = (1..1000).associate { "$it" to AnswerResult.CORRECT }),
            Fact.Unknown("badge", fields(998)),
            referenceTo(fields(996)),
        )) assertEquals(fact, read(lineOf(fact)).fact)
        val event = Event(1, answer, unknownFields = fields(994))
        assertEquals(event, read(writeEvent(event)))
    }

    /** An answer is not lost because a keyboard cut an emoji in two. */
    @Test
    fun halfACharacterInWhatTheLearnerWroteIsReplaced() {
        val line = lineOf(answer.copy(response = JsonPrimitive("a${HALF_A_CHARACTER}b\uD83D\uDE00")))
        assertContains(line, "\"response\":\"a\uFFFDb\uD83D\uDE00\"")
        assertEquals("a\uFFFDb\uD83D\uDE00", (read(line).fact as Fact.Answer).response.asText)
        assertContains(lineOf(Fact.Withdrawal("a-1", reason = HALF_A_CHARACTER)), "\"reason\":\"\uFFFD\"")
    }

    @Test
    fun aSettingHasItsOwnType() {
        val target = Fact.Setting.targetRetention(0.9, section = "words")
        val line = """{"kind":"setting","time":1,"name":"targetRetention","value":0.9,"section":"words"}"""
        assertEquals(line, lineOf(target))
        assertEquals(0.9, (read(lineOf(target)).fact as Fact.Setting).targetRetention)
        assertNull(target.dailyMinutes)
        assertNull(Fact.Setting.targetRetention(null).targetRetention)
        assertFailsWith<IllegalArgumentException> { Fact.Setting.targetRetention(90.0) }
        val minutes = listOf(30, 30, 30, 30, 30, 60, 0)
        assertEquals(minutes, (read(lineOf(Fact.Setting.dailyMinutes(minutes))).fact as Fact.Setting).dailyMinutes)
        assertEquals(List(7) { 20 }, Fact.Setting("dailyMinutes", JsonPrimitive(20)).dailyMinutes)
        assertFailsWith<IllegalArgumentException> { Fact.Setting.dailyMinutes(listOf(30)) }
    }

    @Test
    fun theSettingsOfThePlanHaveTheirOwnTypes() {
        fun saved(setting: Fact.Setting) = read(lineOf(setting)).fact as Fact.Setting
        assertEquals(20_900, saved(Fact.Setting.examDate(20_900)).examDate)
        assertEquals(false, saved(Fact.Setting.studied(false, section = "words")).studied)
        assertEquals("words", saved(Fact.Setting.studied(false, section = "words")).section)
        assertEquals(3, saved(Fact.Setting.leastPriority(3)).leastPriority)
        assertEquals(listOf("b", "a"), saved(Fact.Setting.sectionOrder(listOf("b", "a"))).sectionOrder)
        assertEquals(false, saved(Fact.Setting.limitNewMaterial(false)).limitNewMaterial)
        val changes = mapOf(
            "letter" to ActivityChange(perWeek = 2, fixed = false),
            "words" to ActivityChange("learn", listOf("a", "b"), count = 5, minutes = 10, perWeek = 0),
            "nothing" to ActivityChange(),
        )
        assertEquals(changes, saved(Fact.Setting.planChanges(changes)).planChanges)
        for (before in listOf(EarlierTarget(0.9), EarlierTarget(null))) {
            val setting = saved(Fact.Setting.targetAfterCatchingUp(before, "words"))
            assertEquals(before, setting.targetAfterCatchingUp)
            assertNull(setting.targetRetention)
        }
        val nothing = listOf(
            Fact.Setting.targetAfterCatchingUp(null), Fact.Setting.examDate(null),
            Fact.Setting.studied(null), Fact.Setting.leastPriority(null),
            Fact.Setting.sectionOrder(null), Fact.Setting.planChanges(null),
            Fact.Setting.limitNewMaterial(null),
        )
        for (setting in nothing) assertNull(saved(setting).value, setting.name)
        // Each one only has the value of its own.
        assertNull(Fact.Setting.examDate(3).leastPriority)
        assertNull(Fact.Setting.studied(true).limitNewMaterial)
    }

    /** As in any other field, the line is then damaged, unless a newer version could have written it. */
    @Test
    fun aSettingHasNoValueOfAnotherKind() {
        fun given(name: String, value: String) =
            readEvent("""{"kind":"setting","time":1,"name":"$name","value":$value}""").event?.fact
        val wrong = mapOf(
            "examDate" to listOf("20900.5", "\"2027-06-01\"", "100000001"),
            "leastPriority" to listOf("0", "4", "\"3\""),
            "studied" to listOf("0", "\"true\""),
            "limitNewMaterial" to listOf("null"),
            "targetAfterCatchingUp" to listOf("0.4", "\"none\"", "90"),
            "sectionOrder" to listOf("\"a\"", "[1]", "[\"\"]"),
            "planChanges" to listOf(
                "[]", """{"a":1}""", """{"a":{"action":1}}""", """{"a":{"count":0}}""", """{"a":{"minutes":"5"}}""",
                """{"a":{"fixed":1}}""", """{"a":{"from":"b"}}""", """{"a":{"perWeek":8,"times":1,"count":-1}}""",
            ),
        )
        for ((name, values) in wrong) for (value in values) assertNull(given(name, value), "$name $value")
        val newer = listOf("""{"a":{"times":1}}""", """{"a":{"action":"read","count":2}}""")
        for (value in newer) assertIs<Fact.Unknown>(given("planChanges", value), value)
        assertFailsWith<IllegalArgumentException> { Fact.Setting.planChanges(mapOf("a" to ActivityChange(count = 0))) }
        assertFailsWith<IllegalArgumentException> { lineOf(Fact.Setting("leastPriority", JsonPrimitive(4))) }
    }

    /** A void names an event with its reference, so saving the event cannot change it. */
    @Test
    fun aReferenceTellsEachEventFromTheOthers() {
        val events = readProgress(COMPLETE).logs.flatMap { it.events }
        val references = events.map { it.reference }
        assertEquals(events.size, references.toSet().size)
        for ((event, reference) in events.zip(references)) {
            assertEquals(reference, read(writeEvent(event)).reference)
            val void = Fact.Void(VoidTarget.OneEvent(reference))
            assertEquals(void, read(lineOf(void)).fact)
        }
        fun aboutOf(fact: Fact) = Event(1, fact, device = "a").reference.subject.toString()
        assertEquals("""{"item":"a"}""", aboutOf(answer))
        assertEquals("""{"name":"targetRetention","section":"s"}""", aboutOf(Fact.Setting.targetRetention(0.9, "s")))
        assertEquals("{}", aboutOf(Fact.Reset(listOf("a"))))
        assertEquals("""{"from":1,"to":2}""", aboutOf(Fact.Summary(1, 2, answers = 3)))
        assertEquals("""{"import":"x"}""", aboutOf(Fact.Void(VoidTarget.WholeImport("x"))))
        assertEquals("""{"item":"a","through":2}""", aboutOf(Fact.Baseline("a", 1, 2, 3)))
    }

    /** An older program can undo what it does not understand, and a newer one has to know what was undone. */
    @Test
    fun whatIsNotUnderstoodIsNamedAsWhoeverUnderstandsItWould() {
        fun about(line: String) = read(line).reference.subject.toString()
        val newer = writeEvent(Event(1, answer)).replace("\"correct\"", "\"almost\"")
        assertIs<Fact.Unknown>(read(newer).fact)
        assertEquals("""{"item":"a"}""", about(newer))
        val badge = """{"kind":"badge","time":1,"badge":"x","level":3,"extra":1}"""
        assertEquals("""{"badge":"x","level":3}""", about(badge))
        assertEquals("""{"section":"words"}""", about("""{"kind":"void","time":1,"section":"words"}"""))
    }
}
