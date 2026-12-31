/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/. */

package retentiva.progress

import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject

/*
 * How each kind of event is written, field by field. `docs/progress-format.md` explains it, and a test compares its
 * tables with what is declared here.
 *
 * Each field is declared once, and that serves to read it, to write it and to check it. Fields are written in the order
 * in which they are declared.
 */

/** A field of something of type [F]. */
internal sealed class Field<F, T : Any>(val name: String, val type: FieldType<T>, private val of: (F) -> T?) {
    /** Its place among the [Values]. */
    var index = 0
    open val isRequired: Boolean get() = false
    open val default: T? get() = null

    fun hasValue(owner: F): Boolean = of(owner).let { it != null && (isRequired || it != default) }

    fun write(owner: F, to: StringBuilder) {
        val value = of(owner)!!
        require(type.accepts(value)) { "\"$name\" cannot be written. It must be ${type.expected}" }
        to.appendQuoted(name)
        to.append(':')
        type.write(value, to)
    }
}

internal class Required<F, T : Any>(name: String, type: FieldType<T>, of: (F) -> T) : Field<F, T>(name, type, of) {
    override val isRequired: Boolean get() = true
}

internal class Optional<F, T : Any>(name: String, type: FieldType<T>, of: (F) -> T?) : Field<F, T>(name, type, of)

/** A field that is left out when it has its usual value. */
internal class Usual<F, T : Any>(name: String, type: FieldType<T>, override val default: T, of: (F) -> T) :
    Field<F, T>(name, type, of)

/** The values of the fields of an object, already checked. */
internal class Values(private val values: Array<Any?>) {
    // Each value was put in the place of its field after reading it with the type of that field.
    @Suppress("UNCHECKED_CAST")
    private fun <T> at(field: Field<*, *>): T = values[field.index] as T

    operator fun <T : Any> get(field: Required<*, T>): T = at(field)
    operator fun <T : Any> get(field: Optional<*, T>): T? = at(field)
    operator fun <T : Any> get(field: Usual<*, T>): T = at<T?>(field) ?: field.default
}

/** What came of reading the fields of an object. */
internal sealed interface Outcome<out T> {
    class Read<T>(val value: T) : Outcome<T>

    /** It is well written, but it has something that this version does not know. */
    class FromNewer(
        /** The field that has it, if it is only one. */
        val field: String? = null,
    ) : Outcome<Nothing>

    class Damaged(val message: String) : Outcome<Nothing>
}

/** The fields of something, in the order in which they are written. */
internal open class Shape<F> {
    private val declared = mutableListOf<Field<F, *>>()
    val fields: List<Field<F, *>> get() = declared
    val names: Set<String> by lazy { declared.map { it.name }.toSet() }

    private fun <A : Field<F, *>> add(field: A): A = field.also { it.index = declared.size; declared += it }

    protected fun <T : Any> required(name: String, type: FieldType<T>, of: (F) -> T): Required<F, T> =
        add(Required(name, type, of))

    protected fun <T : Any> optional(name: String, type: FieldType<T>, of: (F) -> T?): Optional<F, T> =
        add(Optional(name, type, of))

    protected fun <T : Any> usual(name: String, type: FieldType<T>, default: T, of: (F) -> T): Usual<F, T> =
        add(Usual(name, type, default, of))

    protected fun flag(name: String, of: (F) -> Boolean): Usual<F, Boolean> = usual(name, Flag, false, of)

    /** Takes the fields of this shape from those of an object. The others are left there. */
    fun values(from: Fields): Outcome<Values> {
        val values = arrayOfNulls<Any?>(declared.size)
        var newer: String? = null
        for (field in declared) {
            val written = from.take(field.name)
            if (written == null) {
                if (field.isRequired) return Outcome.Damaged("\"${field.name}\" is missing")
                continue
            }
            val value = field.type.read(written)
            if (value == null) {
                if (!field.type.isFromNewer(written)) {
                    return Outcome.Damaged("\"${field.name}\" must be ${field.type.expected}")
                }
                newer = field.name
            }
            values[field.index] = value
        }
        return if (newer != null) Outcome.FromNewer(newer) else Outcome.Read(Values(values))
    }

    /** How many fields it would write. */
    fun count(owner: F): Int = declared.count { it.hasValue(owner) }

