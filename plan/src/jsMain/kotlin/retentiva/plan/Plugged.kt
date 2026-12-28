/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/. */

package retentiva.plan

import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import retentiva.course.Activity
import retentiva.textmap.EngineInternal

/* From what an app gives in JavaScript to what the planner uses. */

/** What Kotlin takes for a missing argument becomes `null`. */
private fun <T : Any> T?.orNull(): T? = if (this == undefined) null else this

/** What is misspelled would be ignored, and nobody would notice. */
@EngineInternal
fun numbersOf(own: NumbersOfAnApp?): PlanNumbers {
    val usual = PlanNumbers()
    if (own.orNull() == null) return usual
    val known = js("Object.keys(own)").unsafeCast<Array<String>>()
    val names = listOf(
        "minutes", "shortfall", "lastReviews", "fewestReviews", "excess", "daysToWait", "daysToWaitForALongerDay",
        "longReview", "minutesOfLongReview", "daysBetweenLongReviews", "daysOfTurns", "daysToAskWhatWasShown",
        "questionsOfPractice", "minutesOfExternal", "earlyApply", "recallOfNew", "timesExpected", "targetAfterBreak",
    )
    val unknown = known.firstOrNull { it !in names }
    require(unknown == null) { "There is no number \"$unknown\" in the planner. It has ${names.joinToString()}" }
    for (name in known) {
        val value = own.asDynamic()[name]
        require(value == undefined || js("Number.isFinite(value)").unsafeCast<Boolean>()) {
            "\"$name\" must be a number"
        }
    }
    val given = own!!
    return PlanNumbers(
        given.minutes.orNull() ?: usual.minutes,
        given.shortfall.orNull() ?: usual.shortfall,
        given.lastReviews.orNull() ?: usual.lastReviews,
        given.fewestReviews.orNull() ?: usual.fewestReviews,
        given.excess.orNull() ?: usual.excess,
        given.daysToWait.orNull() ?: usual.daysToWait,
        given.daysToWaitForALongerDay.orNull() ?: usual.daysToWaitForALongerDay,
        given.longReview.orNull() ?: usual.longReview,
        given.minutesOfLongReview.orNull() ?: usual.minutesOfLongReview,
        given.daysBetweenLongReviews.orNull() ?: usual.daysBetweenLongReviews,
        given.daysOfTurns.orNull() ?: usual.daysOfTurns,
        given.daysToAskWhatWasShown.orNull() ?: usual.daysToAskWhatWasShown,
        given.questionsOfPractice.orNull() ?: usual.questionsOfPractice,
        given.minutesOfExternal.orNull() ?: usual.minutesOfExternal,
        given.earlyApply.orNull() ?: usual.earlyApply,
        given.recallOfNew.orNull() ?: usual.recallOfNew,
        given.timesExpected.orNull() ?: usual.timesExpected,
        given.targetAfterBreak.orNull() ?: usual.targetAfterBreak,
    )
}

/** The function of an app, which receives and gives activities with the fields that they have in a course. */
@EngineInternal
fun activitiesOf(change: ((String, Int, Array<Any>) -> Array<Any>)?): ActivitiesOfTheApp? {
    val own = change.orNull() ?: return null
    return ActivitiesOfTheApp { course, day, activities ->
        val plain = activities.map { JSON.parse<Any>(Json.encodeToString(Activity.serializer(), it)) }.toTypedArray()
        Json.decodeFromString(ListSerializer(Activity.serializer()), JSON.stringify(own(course.id, day, plain)))
    }
}
