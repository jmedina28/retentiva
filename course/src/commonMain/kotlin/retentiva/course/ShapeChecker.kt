/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/. */

package retentiva.course

import kotlinx.serialization.descriptors.PrimitiveKind
import kotlinx.serialization.descriptors.SerialDescriptor
import kotlinx.serialization.descriptors.SerialKind
import kotlinx.serialization.descriptors.StructureKind
import kotlinx.serialization.descriptors.elementNames
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlin.math.absoluteValue
import kotlin.math.floor

/**
 * Compares what is in a file with the classes of the course: nothing required is missing, nothing is left over and each
 * field holds what it should. It does not stop at the first problem.
 *
 * If it reports nothing, what it checked can be converted into those classes without failing.
 */
internal class ShapeChecker(private val report: (ProblemKind, List<Any>, String) -> Unit) {
    private val path = mutableListOf<Any>()
    private var reported = 0

    /** By class, so that what does not change from one object to another is looked up only once. */
    private val classes = HashMap<SerialDescriptor, Members>()

    /** Whether [value], found at [at], has the right shape. */
    fun fits(
        value: JsonElement,
        shape: SerialDescriptor,
        at: List<Any>,
        demands: List<Annotation> = emptyList(),
    ): Boolean {
        path.clear()
        path.addAll(at)
        reported = 0
        check(value, shape, demands)
        return reported == 0
    }

    /** Reports the fields of [value], found at [at], that do not exist. [who] is what it is. */
    fun reportUnknownFields(value: JsonObject, shape: SerialDescriptor, at: List<Any>, who: String) {
        path.clear()
        path.addAll(at)
        unknownFields(value, shape.elementNames.toSet(), who)
    }

    private fun fail(kind: ProblemKind, message: String) {
        reported++
        report(kind, path.toList(), message)
    }

    private inline fun inside(step: Any, check: () -> Unit) {
        path += step
        check()
        // Not `removeLast`: Java 21 has a method with that name that older versions of Android lack.
        path.removeAt(path.lastIndex)
    }

    private fun check(value: JsonElement, shape: SerialDescriptor, demands: List<Annotation>) {
        for (demand in demands) {
            when (demand) {
                is Between -> return whole(value, demand.least, demand.most)
                is IsoDate -> return date(value, demand.yearIsEnough)
                is Probability -> return probability(value)
                is ScheduleValue -> return schedule(value)
                is NotBlank -> if (value.asText?.isBlank() == true) {
                    return fail(ProblemKind.WRONG_VALUE, "It cannot be empty")
                }
            }
        }
        if (shape.serialName.removeSuffix("?") == JsonElement.serializer().descriptor.serialName) return
        when (shape.kind) {
            PrimitiveKind.STRING -> if (value.asText == null) isNot(value, TEXT)
            PrimitiveKind.BOOLEAN -> if (!value.isBoolean) isNot(value, "true or false, without quotation marks")
            PrimitiveKind.INT -> whole(value)
            PrimitiveKind.DOUBLE -> if (value.asNumber == null) isNot(value, "a number")
            SerialKind.ENUM -> oneOf(value, shape.elementNames.toList())
            StructureKind.LIST -> list(value, shape.getElementDescriptor(0), demands)
            StructureKind.MAP -> byName(value, shape.getElementDescriptor(1))
            else -> objectValue(value, shape)
        }
    }

    private fun oneOf(value: JsonElement, accepted: List<String>) {
        if (value.asText !in accepted) {
            fail(
                ProblemKind.WRONG_VALUE,
                value.asText?.let { "\"$it\" is not accepted. " }.orEmpty() + "Must be ${choiceOf(accepted)}",
            )
        }
    }

