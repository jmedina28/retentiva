/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/. */

// The types of the other modules are exported too, in the same library.
@file:Suppress("NON_EXPORTABLE_TYPE")
@file:JsExport

package retentiva.forecast

import retentiva.memory.StudyCalendar
import retentiva.session.StudyDesk

/*
 * What a JavaScript program sees of a forecast, of whether the predictions were right and of what resists the learner.
 * A forecast takes a while, and there is only one thread for everything, so an app does it in pieces: between one and
 * the next, the page answers.
 */

/** From one value to another: eight of each ten rehearsals are inside. */
class PlainRange internal constructor(val low: Int, val middle: Int, val high: Int)

class PlainCourseForecast internal constructor(
    val course: String,
    /** A study day, or `null` if it is not reached. */
    val finished: PlainRange?,
    val exam: Int?,
    /** How many items would be recalled on the day of the exam, and how many would have been seen. */
    val recalled: PlainRange?,
    val seen: PlainRange?,
    val items: Int,
)

class PlainForecast internal constructor(
    val day: Int,
    /** `null` if nobody knows yet. Every day that has minutes was then counted, unless another share was given. */
    val shareOfDays: Double?,
    val courses: Array<PlainCourseForecast>,
    val finished: PlainRange?,
    val caughtUp: PlainRange?,
    /** The reviews of the next 30 days. */
    val reviews: PlainRange,
    val until: Int,
)

/** What to try in place of what the learner has now, and how. Anything can be left out. */
external interface ForecastOptions {
    /** Seven numbers, from Monday to Sunday. */
    val minutes: Array<Int>?
    val target: Double?
    val shareOfDays: Double?

    /** How many times it is rehearsed, and how many days at most. */
    val rehearsals: Int?
    val days: Int?
}

/**
 * The days to come, rehearsed little by little:
 *
 *     const forecast = StudyForecast.of(desk, today);
 *     while (!forecast.advance(20)) await new Promise((next) => setTimeout(next));
 *     show(forecast.result());
 */
class StudyForecast private constructor(private val rehearsal: ForecastRehearsal) {
    val isDone: Boolean get() = rehearsal.isDone

    /** From 0 to 1. */
    val progress: Double get() = rehearsal.progress

    /** Rehearses some more days. Gives whether there is nothing left. */
    fun advance(days: Int): Boolean = rehearsal.advance(days)

    /** What has come of what was already rehearsed. */
    fun result(): PlainForecast = plain(rehearsal.forecast())

    /** All of it at once. */
    fun finish(): PlainForecast = plain(rehearsal.finish())

    companion object {
        @JsStatic
        fun of(desk: StudyDesk, day: Int, options: ForecastOptions? = null): StudyForecast {
            require(js("Number.isInteger(day)").unsafeCast<Boolean>()) {
                "The day must be a whole number. See studyDay"
            }
            val given = options.orNull()
            val usual = ForecastNumbers()
            val whatIf = WhatIf(given?.minutes.orNull()?.toList(), given?.target.orNull(), given?.shareOfDays.orNull())
            val numbers = ForecastNumbers(
                given?.rehearsals.orNull() ?: usual.rehearsals, given?.days.orNull() ?: usual.days,
            )
            return StudyForecast(ForecastRehearsal(desk.planner, day, whatIf, numbers))
        }
    }
}

/** The answers in which what was expected was from [from] up to [to]. */
class PlainBand internal constructor(
    val from: Double, val to: Double, val answers: Int, val expected: Double, val recalled: Double,
)

/** A simpler way of predicting, and how it did in the same answers. The less loss, the better. */
class PlainRival internal constructor(
    val answers: Int,
    val loss: Double,
    val lossOfTheEngine: Double,
    /** `TOO_FEW`, `NOT_WORSE` or `CLEARLY_WORSE`: how the engine did against it. */
    val outcome: String,
)

class PlainCalibration internal constructor(
    val answers: Int,
    /** The average of what was expected, and the part that was recalled, from 0 to 1. */
    val expected: Double,
    val recalled: Double,
    val bands: Array<PlainBand>,
    /** The engine without the personal factor. */
    val withoutFactor: PlainRival,
    /** What the learner had recalled on earlier days. */
    val ownRate: PlainRival,
)

/** Whether what the engine expected of the answers was what happened, in all the courses together. */
fun calibrationOf(calendars: Array<StudyCalendar>): PlainCalibration =
    plain(calibrationOf(calendars.map { it.calendar }))

/** An item that is failed more than the rest are, by more than luck explains. */
class PlainResistance internal constructor(
    val item: String,
    val answers: Int,
    val failures: Int,
    /** How many failures were expected of this learner. */
    val expected: Double,
    /** The probability that this learner fails it as many times or more by luck. */
    val chance: Double,
)

/** The items of a course that resist the learner, the most unlikely first. */
fun keepsFailing(calendar: StudyCalendar): Array<PlainResistance> = keepsFailing(calendar.calendar)
    .map { PlainResistance(it.item, it.answers, it.failures, it.expected, it.chance) }.toTypedArray()
