/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/. */

package retentiva.progress

import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/*
 * An event in one line of text. A database can keep one event in each row like this, and a file is made of them.
 */

/** The result of reading one line: the event or, if the line is damaged, the reason. */
class EventReading internal constructor(
    val event: Event?,
    /** What is wrong with the line. It never quotes the values of the event, because they are private. */
    val problem: String?,
    /**
     * If the kind is known, and still this version does not understand the event, the field that has something that it
     * does not know. It is `null` if there is no single one.
     */
    val unknownField: String? = null,
)

/** Reads an event written by [writeEvent]. It never throws. */
fun readEvent(line: String): EventReading {
    val fields = JsonLineReader(line).read(0, line.length) ?: return EventReading(null, NOT_JSON)
    return readEvent(fields)
}

/**
 * Writes an event in one line, without a line break. The same event gives the same text on every platform.
 *
 * Decimals are rounded to six decimals. Round them before computing anything with them, or use the event as it is read
 * back. Otherwise, another device will compute with a different number.
 *
 * Something else that could not be read again is an [IllegalArgumentException]: an empty identifier, a negative amount
 * or a day that does not exist.
 */
fun writeEvent(event: Event): String = buildString { appendEvent(event) }

/** The kind of event, as it is written: `answer`. */
val Fact.kind: String get() = if (this is Fact.Unknown) kind else shapeOf(this).kind

/** How another event names this one. A void uses it to say what it undoes. */
val Event.reference: EventReference
    get() {
        val subject = if (fact is Fact.Unknown) subjectOf(fact) else shapeOf(fact).subjectOf(fact)
        val checksum = checksum ?: return EventReference(fact.kind, time, order, device, subject)
        return EventReference(
            fact.kind, time, order, device, JsonObject(subject + (CHECKSUM to JsonPrimitive(checksum))),
        )
    }

/**
 * What tells it from another event with the same name, if it has no device and there can be one: an answer of which
 * only the day is known is in the same place as any other to its item on that day.
 */
internal val Event.checksum: String?
    get() = if (device != null || fact is Fact.Unknown) null else shapeOf(fact).checksumOf(fact)

/** The one that a reference has, if it is of something that can have it. */
internal val EventReference.checksum: String?
    get() = (subject[CHECKSUM] as? JsonPrimitive)
        ?.takeIf { device == null && kind in WITH_CHECKSUM && it.isString }?.content

private val WITH_CHECKSUM = setOf(AnswerShape.kind, PriorAnswerShape.kind)

/** What is known of it, to name it as a program that understands it would. Without anything known, all its fields. */
private fun subjectOf(fact: Fact.Unknown): JsonObject {
    val names = SHAPES[fact.kind]?.subject.orEmpty().map { it.name }
    val known = fact.fields.filterKeys { it in names }
    return if (known.isEmpty()) fact.fields else JsonObject(known)
}

/**
 * Whether this program has to be updated to understand the event. The dates computed without it may not be those of the
 * other devices.
 */
val Event.needsUpdate: Boolean get() = fact is Fact.Unknown && !isSkippable

internal const val KIND = "kind"
internal const val NOT_JSON = "It is not well-formed JSON, or it has a field twice"

internal val SHAPES: Map<String, FactShape<*>> = listOf(
    AnswerShape, IntroductionShape, ReadingShape, ActivityShape, AmendmentShape, VoidShape, WithdrawalShape, ResetShape,
    ExclusionShape, AdvanceShape, SettingShape, ImportShape, BaselineShape, PriorAnswerShape, SummaryShape,
).associateBy { it.kind }

