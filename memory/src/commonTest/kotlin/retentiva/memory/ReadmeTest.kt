/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/. */

package retentiva.memory

import retentiva.course.readCourse
import retentiva.example.Study
import retentiva.progress.AnswerResult
import kotlin.test.Test
import kotlin.test.assertEquals

class ReadmeTest {
    @Test
    fun theExampleOfTheReadmeWorks() {
        val example = readProjectFile("README.md").substringAfterLast("```kotlin\n").substringBefore("```")
        val source = readProjectFile("memory/src/commonTest/kotlin/retentiva/example/StudyExample.kt")
        assertEquals(source.substring(source.indexOf("import retentiva")), example)
        val course = readCourse(readProjectFile("examples/us-constitution/course.json")).course!!
        var saved = ""
        val study = Study(course, saved) { saved += it }
        val time = 1_800_000_000_000
        assertEquals(20837, study.answer("a1.s1.text", "a1.s1.text-1", AnswerResult.CORRECT, day = 20833, time = time))
        // With what was saved, the same is known, even if something was left half written.
        val again = Study(course, saved + "\n{\"kind\":\"ans") {}
        assertEquals(emptyList(), again.dueOn(20836))
        assertEquals(listOf("a1.s1.text"), again.dueOn(20837))
    }
}