    /** Writes the fields that have a value, each one after a comma. */
    fun write(owner: F, to: StringBuilder, some: List<Field<F, *>> = declared) {
        for (field in some) {
            if (!field.hasValue(owner)) continue
            to.append(',')
            field.write(owner, to)
        }
    }
}

/** A kind of event. */
internal abstract class FactShape<F : Fact>(val kind: String) : Shape<F>() {
    /** The fields that say what it is about. Together with the common ones, they name an event. */
    open val subject: List<Field<F, *>> get() = listOf(fields.first())

    /** `null` if there is something that this version does not know. */
    abstract fun build(values: Values): F?

    /** What is wrong with it although each field is right. */
    open fun problem(fact: F): String? = null

    fun read(from: Fields): Outcome<F> = when (val values = values(from)) {
        is Outcome.Damaged -> values
        is Outcome.FromNewer -> values
        is Outcome.Read -> {
            val fact = build(values.value)
            val problem = fact?.let(::problem)
            if (fact == null) Outcome.FromNewer()
            else if (problem != null) Outcome.Damaged(problem)
            else Outcome.Read(fact)
        }
    }

    fun subjectOf(fact: F): JsonObject {
        val fields = LinkedHashMap<String, JsonElement>()
        for (field in subject) if (field.hasValue(fact)) fields[field.name] = field.asJson(fact)
        return JsonObject(fields)
    }

    /**
     * What was asked and what came of it, and not when, in which conditions or what was decided. Only in the kinds of
     * which there can be two different events with the same name.
     */
    protected open val said: List<Field<F, *>> get() = emptyList()
    val saidNames: List<String> get() = said.map { it.name }

    /**
     * Tells an event without a device from another one with the same name, or is `null` if nothing does. The order of
     * the fields of an object does not change it.
     */
    fun checksumOf(fact: F): String? {
        if (said.isEmpty()) return null
        val values = said.filter { it.hasValue(fact) }.associate { it.name to it.asJson(fact) }
        return Checksum().also { it.addLine(buildString { appendSorted(JsonObject(values)) }) }.toString()
    }

    /** What is written is parsed again, so that a reference says the same as one read from a file. */
    private fun Field<F, *>.asJson(fact: F): JsonElement {
        val written = buildString { append('{'); write(fact, this); append('}') }
        return JsonLineReader(written).read(0, written.length)!!.take(name)!!
    }
}

/** Fields that several kinds have. */
private const val ITEM = "item"
private const val EXERCISE = "exercise"
private const val DAY = "day"
private const val VERSION = "version"
private const val MILLISECONDS = "milliseconds"
private const val KNOWN_RESET = "knownReset"
private const val RESULT = "result"
private const val REASON = "reason"
private const val SECTION = "section"

internal object AnswerShape : FactShape<Fact.Answer>("answer") {
    private val item = required(ITEM, Identifier) { it.item }
    private val exercise = required(EXERCISE, Identifier) { it.exercise }
    private val day = required(DAY, SmallWhole.DAY) { it.day }
    private val version = optional(VERSION, Identifier) { it.version }
    private val inputs = optional("inputs", AnyJson) { it.inputs }
    private val response = optional("response", AnyJson) { it.response }
    private val isBlank = flag("blank") { it.isBlank }
    private val result = required(RESULT, ResultValue) { it.result }
    private val parts = optional("parts", ByName(ResultValue)) { it.parts }
    private val assessment = optional("assessment", AssessmentValue) { it.assessment }
    private val milliseconds = optional(MILLISECONDS, Whole.AMOUNT) { it.milliseconds }
    private val session = usual("session", SessionValue, SessionKind.DAILY) { it.session }
    private val sessionStart = optional("sessionStart", Whole.TIME) { it.sessionStart }
    private val exam = optional("exam", Identifier) { it.exam }
    private val isRepeat = flag("repeat") { it.isRepeat }
    private val isDoubtful = flag("doubtful") { it.isDoubtful }
    private val hints = usual("hints", SmallWhole.COUNT, 0) { it.hints }
    private val lookedAtText = flag("lookedAtText") { it.lookedAtText }
    private val counts = usual("counts", Flag, true) { it.counts }
    private val due = optional("due", DueDay) { it.due }
    private val unbalancedDue = optional("unbalancedDue", SmallWhole.DAY) { it.unbalancedDue }
    private val engine = optional("engine", Identifier) { it.engine }
    private val model = optional("model", Identifier) { it.model }
    private val targetRetention = optional("targetRetention", TargetRetention) { it.targetRetention }
    private val personalFactor = optional("personalFactor", Factor) { it.personalFactor }
    private val fingerprint = optional("fingerprint", Identifier) { it.fingerprint }
    private val knownTargetChange = optional("knownTargetChange", Whole.ORDER) { it.knownTargetChange }
    private val knownReset = optional(KNOWN_RESET, Whole.ORDER) { it.knownReset }