// Each kind of fact has its own shape.
@Suppress("UNCHECKED_CAST")
private fun <F : Fact> shapeOf(fact: F): FactShape<F> = when (fact as Fact) {
    is Fact.Answer -> AnswerShape
    is Fact.Introduction -> IntroductionShape
    is Fact.Reading -> ReadingShape
    is Fact.Activity -> ActivityShape
    is Fact.Amendment -> AmendmentShape
    is Fact.Void -> VoidShape
    is Fact.Withdrawal -> WithdrawalShape
    is Fact.Reset -> ResetShape
    is Fact.Exclusion -> ExclusionShape
    is Fact.Advance -> AdvanceShape
    is Fact.Setting -> SettingShape
    is Fact.Import -> ImportShape
    is Fact.Baseline -> BaselineShape
    is Fact.PriorAnswer -> PriorAnswerShape
    is Fact.Summary -> SummaryShape
    is Fact.Unknown -> error("What is not understood has no shape")
} as FactShape<F>

/** The fields of every event, whatever its kind. */
internal object CommonShape : Shape<Event>() {
    val time = required("time", Whole.TIME) { it.time }
    val order = optional("order", Whole.ORDER) { event -> event.order.takeIf { it != event.time } }
    val device = optional("device", Identifier) { it.device }
    val deviceType = optional("deviceType", Text) { it.deviceType }
    val origin = usual("origin", Identifiers, emptyList()) { it.origin }
    val isSkippable = flag("skippable") { it.isSkippable }
    val extra = optional("extra", AnyJson) { it.extra }

    /** The fields of its kind go in the middle. */
    val before: List<Field<Event, *>> = listOf(time, order, device, deviceType)
    val after: List<Field<Event, *>> = fields - before.toSet()
}

/** Reads an event from its fields, which include its kind. */
internal fun readEvent(fields: Fields): EventReading {
    val kind = fields.take(KIND)?.let(Identifier::read) ?: return damaged("\"$KIND\" is missing, or is not text")
    val common = when (val common = CommonShape.values(fields)) {
        is Outcome.Read -> common.value
        is Outcome.Damaged -> return damaged(common.message)
        is Outcome.FromNewer -> error("No field of every event has a closed list")
    }
    val outcome = SHAPES[kind]?.read(fields) ?: Outcome.FromNewer()
    val fact = when (outcome) {
        is Outcome.Read -> outcome.value
        is Outcome.Damaged -> return damaged(outcome.message)
        // What it has of its own is kept whole, even what is understood: it goes back as it was.
        is Outcome.FromNewer -> null
    }
    if (fact == null) fields.giveBack { it != KIND && it !in CommonShape.names }
    val rest = fields.rest() ?: return damaged(NOT_JSON)
    val time = common[CommonShape.time]
    val event = Event(
        time = time,
        fact = fact ?: Fact.Unknown(kind, rest),
        order = common[CommonShape.order] ?: time,
        device = common[CommonShape.device],
        deviceType = common[CommonShape.deviceType],
        origin = common[CommonShape.origin],
        isSkippable = common[CommonShape.isSkippable],
        extra = common[CommonShape.extra],
        unknownFields = if (fact == null) NO_FIELDS else rest,
    )
    return EventReading(event, null, (outcome as? Outcome.FromNewer)?.field)
}

private fun damaged(message: String) = EventReading(null, message)

internal fun StringBuilder.appendEvent(event: Event) {
    val fact = event.fact
    require(Identifier.accepts(fact.kind)) { "The kind of an event must be ${Identifier.expected}" }
    append("{\"$KIND\":").appendQuoted(fact.kind)
    CommonShape.write(event, this, CommonShape.before)
    if (fact is Fact.Unknown) {
        require(event.unknownFields.isEmpty()) { "The fields of an event that is not understood go in its fact" }
        appendUnknown(fact.fields, known = emptySet(), others = CommonShape.count(event))
    } else {
        val shape = shapeOf(fact)
        shape.problem(fact)?.let { throw IllegalArgumentException(it) }
        shape.write(fact, this)
    }
    CommonShape.write(event, this, CommonShape.after)
    if (event.unknownFields.isNotEmpty()) {
        val shape = shapeOf(fact)
        appendUnknown(event.unknownFields, shape.names, others = CommonShape.count(event) + shape.count(fact))
    }
    append('}')
}

