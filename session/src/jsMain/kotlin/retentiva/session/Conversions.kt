/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/. */

package retentiva.session

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import retentiva.course.Exercise
import retentiva.course.Item
import retentiva.course.Passage
import retentiva.course.Reading
import retentiva.plan.SettingOf
import retentiva.progress.EventsToSave
import retentiva.progress.LinesToSave
import retentiva.progress.writeEvent

/* From what an app gives in JavaScript to what the engine uses, and back. */

internal fun <T : Any> T?.orNull(): T? = if (this == undefined) null else this

internal fun plain(setting: SettingOf): PlainSettingOf {
    val fact = js("{}")
    fact.kind = "setting"
    fact.name = setting.fact.name
    // Without a value, it goes back to what the course proposes.
    setting.fact.value?.let { fact.value = JSON.parse<Any?>(it.toString()) }
    setting.fact.section?.let { fact.section = it }
    return PlainSettingOf(setting.course, fact.unsafeCast<Any>())
}

internal fun plain(events: List<EventsToSave>): Array<LinesToSave> = events.groupBy { it.course }
    .map { (course, own) -> LinesToSave(course, own.flatMap { it.events }.map(::writeEvent).toTypedArray()) }
    .toTypedArray()

internal fun plain(item: Item): Any = JSON.parse(Json.encodeToString(Item.serializer(), item))
internal fun plain(exercise: Exercise): Any = JSON.parse(Json.encodeToString(Exercise.serializer(), exercise))
internal fun plain(reading: Reading): Any = JSON.parse(Json.encodeToString(Reading.serializer(), reading))
internal fun plain(passage: Passage): Any = JSON.parse(Json.encodeToString(Passage.serializer(), passage))

/** Some clocks give fractions. */
internal fun wholeOf(milliseconds: Double): Long {
    require(jsTypeOf(milliseconds) == "number" && milliseconds.isFinite()) { "The time taken must be a number" }
    return js("Math.round")(milliseconds).unsafeCast<Double>().toLong()
}

internal fun momentOf(moment: MomentOfADay): Moment {
    val day = moment.day.unsafeCast<Any?>()
    require(js("Number.isInteger(day)").unsafeCast<Boolean>()) { "The moment must say its study day. See studyDay" }
    require(jsTypeOf(moment.device) == "string" && moment.device.isNotEmpty()) { "The moment must say its device" }
    return Moment(wholeOf(moment.time), moment.day, moment.device, moment.deviceType.orNull())
}

internal fun jsonOf(value: Any?): JsonElement? {
    if (value == null) return null
    val text = JSON.stringify(value).unsafeCast<String?>()
    return Json.parseToJsonElement(requireNotNull(text) { "The inputs cannot be written as JSON" })
}
