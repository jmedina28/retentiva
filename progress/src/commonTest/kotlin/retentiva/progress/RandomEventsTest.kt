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
import kotlin.random.Random
import kotlin.random.nextInt
import kotlin.random.nextLong
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Histories made up at random, always the same ones. */
class RandomEventsTest {
    private val random = Random(2027)

    private fun chance(probability: Double) = random.nextDouble() < probability
    private fun <T> maybe(make: () -> T): T? = if (chance(0.5)) make() else null
    private fun <T> list(sizes: IntRange, make: () -> T): List<T> = List(random.nextInt(sizes)) { make() }

    /** Characters that are usual, that have to be escaped, that take two or more bytes, and that are treacherous. */
    private val characters =
        "abcABC019 _-/.:,'\"\\\n\r\t\b\u000C\u0000\u0001\u001F\u007F\u0085\u00A0éñß€中" +
            "\u2028\u2029\uFEFF\uFFFD\uD7FF\uE000"

    private fun text(sizes: IntRange = 0..12): String =
        list(sizes) { if (chance(0.05)) "\uD83D\uDE00" else "${characters.random(random)}" }.joinToString("")

    private fun identifier() = text(1..8)

    private fun json(depth: Int = 0): JsonElement = when (random.nextInt(if (depth < 3) 7 else 5)) {
        0 -> JsonNull
        1 -> JsonPrimitive(random.nextBoolean())
        2 -> JsonPrimitive(random.nextInt())
        3 -> JsonUnquotedLiteral(listOf("-0", "1.50", "1e400", "-2E-7", "12345678901234567890").random(random))
        4 -> JsonPrimitive(text())
        5 -> JsonArray(list(0..3) { json(depth + 1) })
        else -> JsonObject(list(0..3) { text() to json(depth + 1) }.toMap())
    }

    private fun day() = if (chance(0.05)) random.nextInt(-100_000_000..100_000_000) else random.nextInt(20_000..22_000)
    private fun due() = if (chance(0.05)) NEVER else day()
    private fun time() =
        if (chance(0.05)) random.nextLong(-8_640_000_000_000_000..8_640_000_000_000_000)
        else random.nextLong(1_800_000_000_000..1_900_000_000_000)

    private fun order() =
        if (chance(0.05)) random.nextLong(-9_007_199_254_740_991..9_007_199_254_740_991) else time()

    private fun amount() = if (chance(0.05)) 9_007_199_254_740_991 else random.nextLong(0..100_000L)
    private fun count() = if (chance(0.05)) Int.MAX_VALUE else random.nextInt(0..50)
    private fun result() = AnswerResult.entries.random(random)

    /** With six decimals at most, because the others are rounded when they are written. */
    private fun decimal(millionths: LongRange) = random.nextLong(millionths) / 1e6
    private fun retention() = decimal(500_000L..999_999L)
    private fun factor() = decimal(1L..1_000_000_000L)

    private fun fact(): Fact = when (random.nextInt(18)) {
        0 -> Fact.Introduction(identifier(), day(), maybe(::identifier), maybe(::amount), maybe(::order))
        1 -> Fact.Reading(identifier(), day(), maybe(::identifier), maybe(::amount), maybe(::order))
        2 -> Fact.Activity(identifier(), day(), maybe(::identifier), maybe(::amount), random.nextBoolean())
        3 -> Fact.Amendment(
            identifier(),
            AnswerReference(time(), order(), maybe(::identifier), maybe(::identifier)),
            result(),
            maybe(::text),
            maybe { list(1..4, ::identifier) },
            maybe(::identifier),
            maybe(::identifier),
        )
        4 -> Fact.Void(
            when (random.nextInt(3)) {
                0 -> VoidTarget.OneEvent(event().reference)
                1 -> VoidTarget.WholeImport(identifier())
                else -> {
                    val (first, last) = listOf(order(), order()).sorted()
                    val (from, to) = listOf(time(), time()).sorted()
                    VoidTarget.Range(maybe(::identifier), first..last, from..to)
                }
            },
        )
        5 -> Fact.Withdrawal(identifier(), maybe(::text), maybe(::identifier))
        6 -> Fact.Reset(list(1..4, ::identifier), maybe(::identifier), maybe(::order))
        7 -> Fact.Exclusion(identifier(), random.nextBoolean(), maybe(::order))
        8 -> Fact.Advance(identifier(), day(), maybe(::text), maybe(::identifier), maybe(::order))
        9 -> Fact.Setting.targetRetention(maybe(::retention), maybe(::identifier)).copy(knownChange = maybe(::order))
        10 -> planSetting()
        11 -> Fact.Setting("app." + text(), maybe(::json), maybe(::identifier))
        12 -> Fact.Import(
            identifier(),
            day(),
            maybe(::text),
            maybe(::identifier),
            maybe { list(0..3) { text() to count() }.toMap() },
        )
        13 -> baseline()
        14 -> Fact.PriorAnswer(
            identifier(),
            day(),
            result(),
            maybe(::identifier),
            maybe(::amount),
            maybe { decimal(0L..1_000_000L) },
        )
        15 -> {
            val (from, to) = listOf(day(), day()).sorted()
            Fact.Summary(from, to, maybe(::count), maybe(::amount), maybe(::count), maybe(::count), maybe(::count))
        }
        16 -> Fact.Unknown("new-${identifier()}", newFields())
        else -> answer()
    }