/**
 * Writes fields that nobody understands. The line could not be read again if one had the name of another field, or if
 * they were too many. [others] is how many more the event has, besides its kind.
 */
private fun StringBuilder.appendUnknown(fields: JsonObject, known: Set<String>, others: Int) {
    require(1 + others + fields.size <= MOST_FIELDS) { "An event can have at most $MOST_FIELDS fields" }
    for ((name, value) in fields) {
        require(name != KIND && name !in CommonShape.names && name !in known) { "\"$name\" would be there twice" }
        require(name.hasWholeCharacters() && AnyJson.accepts(value)) { "\"$name\" must be ${AnyJson.expected}" }
        append(',')
        appendQuoted(name)
        append(':')
        appendJson(value)
    }
}

/** An object inside an event. It does not grow: with a field that is not known, the event is from a newer version. */
internal abstract class Inner<T : Any>(expected: String, private val names: Set<String>) : FieldType<T>(expected) {
    protected abstract fun build(fields: JsonObject): T?

    override fun read(value: JsonElement): T? =
        if (value is JsonObject && value.keys.all { it in names }) build(value) else null

    override fun isFromNewer(value: JsonElement): Boolean =
        value is JsonObject && value.keys.any { it !in names } && build(value) != null
}

/** Reads an optional field of an object: [absent] if it is not there, and `null` if it is wrong. */
private fun <T : Any> JsonObject.optional(name: String, type: FieldType<T>, absent: T): T? {
    val value = this[name] ?: return absent
    return type.read(value)
}

private const val TIME = "time"
private const val ORDER = "order"
private const val DEVICE = "device"
private const val CHECKSUM = "checksum"

/** Stands for what is not there. No identifier is an empty text. */
private const val NOTHING = ""

/** The time, the order if it is another one, and the device, as they are written in an event. */
private fun StringBuilder.appendMoment(time: Long, order: Long, device: String?) {
    append("\"$TIME\":").append(time)
    if (order != time) append(",\"$ORDER\":").append(order)
    if (device != null) append(",\"$DEVICE\":").appendQuoted(device)
}

private fun isMoment(time: Long, order: Long, device: String?) =
    Whole.TIME.accepts(time) && Whole.ORDER.accepts(order) && (device == null || Identifier.accepts(device))

internal object AnswerReferenceValue : Inner<AnswerReference>(
    "an object with the \"$TIME\" of an answer, its \"$ORDER\" if it is another one, and its \"$DEVICE\" if it has one",
    setOf(TIME, ORDER, DEVICE, CHECKSUM),
) {
    override fun build(fields: JsonObject): AnswerReference? {
        val time = fields[TIME]?.let(Whole.TIME::read) ?: return null
        val order = fields.optional(ORDER, Whole.ORDER, time) ?: return null
        val device = fields.optional(DEVICE, Identifier, NOTHING) ?: return null
        val checksum = fields.optional(CHECKSUM, Identifier, NOTHING) ?: return null
        return AnswerReference(time, order, device.ifEmpty { null }, checksum.ifEmpty { null })
    }

    override fun accepts(value: AnswerReference) = isMoment(value.time, value.order, value.device) &&
        (value.checksum == null || Identifier.accepts(value.checksum))

    override fun write(value: AnswerReference, to: StringBuilder) {
        to.append('{')
        to.appendMoment(value.time, value.order, value.device)
        if (value.checksum != null) to.append(",\"$CHECKSUM\":").appendQuoted(value.checksum)
        to.append('}')
    }
}

