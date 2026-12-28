/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/. */

package retentiva.forecast

/* From what an app gives in JavaScript to what the engine uses, and back. */

internal fun <T : Any> T?.orNull(): T? = if (this == undefined) null else this

internal fun plain(range: Range?): PlainRange? = range?.run { PlainRange(low, middle, high) }

internal fun plain(forecast: Forecast): PlainForecast = forecast.run {
    PlainForecast(
        day, shareOfDays,
        courses.map {
            PlainCourseForecast(it.course, plain(it.finished), it.exam, plain(it.recalled), plain(it.seen), it.items)
        }.toTypedArray(),
        plain(finished), plain(caughtUp), plain(reviews)!!, until,
    )
}

private fun plain(rival: Rival): PlainRival =
    rival.run { PlainRival(answers, loss, lossOfTheEngine, outcome.name) }

internal fun plain(calibration: Calibration): PlainCalibration = calibration.run {
    PlainCalibration(
        answers, expected, recalled,
        bands.map { PlainBand(it.from, it.to, it.answers, it.expected, it.recalled) }.toTypedArray(),
        plain(withoutFactor), plain(ownRate),
    )
}
