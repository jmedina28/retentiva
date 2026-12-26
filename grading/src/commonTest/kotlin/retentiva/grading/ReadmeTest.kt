/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/. */

package retentiva.grading

import kotlinx.serialization.json.JsonPrimitive
import retentiva.course.readCourse
import retentiva.example.Study
import retentiva.progress.AnswerResult
import kotlin.test.Test
import kotlin.test.assertEquals

class ReadmeTest {
    @Test
    fun theExampleOfTheReadmeWorks() {
        val example = readProjectFile("README.md").substringAfterLast("```kotlin\n").substringBefore("```")
        val source = readProjectFile("grading/src/commonTest/kotlin/retentiva/example/StudyExample.kt")
        assertEquals(source.substring(source.indexOf("import kotlinx")), example)
        val course = readCourse(readProjectFile("examples/us-constitution/course.json")).course!!
        var saved = ""
        val study = Study(course, saved) { saved += it }
        val grading = study.answer("a1.s2.age-1", "25 years", day = 20833, time = 1_800_000_000_000)
        assertEquals(AnswerResult.CORRECT, grading.result)
        assertEquals(JsonPrimitive("25"), grading.verdict.solution)
        // With what was saved, the same is known, even if something was left half written.
        val again = Study(course, saved + "\n{\"kind\":\"ans") {}
        assertEquals(emptyList(), again.dueOn(20836))
        assertEquals(listOf("a1.s2.age"), again.dueOn(20837))
    }
}