    override val said get() = listOf(exercise, inputs, response, isBlank, result, parts, assessment, milliseconds)

    override fun build(values: Values) = Fact.Answer(
        item = values[item],
        exercise = values[exercise],
        day = values[day],
        result = values[result],
        version = values[version],
        inputs = values[inputs],
        response = values[response],
        isBlank = values[isBlank],
        parts = values[parts],
        assessment = values[assessment],
        milliseconds = values[milliseconds],
        session = values[session],
        sessionStart = values[sessionStart],
        exam = values[exam],
        isRepeat = values[isRepeat],
        isDoubtful = values[isDoubtful],
        hints = values[hints],
        lookedAtText = values[lookedAtText],
        counts = values[counts],
        due = values[due],
        unbalancedDue = values[unbalancedDue],
        engine = values[engine],
        model = values[model],
        targetRetention = values[targetRetention],
        personalFactor = values[personalFactor],
        fingerprint = values[fingerprint],
        knownTargetChange = values[knownTargetChange],
        knownReset = values[knownReset],
    )
}

internal object IntroductionShape : FactShape<Fact.Introduction>("introduction") {
    private val item = required(ITEM, Identifier) { it.item }
    private val day = required(DAY, SmallWhole.DAY) { it.day }
    private val version = optional(VERSION, Identifier) { it.version }
    private val milliseconds = optional(MILLISECONDS, Whole.AMOUNT) { it.milliseconds }
    private val knownReset = optional(KNOWN_RESET, Whole.ORDER) { it.knownReset }

    override fun build(values: Values) =
        Fact.Introduction(values[item], values[day], values[version], values[milliseconds], values[knownReset])
}

internal object ReadingShape : FactShape<Fact.Reading>("reading") {
    private val reading = required("reading", Identifier) { it.reading }
    private val day = required(DAY, SmallWhole.DAY) { it.day }
    private val version = optional(VERSION, Identifier) { it.version }
    private val milliseconds = optional(MILLISECONDS, Whole.AMOUNT) { it.milliseconds }
    private val knownReset = optional(KNOWN_RESET, Whole.ORDER) { it.knownReset }

    override fun build(values: Values) =
        Fact.Reading(values[reading], values[day], values[version], values[milliseconds], values[knownReset])
}

internal object ActivityShape : FactShape<Fact.Activity>("activity") {
    private val activity = required("activity", Identifier) { it.activity }
    private val exercise = optional(EXERCISE, Identifier) { it.exercise }
    private val day = required(DAY, SmallWhole.DAY) { it.day }
    private val milliseconds = optional(MILLISECONDS, Whole.AMOUNT) { it.milliseconds }
    private val isSkipped = flag("skipped") { it.isSkipped }

    override fun build(values: Values) =
        Fact.Activity(values[activity], values[day], values[exercise], values[milliseconds], values[isSkipped])
}

internal object AmendmentShape : FactShape<Fact.Amendment>("amendment") {
    private val item = required(ITEM, Identifier) { it.item }
    private val answer = required("answer", AnswerReferenceValue) { it.answer }
    private val result = required(RESULT, ResultValue) { it.result }
    private val by = optional("by", Text) { it.by }
    private val parts = optional("parts", SomeIdentifiers) { it.parts }
    private val version = optional(VERSION, Identifier) { it.version }
    private val engine = optional("engine", Identifier) { it.engine }

    override fun build(values: Values) = Fact.Amendment(
        values[item], values[answer], values[result], values[by], values[parts], values[version], values[engine],
    )
}

