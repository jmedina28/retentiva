/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/. */

package retentiva.session

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonPrimitive
import retentiva.course.Course
import retentiva.course.Task
import retentiva.course.WrittenText
import retentiva.progress.AnswerResult
import retentiva.progress.Fact
import retentiva.progress.LogHistory
import retentiva.textmap.textMap

/** In how many days, and how many times, two items have to be given for each other to be shown together. */
private const val DAYS = 90
private const val TIMES = 2

/** Which items of a course the learner gives one for the other, according to what was answered. */
internal class Confusions(private val course: Course, private val log: () -> LogHistory) {
    constructor(own: CourseToStudy) : this(own.course, { own.calendar.history.log(own.calendar.course) })

    /** The first item that has each accepted answer. */
    private val itemWith by lazy {
        val items = textMap<String>()
        val retired = textMap<Unit>()
        for (item in course.items) if (item.retired == true) retired[item.id] = Unit
        val answers = textMap<MutableList<String>>()
        for (exercise in course.exercises) if (exercise.retired != true && retired[exercise.item] == null) {
            val own = answers[exercise.item] ?: mutableListOf<String>().also { answers[exercise.item] = it }
            own += accepted(exercise.task)
        }
        for (item in course.items) for (answer in answers[item.id].orEmpty()) {
            val key = keyOf(answer)
            if (key.isNotEmpty() && items[key] == null) items[key] = item.id
        }
        items
    }
    private val exercises by lazy {
        textMap<Task>().also { all -> for (one in course.exercises) all[one.id] = one.task }
    }

    /**
     * The other item, if the learner has just given one for the other and it had already happened. The answer may be
     * in the history already or not.
     */
    fun confusedWith(answer: Fact.Answer, day: Int): String? {
        val other = given(answer) ?: return null
        var times = 1
        for (entry in log().validEntries) {
            val fact = entry.event.fact as? Fact.Answer ?: continue
            if (fact.day !in day - DAYS + 1..day || fact.result != AnswerResult.INCORRECT || fact == answer) continue
            if (fact.sessionStart == answer.sessionStart && isSame(fact, answer)) continue
            val isOne = fact.item == answer.item && given(fact) == other
            if (isOne || fact.item == other && given(fact) == answer.item) times++
        }
        return other.takeIf { times >= TIMES }
    }

    /** The same answer once it is saved, with its date and what decided it. */
    private fun isSame(saved: Fact.Answer, answer: Fact.Answer) = saved.item == answer.item &&
        saved.exercise == answer.exercise && saved.milliseconds == answer.milliseconds &&
        saved.isRepeat == answer.isRepeat && saved.response == answer.response

    /** The item whose answer was given in place of the right one. */
    private fun given(answer: Fact.Answer): String? {
        if (answer.isBlank) return null
        val task = exercises[answer.exercise] ?: return null
        val own = accepted(task).map(::keyOf)
        return written(task, answer.response).map(::keyOf).filter { it.isNotEmpty() && it !in own }
            .firstNotNullOfOrNull { itemWith[it] }?.takeIf { it != answer.item }
    }

    private fun accepted(task: Task): List<String> = when (task) {
        is Task.ShortAnswer -> task.answers
        is Task.GapFill -> task.gaps.flatten()
        is Task.Choice -> (task.correctOptions ?: listOfNotNull(task.correct))
            .mapNotNull { task.options.getOrNull(it)?.text }
        else -> emptyList()
    }

    private fun written(task: Task, response: JsonElement?): List<String> = when (task) {
        is Task.ShortAnswer, is Task.GapFill, is Task.Choice -> when (response) {
            is JsonPrimitive -> listOfNotNull(response.content.takeIf { response.isString })
            is JsonArray -> response.mapNotNull { (it as? JsonPrimitive)?.takeIf { one -> one.isString }?.content }
            else -> emptyList()
        }
        else -> emptyList()
    }

    /** Two texts that grading would not tell apart have the same one. */
    private fun keyOf(text: String): String = WrittenText(text).words.joinToString(" ") { it.text }
}
