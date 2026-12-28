/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/. */

package retentiva.progress

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.JsonUnquotedLiteral
import retentiva.textmap.EngineInternal
import kotlin.math.absoluteValue
import kotlin.math.floor

/** What a field accepts and how it is written. [expected] completes the sentence "It must be...". */
internal abstract class FieldType<T : Any>(val expected: String) {
    /** `null` if the value is not one of these. */
    abstract fun read(value: JsonElement): T?

    /** Whether a value that cannot be read may come from a newer version of the format, and is not damaged. */
    open fun isFromNewer(value: JsonElement): Boolean = false

    /** Whether [read] would give the same value after writing it. */
    abstract fun accepts(value: T): Boolean

    abstract fun write(value: T, to: StringBuilder)
}

private val JsonElement.asText: String? get() = (this as? JsonPrimitive)?.takeIf { it.isString }?.content

/** What is written without quotation marks: a number, true, false or null. */
private val JsonElement.asLiteral: String? get() = (this as? JsonPrimitive)?.takeIf { !it.isString }?.content

internal object Text : FieldType<String>("text") {
    override fun read(value: JsonElement) = value.asText
    override fun accepts(value: String) = true
    override fun write(value: String, to: StringBuilder) = to.appendQuoted(value)
}

internal object Identifier : FieldType<String>("text that is not empty") {
    override fun read(value: JsonElement) = value.asText?.takeIf { it.isNotEmpty() }
    // Another character in place of half of one would make it another identifier.
    override fun accepts(value: String) = value.isNotEmpty() && value.hasWholeCharacters()
    override fun write(value: String, to: StringBuilder) = to.appendQuoted(value)
}

internal object AnyJson : FieldType<JsonElement>(
    "JSON that can be read again, with at most 1000 fields in an object and 200 objects and lists inside one another",
) {
    override fun read(value: JsonElement) = value
    override fun accepts(value: JsonElement) = value.canBeRead(depth = 1)
    override fun write(value: JsonElement, to: StringBuilder) = to.appendJson(value)
}

internal object Flag : FieldType<Boolean>("true or false, without quotation marks") {
    override fun read(value: JsonElement) = when (value.asLiteral) {
        "true" -> true
        "false" -> false
        else -> null
    }

    override fun accepts(value: Boolean) = true
    override fun write(value: Boolean, to: StringBuilder) { to.append(value) }
}

/** The largest number up to which JavaScript tells every whole number from the next one. */
private const val LARGEST_WHOLE = 9_007_199_254_740_991

internal const val LARGEST_ORDER: Long = LARGEST_WHOLE

/** A whole number, written without decimals or exponent. */
internal class Whole(private val least: Long, private val most: Long, expected: String = "a whole number") :
    FieldType<Long>("$expected from $least to $most") {
    override fun read(value: JsonElement) = value.asLiteral?.let(::wholeNumber)?.takeIf(::accepts)
    override fun accepts(value: Long) = value in least..most
    override fun write(value: Long, to: StringBuilder) { to.append(value) }

    companion object {
        const val LATEST_TIME = 8_640_000_000_000_000

        /** The times that a JavaScript date can hold. */
        val TIME = Whole(-LATEST_TIME, LATEST_TIME, "a time in milliseconds,")
        val ORDER = Whole(-LARGEST_WHOLE, LARGEST_WHOLE)
        val AMOUNT = Whole(0, LARGEST_WHOLE)
    }
}

/** A whole number that fits in an `Int`. */
internal class SmallWhole(private val least: Int, private val most: Int, expected: String = "a whole number") :
    FieldType<Int>("$expected from $least to $most") {
    override fun read(value: JsonElement) =
        value.asLiteral?.let(::wholeNumber)?.takeIf { it in least.toLong()..most.toLong() }?.toInt()

    override fun accepts(value: Int) = value in least..most
    override fun write(value: Int, to: StringBuilder) { to.append(value) }

    companion object {
        private const val LAST_DAY = 100_000_000
        val DAY = SmallWhole(-LAST_DAY, LAST_DAY, "a day, in days since 1970,")
        val COUNT = SmallWhole(0, Int.MAX_VALUE)
        val POSITION = SmallWhole(1, Int.MAX_VALUE)
        val MINUTES_OF_A_DAY = SmallWhole(0, 24 * 60)
    }
}