    private fun list(value: JsonElement, element: SerialDescriptor, demands: List<Annotation>) {
        if (value !is JsonArray) return isNot(value, "a list, in brackets")
        if (value.isEmpty() && demands.any { it is NotEmpty }) {
            return fail(ProblemKind.WRONG_VALUE, "The list cannot be empty")
        }
        if (element.kind is PrimitiveKind) {
            // A list of texts is reported once, even if several of its values are wrong.
            val isText = element.kind == PrimitiveKind.STRING
            val wrong = value.indexOfFirst { if (isText) it.asText == null else it.asWhole == null }
            if (wrong >= 0) {
                fail(
                    ProblemKind.WRONG_VALUE,
                    "Must be a list of ${if (isText) "text values" else "whole numbers"}, and value #${wrong + 1} " +
                        "is ${describe(value[wrong])}",
                )
            }
            return
        }
        value.forEachIndexed { n, one -> inside(n) { check(one, element, demands.filterIsInstance<NotEmpty>()) } }
    }

    /** A table in which the author chooses the names. */
    private fun byName(value: JsonElement, element: SerialDescriptor) {
        if (value !is JsonObject) return isNot(value, "an object, in braces")
        for ((name, one) in value) inside(name) { objectValue(one, element) }
    }

    private fun membersOf(shape: SerialDescriptor) = classes.getOrPut(shape) { Members(shape) }

    private fun objectValue(value: JsonElement, shape: SerialDescriptor) {
        val members = membersOf(shape)
        val orPlainText = members.orPlainText
        if (orPlainText && value.asText != null) {
            // Alone, it has to meet the same demands as inside an object.
            val n = shape.getElementIndex("text")
            return check(value, shape.getElementDescriptor(n), shape.getElementAnnotations(n))
        }
        if (value !is JsonObject) {
            return isNot(value, if (orPlainText) "text, or an object in braces" else "an object, in braces")
        }
        var known: TextSet? = members.names
        var who = "This object"
        for (member in members.fields) {
            val types = member.types
            if (types == null) field(value, member) else {
                val accepted = member.accepted
                val type = value[TYPE].asText
                if (type != null && type in accepted) {
                    who = "${if (members.inTheSet.isEmpty()) "An exercise" else "A question"} of type \"$type\""
                    val own = membersOf(types.getElementDescriptor(types.getElementIndex(type)))
                    known = members.namesWith(type, own)
                    for (one in own.fields) field(value, one)
                } else {
                    unknownType(value[TYPE], accepted)
                    // Without a type nobody knows which fields are left over. Those that every exercise has are still
                    // checked.
                    known = null
                }
            }
        }
        if (known != null) unknownFields(value, known, who, members.inTheSet)
    }

    private fun field(value: JsonObject, member: Member) {
        val name = member.name
        val own = value[name]
        when {
            own != null -> inside(name) { check(own, member.shape, member.demands) }
            !member.isOptional ->
                inside(name) { fail(ProblemKind.MISSING_FIELD, "\"$name\" is required, and it is missing") }
        }
    }

    /** [inTheSet] are the fields that would be right in an exercise, but not in a question of a set. */
    private fun unknownFields(value: JsonObject, known: Set<String>, who: String, inTheSet: Set<String> = emptySet()) {
        for (field in value.keys.filter { it !in known }) {
            val message =
                if (field in inTheSet) "A question of a set has no field called \"$field\": it belongs to the set"
                else "$who has no field called \"${field.take(LONGEST_NAME)}\". ${hintAbout(field, value, known)}"
            inside(field) { fail(ProblemKind.UNKNOWN_FIELD, message) }
        }
    }

    private fun hintAbout(field: String, value: JsonObject, known: Set<String>): String {
        val mostTypos = maxOf(1, field.length / LETTERS_PER_TYPO)
        val candidates = if (field.length > LONGEST_NAME) emptyList() else known.filter { it !in value }
        val similar =
            candidates.minByOrNull { editDistance(it, field) }?.takeIf { editDistance(it, field) <= mostTypos }
        return when {
            similar != null -> "Did you mean \"$similar\"?"
            EXTRA in known -> "Put data that only one app understands in \"$EXTRA\""
            else -> "It can only have ${listed(known.toList(), "and")}"
        }
    }

