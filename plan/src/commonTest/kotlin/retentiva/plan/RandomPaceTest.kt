/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/. */

package retentiva.plan

import retentiva.course.Course
import retentiva.course.readCourse
import retentiva.progress.AnswerResult
import retentiva.progress.Event
import retentiva.progress.Fact
import retentiva.progress.History
import retentiva.progress.SessionKind
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class RandomPaceTest {
    private fun course(id: String): Course {
        val tasks = listOf(
            """"type": "true-false", "statement": "s", "isTrue": true""",
            """"type": "choice", "options": ["a", "b"], "correct": 0""",
            """"type": "short-answer", "answerKind": "sentence", "answers": ["a"]""",
            """"type": "gap-fill", "text": "[[1]]", "gaps": [["a"]]""",
            """"type": "order", "steps": ["a", "b", "c"]""",
            """"type": "external", "kind": "essay"""",
        )
        val exercises = tasks.mapIndexed { n, task ->
            """{ "id": "x$n", "item": "i$n", "level": "recall", "prompt": "?", $task }"""
        }
        val items = List(tasks.size) {
            """{ "id": "i$it", "introduction": { "text": "${"word ".repeat(it * 9)}" } }"""
        }
        val readings = List(3) {
            val text = "word これ — ".repeat(it * 40)
            """{ "id": "r$it", "title": "R", "passages": [{ "id": "1", "text": "$text" }] }"""
        }
        val written = """{ "format": 1, "id": "$id", "name": "C", "items": $items, "exercises": $exercises,
            "readings": $readings }"""
        return readCourse(written).course!!
    }

    private fun Random.milliseconds(): Long? = when (nextInt(12)) {
        0 -> null
        1 -> 0
        2 -> 1_800_000
        else -> nextLong(1, 90_000)
    }

    private fun Random.fact(day: Int): Fact = when (nextInt(12)) {
        0 -> Fact.Introduction("i${nextInt(7)}", day, milliseconds = milliseconds())
        1 -> Fact.Reading("r${nextInt(4)}", day, milliseconds = milliseconds())
        2 -> Fact.Activity("essay", day, milliseconds = milliseconds())
        3 -> Fact.Exclusion("i${nextInt(3)}", nextBoolean())
        else -> {
            val n = if (nextInt(3) == 0) nextInt(7) else 0
            Fact.Answer(
                "i$n", "x$n", day, AnswerResult.entries.random(this), milliseconds = milliseconds(),
                session = if (nextInt(5) == 0) SessionKind.entries.random(this) else SessionKind.DAILY,
                sessionStart = if (nextInt(6) == 0) null else day.toLong(), isRepeat = nextBoolean(),
            )
        }
    }

    private fun Random.study(courses: List<Course>): Pace {
        val history = History("s")
        var time = 1_799_971_200_000
        var order = 0L
        // Some histories are longer than what is averaged.
        val events = List(if (nextInt(6) == 0) nextInt(400, 900) else nextInt(60)) {
            // At times nothing goes by, so that events of both courses and devices share their moment.
            time += if (nextInt(8) == 0) 0 else nextLong(-20_000, 200_000)
            order = maxOf(time, order + if (nextInt(8) == 0) 0 else 1)
            val course = courses.random(this).id
            course to Event(time, fact((time / 86_400_000).toInt()), order, listOf("a", "b").random(this))
        }
        for (course in courses) history.add(course.id, events.filter { it.first == course.id }.map { it.second })
        return paceOf(courses.map { StudiedCourse(it, history.log(it.id)) })
    }

    /** Every platform says the same, to the last digit. The number is the one that the JVM gave. */
    @Test
    fun everyPlatformGivesTheSame() {
        val courses = listOf(course("c"), course("d"))
        var digest = 0L
        var changed = 0
        for (seed in 1..300) {
            val pace = Random(seed).study(courses)
            val course = courses.first()
            val numbers = course.exercises.flatMap {
                listOf(pace.toAsk(it, true), pace.toAsk(it, false), pace.toReview(it, 0.83))
            } + course.readings!!.map(pace::toRead) + course.items.map(pace::toIntroduce) + pace.moreTimesAfterFailure
            if (pace.moreTimesAfterFailure != 1.3) changed++
            for (number in numbers) for (character in number.toBits().toString(16)) {
                digest = digest * 31 + character.code
            }
        }
        assertTrue(changed > 200, "Only $changed")
        assertEquals("-6f50fedc0526e2a2", digest.toString(16))
    }
}