/** A day, or never. */
internal object DueDay : FieldType<Int>("${SmallWhole.DAY.expected}, or \"never\"") {
    private const val WRITTEN = "never"
    override fun read(value: JsonElement) = if (value.asText == WRITTEN) NEVER else SmallWhole.DAY.read(value)
    override fun isFromNewer(value: JsonElement) = value.asText != null
    override fun accepts(value: Int) = value == NEVER || SmallWhole.DAY.accepts(value)
    override fun write(value: Int, to: StringBuilder) =
        if (value == NEVER) to.appendQuoted(WRITTEN) else SmallWhole.DAY.write(value, to)
}

private const val MOST_DIGITS = 16
private const val DECIMAL_PLACES = 6
private const val MILLION = 1_000_000

/** The number that a JSON number is, if it is whole and not too large. Some platforms accept more than JSON does. */
private fun wholeNumber(text: String): Long? {
    val from = if (text.startsWith('-')) 1 else 0
    // Zero has no sign.
    if (text.length - from !in 1..MOST_DIGITS || from == 1 && text[1] == '0') return null
    // In JavaScript, a `Double` is much faster than a `Long`, and it is exact up to the largest number of the format.
    var number = 0.0
    for (n in from until text.length) {
        if (text[n] !in '0'..'9') return null
        number = number * 10 + (text[n] - '0')
    }
    return (if (from == 1) -number else number).toLong()
}

/**
 * A number with at most six decimals. The limits are in millionths.
 *
 * It is converted here because no platform does it like the others. Two whole numbers and one division give the same
 * result on all of them, and it is the closest one to what is written.
 */
internal class Decimal(private val least: Long, private val most: Long, expected: String) :
    FieldType<Double>("$expected, with at most six decimals, no zeros at the end and no exponent") {
    override fun read(value: JsonElement) =
        value.asLiteral?.let(::millionths)?.takeIf { it in least..most }?.let { it.toDouble() / MILLION }

    // An amount that is not a number is not within any limits.
    override fun accepts(value: Double) = value.absoluteValue <= LARGEST && round(value) in least..most

    override fun write(value: Double, to: StringBuilder) {
        val rounded = round(value)
        if (rounded < 0) to.append('-')
        val all = rounded.absoluteValue
        to.append(all / MILLION)
        val decimals = (all % MILLION).toString().padStart(DECIMAL_PLACES, '0').trimEnd('0')
        if (decimals.isNotEmpty()) to.append('.').append(decimals)
    }

    fun asJson(value: Double): JsonElement {
        require(accepts(value)) { "It must be $expected" }
        return JsonUnquotedLiteral(buildString { write(value, this) })
    }

    private fun round(value: Double): Long = floor(value * MILLION + 0.5).toLong()

    private fun millionths(text: String): Long? {
        val point = text.indexOf('.')
        if (point < 0) return wholeNumber(text)?.takeIf { it.absoluteValue <= LARGEST }?.times(MILLION)
        val decimals = text.length - point - 1
        if (decimals !in 1..DECIMAL_PLACES || text.endsWith('0')) return null
        val whole = wholeNumber(text.substring(0, point))?.takeIf { it.absoluteValue <= LARGEST } ?: return null
        var rest = 0
        for (n in point + 1 until text.length) {
            if (text[n] !in '0'..'9') return null
            rest = rest * 10 + (text[n] - '0')
        }
        repeat(DECIMAL_PLACES - decimals) { rest *= 10 }
        return if (text.startsWith('-')) whole * MILLION - rest else whole * MILLION + rest
    }

    private companion object {
        const val LARGEST = 1_000_000_000
    }
}

/** A decimal as it is written in the files. */
@EngineInternal
fun decimalText(value: Double): String = buildString { Stability.write(value, this) }

/** A number as it will be read: with six decimals at most. */
@EngineInternal
fun rounded(value: Double): Double = decimalText(value).let { Difficulty.read(JsonUnquotedLiteral(it))!! }

/** A probability of recall that a learner can ask for: 0.85, not 85. */
internal val TargetRetention = Decimal(500_000, 999_999, "at least 0.5 and below 1")