    private fun unknownType(type: JsonElement?, accepted: List<String>) = inside(TYPE) {
        val found =
            if (type == null) "\"type\" is required, and it is missing. "
            else type.asText?.let { "The type \"$it\" is not accepted here. " }.orEmpty()
        fail(ProblemKind.UNKNOWN_TYPE, found + "Must be ${choiceOf(accepted)}")
    }

    private fun whole(value: JsonElement, least: Int = Int.MIN_VALUE, most: Int = Int.MAX_VALUE) {
        val number = value.asWhole
        val expected = when {
            least == Int.MIN_VALUE -> "a whole number"
            most == Int.MAX_VALUE -> "a whole number, $least or more"
            else -> "a whole number from $least to $most"
        }
        if (number == null) isNot(value, expected)
        else if (number < least || number > most) {
            fail(ProblemKind.WRONG_VALUE, "It is $number, but it must be $expected")
        }
    }

    private fun date(value: JsonElement, yearIsEnough: Boolean) {
        val text = value.asText ?: return isNot(value, "a date in quotation marks, such as \"2027-01-15\"")
        val orYear = if (yearIsEnough) ", or only the year" else ""
        if (!isDate(text, yearIsEnough)) {
            fail(
                ProblemKind.WRONG_VALUE,
                "\"$text\" is not a date. Write the year, the month and the day, as in 2027-01-15$orYear",
            )
        }
    }

    private fun probability(value: JsonElement) {
        // The history keeps six decimals, rounded in this way, so what it would read is what has to be allowed.
        val number = value.asNumber?.let { floor(it * MILLION + 0.5) / MILLION }
        if (number == null || number < LEAST_PROBABLE || number >= 1) {
            fail(ProblemKind.WRONG_VALUE, "Must be at least 0.5 and below 1. Write 85% as 0.85")
        }
    }

    private fun schedule(value: JsonElement) {
        if (value.asText == ScheduleSerializer.ADAPTIVE) return
        val steps = (value as? JsonArray)?.map { it.asWhole ?: 0 }.orEmpty()
        val grows = steps.isNotEmpty() && steps.first() > 0 && steps.zipWithNext().all { (one, next) -> one < next }
        if (!grows) {
            fail(
                ProblemKind.WRONG_VALUE,
                "Must be \"adaptive\", or a list of days in which each step is longer than the one before, " +
                    "such as [3, 7, 30]",
            )
        }
    }

    private fun isNot(value: JsonElement, expected: String) {
        val hint = when {
            expected == TEXT && value.asNumber != null -> ". Are the quotation marks missing?"
            value == JsonNull -> ". If there is no value, leave the field out"
            else -> ""
        }
        fail(ProblemKind.WRONG_VALUE, "Must be $expected, but it is ${describe(value)}$hint")
    }

    private fun describe(value: JsonElement) = when {
        value == JsonNull -> "null"
        value is JsonArray -> "a list"
        value is JsonObject -> "an object"
        value.asText != null -> "text"
        value.isBoolean -> "$value"
        value.asNumber == null || value.asNumber!!.let { it % 1.0 == 0.0 && it.absoluteValue > Int.MAX_VALUE } ->
            "a number that is too large"
        else -> "the number $value"
    }

    private companion object {
        const val TEXT = "text"
        const val EXTRA = "extra"
        const val LEAST_PROBABLE = 0.5
        const val MILLION = 1_000_000.0
        const val LETTERS_PER_TYPO = 4
        const val LONGEST_NAME = 60
    }
}

/** What the objects of a class can have. */
private class Members(shape: SerialDescriptor) {
    val orPlainText = shape.annotations.any { it is OrPlainText }
    val inTheSet = shape.annotations.firstNotNullOfOrNull { it as? InTheSet }?.fields.orEmpty().toSet()
    val fields = List(shape.elementsCount) { Member(shape, it) }

