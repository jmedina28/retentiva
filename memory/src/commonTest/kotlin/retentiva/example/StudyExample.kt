/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/. */

/* The example of the README, from the first import to the end. A test checks that the two are the same. */
package retentiva.example

import retentiva.course.Course
import retentiva.memory.ReviewCalendar
import retentiva.memory.syllabus
import retentiva.progress.AnswerResult
import retentiva.progress.Fact
import retentiva.progress.History
import retentiva.progress.readSavedLines
import retentiva.progress.writeEvent

/** What a learner knows of a course. The app keeps the text, and gives the time and the study day. */
class Study(private val course: Course, savedText: String, private val save: (String) -> Unit) {
    private val history = History(study = "s-7f3a9c").apply { add(course.id, readSavedLines(savedText).events) }
    private val calendar = ReviewCalendar(history, course.id, course.syllabus())

    /** Records an answer. Gives the study day on which the item comes back. */
    fun answer(item: String, exercise: String, result: AnswerResult, day: Int, time: Long): Int? {
        val event = calendar.eventFor(Fact.Answer(item, exercise, day, result), time, device = "d-41c8")
        // Save it first. If that fails, nothing has happened.
        save("\n${writeEvent(event)}\n")
        calendar.update(history.add(course.id, listOf(event)))
        return calendar.state(item)?.due
    }

    fun dueOn(day: Int): List<String> = calendar.dueOn(day).map { it.item }
}