/** The value of the setting `targetAfterCatchingUp`: a target, or that there was none before. */
internal object EarlierTargetValue :
    FieldType<EarlierTarget>("a target, as in \"targetRetention\", or \"default\" if there was none") {
    private const val DEFAULT = "default"

    override fun read(value: JsonElement): EarlierTarget? =
        if (value.asText == DEFAULT) EarlierTarget(null) else TargetRetention.read(value)?.let(::EarlierTarget)

    override fun accepts(value: EarlierTarget) = value.target == null || TargetRetention.accepts(value.target)
    override fun write(value: EarlierTarget, to: StringBuilder) =
        if (value.target == null) to.appendQuoted(DEFAULT) else TargetRetention.write(value.target, to)

    fun asJson(value: EarlierTarget): JsonElement =
        if (value.target == null) JsonPrimitive(DEFAULT) else TargetRetention.asJson(value.target)
}
internal val Probability = Decimal(0, 1_000_000, "from 0 to 1")
internal val Factor = Decimal(1, 1_000_000_000, "above 0 and at most 1000")
internal val Stability = Decimal(1, 1_000_000_000_000, "above 0 and at most 1000000")
internal val Difficulty = Decimal(0, 1_000_000_000_000, "from 0 to 1000000")

/** One of a closed list. Another one may have been added in a newer version. */
internal class OneOf<T : Any>(private val values: List<T>, private val written: (T) -> String) :
    FieldType<T>("one of these: " + values.joinToString { "\"${written(it)}\"" }) {
    override fun read(value: JsonElement): T? {
        val text = value.asText ?: return null
        return values.firstOrNull { written(it) == text }
    }

    override fun isFromNewer(value: JsonElement) = value.asText != null
    override fun accepts(value: T) = true
    override fun write(value: T, to: StringBuilder) = to.appendQuoted(written(value))
}

internal val ResultValue = OneOf(AnswerResult.entries) { it.written }
internal val SessionValue = OneOf(SessionKind.entries) { it.written }
internal val EffortValue = OneOf(Effort.entries) { it.name.lowercase() }

internal class ListOf<T : Any>(private val type: FieldType<T>, private val sizes: IntRange, expected: String) :
    FieldType<List<T>>(expected) {
    override fun read(value: JsonElement): List<T>? {
        if (value !is JsonArray || value.size !in sizes) return null
        return value.map { type.read(it) ?: return null }
    }

    override fun accepts(value: List<T>) = value.size in sizes && value.all(type::accepts)
    override fun write(value: List<T>, to: StringBuilder) {
        to.append('[')
        value.forEachIndexed { n, one ->
            if (n > 0) to.append(',')
            type.write(one, to)
        }
        to.append(']')
    }
}

internal val Identifiers = ListOf(Identifier, 0..Int.MAX_VALUE, "a list of identifiers, none of them empty")
internal val SomeIdentifiers = ListOf(Identifier, 1..Int.MAX_VALUE, "a list of at least one identifier, none empty")

/** An object in which the names are not those of the format. */
internal class ByName<T : Any>(private val type: FieldType<T>) :
    FieldType<Map<String, T>>("an object with at most 1000 fields, and each value must be ${type.expected}") {
    override fun read(value: JsonElement): Map<String, T>? {
        if (value !is JsonObject) return null
        return NamedValues.of(value.keys.toList(), value.values.map { type.read(it) ?: return null })
    }

    override fun isFromNewer(value: JsonElement) =
        value is JsonObject && value.values.all { type.read(it) != null || type.isFromNewer(it) }

    override fun accepts(value: Map<String, T>) =
        value.size <= MOST_FIELDS && value.all { (name, one) -> name.hasWholeCharacters() && type.accepts(one) }

    override fun write(value: Map<String, T>, to: StringBuilder) {
        to.append('{')
        value.entries.forEachIndexed { n, (name, one) ->
            if (n > 0) to.append(',')
            to.appendQuoted(name)
            to.append(':')
            type.write(one, to)
        }
        to.append('}')
    }
}

/** From the first to the last, both included. */
internal class Interval(private val type: FieldType<Long>) :
    FieldType<LongRange>("a list with the first and the last, and each one must be ${type.expected}") {
    override fun read(value: JsonElement): LongRange? {
        if (value !is JsonArray || value.size != 2) return null
        val (first, last) = value.map { type.read(it) ?: return null }
        return (first..last).takeIf { first <= last }
    }

    override fun accepts(value: LongRange) = !value.isEmpty() && type.accepts(value.first) && type.accepts(value.last)
    override fun write(value: LongRange, to: StringBuilder) {
        to.append('[')
        type.write(value.first, to)
        to.append(',')
        type.write(value.last, to)
        to.append(']')
    }
}