    /** The names that an object can have, if no field depends on its type. */
    val names = fields.map { it.name }.toTextSet()
    private val namesByType = HashMap<String, TextSet>()

    /** The names that an object of this [type] can have: [own] are the fields of the type. */
    fun namesWith(type: String, own: Members): TextSet = namesByType.getOrPut(type) {
        fields.flatMap { if (it.types == null) listOf(it.name) else listOf(TYPE) + own.names }.toTextSet()
    }
}

/** One field of a class. */
private class Member(whole: SerialDescriptor, n: Int) {
    val name = whole.getElementName(n)
    val shape = whole.getElementDescriptor(n)
    val demands = whole.getElementAnnotations(n)
    val isOptional = whole.isElementOptional(n)
    private val byType = demands.firstNotNullOfOrNull { it as? ByType }

    /** The classes of every type, if the field depends on the type. */
    val types = if (byType == null) null else shape.getElementDescriptor(1)
    val accepted =
        if (byType == null || types == null) emptyList() else types.elementNames.filter { it !in byType.except }
}

private val JsonElement.isBoolean: Boolean
    get() = this is JsonPrimitive && !isString && (content == "true" || content == "false")

internal val JsonElement.asNumber: Double?
    get() = (this as? JsonPrimitive)?.takeIf { !it.isString }
        ?.content?.toDoubleOrNull()?.takeIf { it.absoluteValue < Double.POSITIVE_INFINITY }

/** Without decimals, and not too large. `2.0` is one. */
internal val JsonElement.asWhole: Int?
    get() = asNumber?.takeIf { it % 1.0 == 0.0 && it.absoluteValue <= Int.MAX_VALUE }?.toInt()

private fun choiceOf(accepted: List<String>): String =
    if (accepted.size == 1) "\"${accepted[0]}\"" else "one of these: " + listed(accepted, "or")

/** `one, two and three`. */
private fun listed(names: List<String>, last: String): String =
    if (names.size < 2) names.joinToString() else names.dropLast(1).joinToString() + " $last ${names.last()}"

/** A date such as 2027-01-15 or, if that is enough, only the year, or the year and the month. */
internal fun isDate(text: String, yearIsEnough: Boolean): Boolean {
    val parts = text.split('-')
    val digits = listOf(4, 2, 2)
    if (parts.size > 3 || parts.size < 3 && !yearIsEnough) return false
    if (parts.indices.any { n -> parts[n].length != digits[n] || parts[n].any { it !in '0'..'9' } }) return false
    val (year, month, day) = List(3) { parts.getOrNull(it)?.toInt() ?: 1 }
    val isLeap = year % 4 == 0 && (year % 100 != 0 || year % 400 == 0)
    val daysOfTheMonth = when (month) {
        2 -> if (isLeap) 29 else 28
        4, 6, 9, 11 -> 30
        else -> 31
    }
    return month in 1..12 && day in 1..daysOfTheMonth
}

/** How many letters must be added, removed, changed or swapped with the next one to turn one name into the other. */
@CourseInternal
fun editDistance(one: String, other: String): Int {
    val distances = Array(one.length + 1) { i -> IntArray(other.length + 1) { j -> if (i == 0) j else i } }
    for (i in 1..one.length) {
        for (j in 1..other.length) {
            val changed = distances[i - 1][j - 1] + if (one[i - 1] == other[j - 1]) 0 else 1
            distances[i][j] = minOf(distances[i - 1][j] + 1, distances[i][j - 1] + 1, changed)
            val isSwapped = i > 1 && j > 1 && one[i - 1] == other[j - 2] && one[i - 2] == other[j - 1]
            if (isSwapped) distances[i][j] = minOf(distances[i][j], distances[i - 2][j - 2] + 1)
        }
    }
    return distances[one.length][other.length]
}
