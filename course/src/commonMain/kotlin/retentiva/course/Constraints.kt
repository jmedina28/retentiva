/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/. */

package retentiva.course

import kotlinx.serialization.KSerializer
import kotlinx.serialization.SerialInfo
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.descriptors.PrimitiveKind
import kotlinx.serialization.descriptors.PrimitiveSerialDescriptor
import kotlinx.serialization.descriptors.SerialDescriptor
import kotlinx.serialization.descriptors.nullable
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder
import kotlinx.serialization.json.JsonDecoder
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonEncoder
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.JsonUnquotedLiteral
import kotlinx.serialization.json.contentOrNull

/*
 * What the format demands of a field beyond its type. Each constraint is written next to the field, in the classes of
 * the course, and [ShapeChecker] enforces it.
 */

/** A list that cannot be empty. Neither can the lists inside it. */
@SerialInfo
@Target(AnnotationTarget.PROPERTY)
internal annotation class NotEmpty

/** A whole number within these limits. */
@SerialInfo
@Target(AnnotationTarget.PROPERTY)
internal annotation class Between(val least: Int, val most: Int = Int.MAX_VALUE)

/** A date such as 2027-01-15. Versions are compared as text, and only this form sorts in date order. */
@SerialInfo
@Target(AnnotationTarget.PROPERTY)
internal annotation class IsoDate(val yearIsEnough: Boolean = false)

/** A probability: 0.85, not 85. */
@SerialInfo
@Target(AnnotationTarget.PROPERTY)
internal annotation class Probability

/** `"adaptive"`, or a list of steps in days. */
@SerialInfo
@Target(AnnotationTarget.PROPERTY)
internal annotation class ScheduleValue

/**
 * The fields that depend on the exercise type. In the file they sit next to the common ones, not inside a field of
 * their own.
 */
@SerialInfo
@Target(AnnotationTarget.PROPERTY)
internal annotation class ByType(vararg val except: String)

/** A text that says something: not empty, and not only spaces. */
@SerialInfo
@Target(AnnotationTarget.PROPERTY)
internal annotation class NotBlank

/** Fields that an exercise has and a question of a set does not, because they are those of the set. */
@SerialInfo
@Target(AnnotationTarget.CLASS)
internal annotation class InTheSet(vararg val fields: String)

/** An object that can also be written as a plain string, when it only has text. */
@SerialInfo
@Target(AnnotationTarget.CLASS)
internal annotation class OrPlainText

/** A whole number. `2.0` is accepted too, because some tools write whole numbers that way. */
internal typealias Whole = @Serializable(WholeSerializer::class) Int

internal object WholeSerializer : KSerializer<Int> {
    override val descriptor: SerialDescriptor = PrimitiveSerialDescriptor("whole", PrimitiveKind.INT)
    override fun deserialize(decoder: Decoder): Int = decoder.decodeDouble().toInt()
    override fun serialize(encoder: Encoder, value: Int) = encoder.encodeInt(value)
}

/**
 * A number with or without decimals. It is written the same on every platform: `1`, where the JVM alone would write
 * `1.0`.
 */
internal typealias Decimal = @Serializable(DecimalSerializer::class) Double

internal object DecimalSerializer : KSerializer<Double> {
    override val descriptor: SerialDescriptor = PrimitiveSerialDescriptor("decimal", PrimitiveKind.DOUBLE)
    override fun deserialize(decoder: Decoder): Double = decoder.decodeDouble()
    override fun serialize(encoder: Encoder, value: Double) =
        encoder.encodeSerializableValue(JsonElement.serializer(), JsonUnquotedLiteral(plain(value)))

    /** Each platform decides when to write `1.0E-4` and when `0.0001`. Here it is always the second. */
    private fun plain(value: Double): String {
        val (number, exponent) =
            value.toString().lowercase().split('e').let { it[0].removeSuffix(".0") to (it.getOrNull(1)?.toInt() ?: 0) }
        if (exponent == 0) return number
        val digits = number.filter { it in '0'..'9' }
        val point = number.removePrefix("-").substringBefore('.').length + exponent
        val written = when {
            point <= 0 -> "0." + "0".repeat(-point) + digits
            point >= digits.length -> digits.padEnd(point, '0')
            else -> digits.take(point) + "." + digits.drop(point)
        }
        return if (value < 0) "-$written" else written
    }
}

/** Any JSON value, returned as it was. An explicit `null` is kept, and is not the same as leaving the field out. */
internal typealias AnyValue = @Serializable(AnyValueSerializer::class) JsonElement?

internal object AnyValueSerializer : KSerializer<JsonElement?> {
    override val descriptor: SerialDescriptor = JsonElement.serializer().descriptor.nullable
    override fun deserialize(decoder: Decoder): JsonElement = (decoder as JsonDecoder).decodeJsonElement()
    override fun serialize(encoder: Encoder, value: JsonElement?) {
        if (value != null) encoder.encodeSerializableValue(JsonElement.serializer(), value)
    }
}

/** The changes of a phase, read into a table by text: each is named by an identifier that the file chooses. */
internal object OverridesSerializer : KSerializer<Map<String, ActivityOverride>> {
    private val asMap = MapSerializer(String.serializer(), ActivityOverride.serializer())
    override val descriptor: SerialDescriptor get() = asMap.descriptor

    override fun deserialize(decoder: Decoder): Map<String, ActivityOverride> {
        val written = (decoder as JsonDecoder).decodeJsonElement() as JsonObject
        return written.entries.associateByText({ it.key }) {
            decoder.json.decodeFromJsonElement(ActivityOverride.serializer(), it.value)
        }
    }

    override fun serialize(encoder: Encoder, value: Map<String, ActivityOverride>) = asMap.serialize(encoder, value)
}

/**
 * Reads and writes an object that can also be a plain string. It is written as a string if it has nothing but its text,
 * unless the file had it as an object: then it goes back as it was. [isObject] and [setObject] remember which it was.
 */
internal abstract class PlainTextOrObject<T>(
    private val asObject: KSerializer<T>,
    private val fromText: (String) -> T,
    private val isObject: (T) -> Boolean,
    private val setObject: (T) -> Unit,
) : KSerializer<T> {
    override val descriptor: SerialDescriptor get() = asObject.descriptor

    override fun deserialize(decoder: Decoder): T {
        val value = (decoder as JsonDecoder).decodeJsonElement()
        val text = (value as? JsonPrimitive)?.contentOrNull
        return if (text != null) fromText(text) else decoder.json.decodeFromJsonElement(asObject, value).also(setObject)
    }

    override fun serialize(encoder: Encoder, value: T) {
        val whole = (encoder as JsonEncoder).json.encodeToJsonElement(asObject, value) as JsonObject
        encoder.encodeJsonElement(if (whole.size == 1 && !isObject(value)) whole.values.single() else whole)
    }
}