/** What identifies an event. The fields that say what it is about depend on its kind, which may not be known. */
internal object EventReferenceValue : FieldType<EventReference>(
    "an object with the \"$KIND\" and the \"$TIME\" of an event, and the other fields that identify it",
) {
    private val common = setOf(KIND, TIME, ORDER, DEVICE)

    override fun read(value: JsonElement): EventReference? {
        if (value !is JsonObject) return null
        val kind = value[KIND]?.let(Identifier::read) ?: return null
        val (moment, subject) = value.entries.filter { it.key != KIND }.partition { it.key in common }
        val (time, order, device) = AnswerReferenceValue.read(asObject(moment)) ?: return null
        return EventReference(kind, time, order, device, asObject(subject))
    }

    private fun asObject(fields: List<Map.Entry<String, JsonElement>>) =
        JsonObject(NamedValues.of(fields.map { it.key }, fields.map { it.value })!!)

    override fun accepts(value: EventReference) =
        Identifier.accepts(value.kind) && isMoment(value.time, value.order, value.device) &&
            value.subject.size <= MOST_FIELDS - common.size && value.subject.keys.none { it in common } &&
            value.subject.canBeRead(depth = 1)

    override fun write(value: EventReference, to: StringBuilder) {
        to.append("{\"$KIND\":").appendQuoted(value.kind)
        to.append(',')
        to.appendMoment(value.time, value.order, value.device)
        for ((name, own) in value.subject) {
            to.append(',')
            to.appendQuoted(name)
            to.append(':')
            to.appendJson(own)
        }
        to.append('}')
    }
}

private const val KNEW_IT = "knewIt"
private const val EFFORT = "effort"

internal object AssessmentValue : Inner<SelfAssessment>(
    "an object with \"$KNEW_IT\", true or false, and its \"$EFFORT\" if it is not \"normal\"",
    setOf(KNEW_IT, EFFORT),
) {
    override fun build(fields: JsonObject): SelfAssessment? {
        val knewIt = fields[KNEW_IT]?.let(Flag::read) ?: return null
        val effort = fields.optional(EFFORT, EffortValue, Effort.NORMAL) ?: return null
        return SelfAssessment(knewIt, effort)
    }

    /** An effort that is not known is new too, and not only a field. */
    override fun isFromNewer(value: JsonElement): Boolean {
        if (value !is JsonObject || value[KNEW_IT]?.let(Flag::read) == null) return false
        val effort = value[EFFORT] ?: return true
        return EffortValue.read(effort) != null || EffortValue.isFromNewer(effort)
    }

    override fun accepts(value: SelfAssessment) = true

    override fun write(value: SelfAssessment, to: StringBuilder) {
        to.append("{\"$KNEW_IT\":").append(value.knewIt)
        if (value.effort != Effort.NORMAL) {
            to.append(",\"$EFFORT\":")
            EffortValue.write(value.effort, to)
        }
        to.append('}')
    }
}

internal object RangeValue : Inner<VoidTarget.Range>(
    "an object with the first and the last \"$ORDER\", the first and the last \"$TIME\", and the \"$DEVICE\" if any",
    setOf(DEVICE, ORDER, TIME),
) {
    private val orders = Interval(Whole.ORDER)
    private val times = Interval(Whole.TIME)

    override fun build(fields: JsonObject): VoidTarget.Range? {
        val device = fields.optional(DEVICE, Identifier, NOTHING) ?: return null
        val order = fields[ORDER]?.let(orders::read) ?: return null
        val time = fields[TIME]?.let(times::read) ?: return null
        return VoidTarget.Range(device.ifEmpty { null }, order, time)
    }

    override fun accepts(value: VoidTarget.Range) = orders.accepts(value.order) && times.accepts(value.time) &&
        (value.device == null || Identifier.accepts(value.device))

    override fun write(value: VoidTarget.Range, to: StringBuilder) {
        to.append('{')
        if (value.device != null) to.append("\"$DEVICE\":").appendQuoted(value.device).also { to.append(',') }
        to.append("\"$ORDER\":")
        orders.write(value.order, to)
        to.append(",\"$TIME\":")
        times.write(value.time, to)
        to.append('}')
    }
}