internal object VoidShape : FactShape<Fact.Void>("void") {
    private val event =
        optional("event", EventReferenceValue) { (it.target as? VoidTarget.OneEvent)?.event }
    private val range = optional("range", RangeValue) { it.target as? VoidTarget.Range }
    private val import = optional("import", Identifier) { (it.target as? VoidTarget.WholeImport)?.id }

    override val subject get() = fields

    /** With none of the three, it undoes something that did not exist when this version was written. */
    override fun build(values: Values) = listOfNotNull(
        values[event]?.let(VoidTarget::OneEvent),
        values[range],
        values[import]?.let(VoidTarget::WholeImport),
    ).singleOrNull()?.let(Fact::Void)
}

internal object WithdrawalShape : FactShape<Fact.Withdrawal>("withdrawal") {
    private val exercise = required(EXERCISE, Identifier) { it.exercise }
    private val reason = optional(REASON, Text) { it.reason }
    private val version = optional(VERSION, Identifier) { it.version }

    override fun build(values: Values) = Fact.Withdrawal(values[exercise], values[reason], values[version])
}

internal object ResetShape : FactShape<Fact.Reset>("reset") {
    private val items = required("items", SomeIdentifiers) { it.items }
    private val section = optional(SECTION, Identifier) { it.section }
    private val knownReset = optional(KNOWN_RESET, Whole.ORDER) { it.knownReset }

    override val subject get() = listOf(section)
    override fun build(values: Values) = Fact.Reset(values[items], values[section], values[knownReset])
}

internal object ExclusionShape : FactShape<Fact.Exclusion>("exclusion") {
    private val item = required(ITEM, Identifier) { it.item }
    private val isExcluded = required("excluded", Flag) { it.isExcluded }
    private val knownReset = optional(KNOWN_RESET, Whole.ORDER) { it.knownReset }

    override fun build(values: Values) = Fact.Exclusion(values[item], values[isExcluded], values[knownReset])
}

internal object AdvanceShape : FactShape<Fact.Advance>("advance") {
    private val item = required(ITEM, Identifier) { it.item }
    private val due = required("due", SmallWhole.DAY) { it.due }
    private val reason = optional(REASON, Text) { it.reason }
    private val version = optional(VERSION, Identifier) { it.version }
    private val knownReset = optional(KNOWN_RESET, Whole.ORDER) { it.knownReset }

    override fun build(values: Values) =
        Fact.Advance(values[item], values[due], values[reason], values[version], values[knownReset])
}

internal object SettingShape : FactShape<Fact.Setting>("setting") {
    private val name = required("name", Identifier) { it.name }
    private val value = optional("value", AnyJson) { it.value }
    private val section = optional(SECTION, Identifier) { it.section }
    private val knownChange = optional("knownChange", Whole.ORDER) { it.knownChange }

    /** The settings that the engine reads, and what each one accepts. */
    val known: Map<String, FieldType<*>> = mapOf(
        Fact.Setting.TARGET_RETENTION to TargetRetention,
        Fact.Setting.DAILY_MINUTES to DailyMinutes,
        Fact.Setting.LIMIT_NEW_MATERIAL to Flag,
        Fact.Setting.EXAM_DATE to SmallWhole.DAY,
        Fact.Setting.STUDIED to Flag,
        Fact.Setting.LEAST_PRIORITY to Priority,
        Fact.Setting.SECTION_ORDER to Identifiers,
        Fact.Setting.PLAN_CHANGES to PlanChanges,
        Fact.Setting.TARGET_AFTER_CATCHING_UP to EarlierTargetValue,
    )

    override val subject get() = listOf(name, section)

    /** A name with a dot is that of an app. */
    override fun build(values: Values): Fact.Setting? {
        val name = values[name]
        val type = known[name]
        val given = values[value]
        if (type == null && '.' !in name) return null
        if (type != null && given != null && type.read(given) == null && type.isFromNewer(given)) return null
        return Fact.Setting(name, given, values[section], values[knownChange])
    }

    override fun problem(fact: Fact.Setting): String? {
        val value = fact.value
        val type = known[fact.name]
            ?: return if ('.' in fact.name) null else "The name of a setting of an app must have a dot: app.voice"
        return if (value == null || type.read(value) != null) null else "\"value\" must be ${type.expected}"
    }
}