    private fun planSetting(): Fact.Setting = when (random.nextInt(8)) {
        0 -> Fact.Setting.dailyMinutes(List(7) { random.nextInt(0..1440) })
        1 -> Fact.Setting.examDate(maybe(::day))
        2 -> Fact.Setting.studied(maybe { random.nextBoolean() }, maybe(::identifier))
        3 -> Fact.Setting.leastPriority(maybe { random.nextInt(1..3) })
        4 -> Fact.Setting.sectionOrder(maybe { list(0..4, ::identifier) })
        5 -> Fact.Setting.limitNewMaterial(maybe { random.nextBoolean() })
        6 -> Fact.Setting.targetAfterCatchingUp(maybe { EarlierTarget(maybe(::retention)) }, maybe(::identifier))
        else -> Fact.Setting.planChanges(maybe { list(0..3) { identifier() to change() }.toMap() })
    }

    private fun change() = ActivityChange(
        maybe { listOf("review", "learn", "practice", "external").random(random) },
        maybe { list(0..3, ::identifier) },
        maybe { random.nextInt(1..9) },
        maybe { random.nextInt(1..90) },
        maybe { random.nextInt(0..7) },
        maybe { random.nextBoolean() },
    )

    private fun newFields() = JsonObject(list(0..3) { "new " + text() to json() }.toMap())

    private fun answer() = Fact.Answer(
        item = identifier(),
        exercise = identifier(),
        day = day(),
        result = result(),
        version = maybe(::identifier),
        inputs = maybe(::json),
        response = maybe(::json),
        isBlank = chance(0.2),
        parts = maybe { list(0..5) { text() to result() }.toMap() },
        assessment = maybe { SelfAssessment(random.nextBoolean(), Effort.entries.random(random)) },
        milliseconds = maybe(::amount),
        session = SessionKind.entries.random(random),
        sessionStart = maybe(::time),
        exam = maybe(::identifier),
        isRepeat = chance(0.2),
        isDoubtful = chance(0.2),
        hints = if (chance(0.8)) 0 else count(),
        lookedAtText = chance(0.2),
        counts = chance(0.8),
        due = maybe(::due),
        unbalancedDue = maybe(::day),
        engine = maybe(::identifier),
        model = maybe(::identifier),
        targetRetention = maybe(::retention),
        personalFactor = maybe(::factor),
        fingerprint = maybe(::identifier),
        knownTargetChange = maybe(::order),
        knownReset = maybe(::order),
    )

    private fun baseline(): Fact.Baseline {
        val hasMemory = random.nextBoolean()
        return Fact.Baseline(
            item = identifier(),
            day = day(),
            through = order(),
            due = due(),
            version = maybe(::identifier),
            practiceThrough = maybe(::order),
            stability = if (hasMemory) decimal(1L..1_000_000_000_000L) else null,
            difficulty = if (hasMemory) decimal(0L..10_000_000L) else null,
            model = maybe(::identifier),
            targetRetention = maybe(::retention),
            personalFactor = maybe(::factor),
            step = maybe { count() + 1 }?.takeIf { it > 0 },
            isMastered = random.nextBoolean(),
            isFailing = random.nextBoolean(),
            successes = count(),
            failures = count(),
            firstSeen = maybe(::day),
        )
    }

    private fun event(): Event {
        val time = time()
        val fact = fact()
        return Event(
            time = time,
            fact = fact,
            order = if (chance(0.8)) time else order(),
            device = maybe(::identifier),
            deviceType = maybe { listOf(DeviceType.PHONE, DeviceType.COMPUTER, text()).random(random) },
            origin = if (chance(0.8)) emptyList() else list(1..3, ::identifier),
            isSkippable = chance(0.1),
            extra = if (chance(0.2)) json() else null,
            unknownFields = if (fact is Fact.Unknown || chance(0.9)) NO_FIELDS else newFields(),
        )
    }

    /** Nothing is lost by saving it, whatever it is. And what is written is the same text on every platform. */
    @Test
    fun whatIsWrittenIsReadAgain() {
        val events = List(4000) { event() }
        val kinds = events.map { if (it.fact is Fact.Unknown) "unknown" else it.fact.kind }.toSet()
        assertEquals(SHAPES.keys + "unknown", kinds)
        for (event in events) {
            val line = writeEvent(event)
            assertTrue('\n' !in line, line)
            val reading = readEvent(line)
            assertEquals(event, reading.event, "${reading.problem}: $line")
            assertEquals(line, writeEvent(reading.event!!))
            assertEquals(event.reference, reading.event.reference)
        }
        val logs = events.chunked(1000).mapIndexed { n, own -> EventLog(LogHeader("s", "c$n"), own) }
        val text = writeProgress(logs)
        val reading = readProgress(text)
        assertEquals(emptyList(), reading.problems)
        assertEquals(logs, reading.logs.map { EventLog(it.header!!, it.events) })
        assertEquals("15d3d2d7", Checksum().apply { addLine(text) }.toString())
    }

    /** Lines with something changed at random are read or reported, and those that are read can be written. */
    @Test
    fun aLineChangedAtRandomNeverStopsTheReading() {
        val pieces =
            listOf("{", "}", "[", "]", "\"", ",", ":", "\\", "null", "-", "0", "1e9", ".", "\u0000", "\\ud83d", "é")
        var read = 0
        repeat(20_000) {
            val line = StringBuilder(writeEvent(event()))
            repeat(random.nextInt(1..3)) {
                val from = random.nextInt(line.length)
                val to = minOf(line.length, from + random.nextInt(0..3))
                val changed = line.toString().replaceRange(from, to, pieces.random(random))
                line.clear().append(changed)
            }
            val event = readEvent(line.toString()).event ?: return@repeat
            read++
            assertEquals(event, readEvent(writeEvent(event)).event, "$line")
        }
        assertTrue(read in 1000..19_000, "$read")
    }
}