/** Of an item: 1 for a detail, 2 for what is usual and 3 for what is essential. */
internal val Priority = SmallWhole(1, 3)

/** The value of the setting `planChanges`: for each activity, the fields that change. */
internal object PlanChanges : FieldType<Map<String, ActivityChange>>(
    "an object with the activities that change, and in each one only its \"action\", \"from\", \"count\", " +
        "\"minutes\", \"perWeek\" and \"fixed\", as in the course",
) {
    private val action = OneOf(listOf("review", "learn", "practice", "external")) { it }
    private val names = listOf("action", "from", "count", "minutes", "perWeek", "fixed")
    private val byName = ByName(AnyJson)

    override fun read(value: JsonElement): Map<String, ActivityChange>? {
        val all = byName.read(value) ?: return null
        return NamedValues.of(all.keys.toList(), all.values.map { readChange(it) ?: return null })
    }

    /** `null` if any of its fields is not one of these, or does not have a value of its kind. */
    private fun readChange(value: JsonElement): ActivityChange? {
        if (value !is JsonObject || value.keys.any { it !in names }) return null
        fun <T : Any> isWrong(name: String, type: FieldType<T>) = value[name]?.let { type.read(it) == null } ?: false
        val isAnyWrong = isWrong("action", action) || isWrong("from", Identifiers) || isWrong("fixed", Flag) ||
            isWrong("count", SmallWhole.POSITION) || isWrong("minutes", SmallWhole.POSITION) ||
            isWrong("perWeek", SmallWhole.COUNT)
        if (isAnyWrong) return null
        return ActivityChange(
            value["action"]?.let(action::read), value["from"]?.let(Identifiers::read),
            value["count"]?.let(SmallWhole.POSITION::read), value["minutes"]?.let(SmallWhole.POSITION::read),
            value["perWeek"]?.let(SmallWhole.COUNT::read), value["fixed"]?.let(Flag::read),
        )
    }

    /** A course can have more kinds of activity some day, and more fields in them. */
    override fun isFromNewer(value: JsonElement): Boolean = value is JsonObject && value.size <= MOST_FIELDS &&
        value.values.all { change ->
            if (change !is JsonObject) return@all false
            val own = change.filterKeys { it in names }
            val known = JsonObject(if (own["action"]?.asText == null) own else own - "action")
            readChange(known) != null
        }

    override fun accepts(value: Map<String, ActivityChange>) = read(jsonOf(value)) != null
    override fun write(value: Map<String, ActivityChange>, to: StringBuilder) = to.appendJson(jsonOf(value))

    private fun jsonOf(value: Map<String, ActivityChange>) = JsonObject(
        value.mapValues { (_, change) ->
            JsonObject(
                buildMap {
                    change.action?.let { put("action", JsonPrimitive(it)) }
                    change.from?.let { from -> put("from", JsonArray(from.map(::JsonPrimitive))) }
                    change.count?.let { put("count", JsonPrimitive(it)) }
                    change.minutes?.let { put("minutes", JsonPrimitive(it)) }
                    change.perWeek?.let { put("perWeek", JsonPrimitive(it)) }
                    change.fixed?.let { put("fixed", JsonPrimitive(it)) }
                },
            )
        },
    )

    fun asJson(value: Map<String, ActivityChange>): JsonElement {
        require(accepts(value)) { "It must be $expected" }
        return jsonOf(value)
    }
}

/** The value of the setting `dailyMinutes`: the same number for every day, or one for each, from Monday to Sunday. */
internal object DailyMinutes : FieldType<List<Int>>(
    "a number of minutes from 0 to 1440, or a list of seven, from Monday to Sunday",
) {
    private const val DAYS = 7
    private val everyDay = ListOf(SmallWhole.MINUTES_OF_A_DAY, DAYS..DAYS, expected)

    override fun read(value: JsonElement): List<Int>? =
        if (value is JsonArray) everyDay.read(value)
        else SmallWhole.MINUTES_OF_A_DAY.read(value)?.let { minutes -> List(DAYS) { minutes } }

    override fun accepts(value: List<Int>) = everyDay.accepts(value)
    override fun write(value: List<Int>, to: StringBuilder) = everyDay.write(value, to)

    fun asJson(value: List<Int>): JsonElement {
        require(accepts(value)) { "It must be $expected" }
        return JsonArray(value.map(::JsonPrimitive))
    }
}