internal object ImportShape : FactShape<Fact.Import>("import") {
    private val id = required("id", Identifier) { it.id }
    private val name = optional("name", Text) { it.name }
    private val day = required(DAY, SmallWhole.DAY) { it.day }
    private val study = optional("study", Identifier) { it.study }
    private val events = optional("events", ByName(SmallWhole.COUNT)) { it.events }

    override fun build(values: Values) =
        Fact.Import(values[id], values[day], values[name], values[study], values[events])
}

internal object BaselineShape : FactShape<Fact.Baseline>("baseline") {
    private val item = required(ITEM, Identifier) { it.item }
    private val day = required(DAY, SmallWhole.DAY) { it.day }
    private val version = optional(VERSION, Identifier) { it.version }
    private val through = required("through", Whole.ORDER) { it.through }
    private val practiceThrough = optional("practiceThrough", Whole.ORDER) { it.practiceThrough }
    private val due = required("due", DueDay) { it.due }
    private val stability = optional("stability", Stability) { it.stability }
    private val difficulty = optional("difficulty", Difficulty) { it.difficulty }
    private val model = optional("model", Identifier) { it.model }
    private val targetRetention = optional("targetRetention", TargetRetention) { it.targetRetention }
    private val personalFactor = optional("personalFactor", Factor) { it.personalFactor }
    private val step = optional("step", SmallWhole.POSITION) { it.step }
    private val isMastered = flag("mastered") { it.isMastered }
    private val isFailing = flag("failing") { it.isFailing }
    private val successes = usual("successes", SmallWhole.COUNT, 0) { it.successes }
    private val failures = usual("failures", SmallWhole.COUNT, 0) { it.failures }
    private val firstSeen = optional("firstSeen", SmallWhole.DAY) { it.firstSeen }

    override val subject get() = listOf(item, through)

    override fun problem(fact: Fact.Baseline) =
        if ((fact.stability == null) == (fact.difficulty == null)) null
        else "\"stability\" and \"difficulty\" go together, and one of them is missing"

    override fun build(values: Values) = Fact.Baseline(
        item = values[item],
        day = values[day],
        through = values[through],
        due = values[due],
        version = values[version],
        practiceThrough = values[practiceThrough],
        stability = values[stability],
        difficulty = values[difficulty],
        model = values[model],
        targetRetention = values[targetRetention],
        personalFactor = values[personalFactor],
        step = values[step],
        isMastered = values[isMastered],
        isFailing = values[isFailing],
        successes = values[successes],
        failures = values[failures],
        firstSeen = values[firstSeen],
    )
}

internal object PriorAnswerShape : FactShape<Fact.PriorAnswer>("prior-answer") {
    private val item = required(ITEM, Identifier) { it.item }
    private val exercise = optional(EXERCISE, Identifier) { it.exercise }
    private val day = required(DAY, SmallWhole.DAY) { it.day }
    private val result = required(RESULT, ResultValue) { it.result }
    private val milliseconds = optional(MILLISECONDS, Whole.AMOUNT) { it.milliseconds }
    private val predictedRecall = optional("predictedRecall", Probability) { it.predictedRecall }

    /** What the model expected is not something that happened, and another one can expect something else. */
    override val said get() = listOf(exercise, result, milliseconds)

    override fun build(values: Values) = Fact.PriorAnswer(
        values[item],
        values[day],
        values[result],
        values[exercise],
        values[milliseconds],
        values[predictedRecall],
    )
}

internal object SummaryShape : FactShape<Fact.Summary>("summary") {
    private val from = required("from", SmallWhole.DAY) { it.from }
    private val to = required("to", SmallWhole.DAY) { it.to }
    private val daysStudied = optional("daysStudied", SmallWhole.COUNT) { it.daysStudied }
    private val milliseconds = optional(MILLISECONDS, Whole.AMOUNT) { it.milliseconds }
    private val answers = optional("answers", SmallWhole.COUNT) { it.answers }
    private val successes = optional("successes", SmallWhole.COUNT) { it.successes }
    private val failures = optional("failures", SmallWhole.COUNT) { it.failures }

    override val subject get() = listOf(from, to)

    override fun problem(fact: Fact.Summary) =
        if (fact.from <= fact.to) null else "\"to\" cannot be before \"from\""

    override fun build(values: Values) = Fact.Summary(
        values[from],
        values[to],
        values[daysStudied],
        values[milliseconds],
        values[answers],
        values[successes],
        values[failures],
    )
}
