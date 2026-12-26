/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/. */

/* The example of the README, from the first import to the end. A test checks that the two are the same. */
package retentiva.example

import kotlinx.serialization.json.JsonPrimitive
import retentiva.course.Course
import retentiva.grading.Attempt
import retentiva.grading.Grader
import retentiva.grading.Grading
import retentiva.memory.ReviewCalendar
import retentiva.memory.syllabus
import retentiva.progress.History
import retentiva.progress.readSavedLines
import retentiva.progress.writeEvent

/** What a learner knows of a course. The app keeps the text, and gives the time and the study day. */
class Study(private val course: Course, savedText: String, private val save: (String) -> Unit) {
    private val history = History(study = "s-7f3a9c").apply { add(course.id, readSavedLines(savedText).events) }
    private val calendar = ReviewCalendar(history, course.id, course.syllabus())
    private val grader = Grader(course)

    /** Grades what the learner has written, and records it. */
    fun answer(exercise: String, text: String, day: Int, time: Long): Grading {
        val grading = grader.grade(exercise, Attempt(JsonPrimitive(text)))
        val event = calendar.eventFor(grading.answerOn(day), time, device = "d-41c8")
        // Save it first. If that fails, nothing has happened.
        save("\n${writeEvent(event)}\n")
        calendar.update(history.add(course.id, listOf(event)))
        return grading
    }

    fun dueOn(day: Int): List<String> = calendar.dueOn(day).map { it.item }
}
