/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/. */

package retentiva.memory

import retentiva.progress.writeEvent
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** How many random studies are tried. In JavaScript they take several times longer. */
internal expect val STUDIES: Int

/** Tries every one, several at the same time if the platform can. */
internal expect fun <T> tryAll(numbers: IntRange, test: (Int) -> T): List<T>

class RandomStudiesTest {
    private fun rebuilt(lines: List<Pair<String?, String>>, courses: Map<String, SmallCourse>): Map<String, String> {
        val history = Device.historyOf(lines)
        return courses.mapValues { (name, course) -> describe(ReviewCalendar(history, name, course), course) }
    }

    /** Only the first line that is not the same, because there are many. */
    private fun assertSame(expected: Map<String, String>, actual: Map<String, String>, what: String) {
        if (expected == actual) return
        for ((course, text) in expected) {
            val lines = text.lines()
            val others = actual.getValue(course).lines()
            val n = lines.indices.first { lines[it] != others.getOrNull(it) || it == lines.lastIndex }
            assertEquals(lines[n], others.getOrNull(n), "$what, course $course, line $n")
        }
    }

    private fun Device.describe(courses: Map<String, SmallCourse>) = courses.mapValues { (name, course) ->
        describe(calendars.getValue(name), course)
    }

    /**
     * What each device keeps up to date is what comes out of its events, whether it opened a snapshot or not. Once they
     * have exchanged everything, all of them know the same, whatever the order in which it arrived. Nothing is lost.
     */
    @Test
    fun everyDeviceEndsWithTheSame() {
        val times = tryAll(1..STUDIES, ::endWithTheSame)
        // Both ways have to be tried.
        val quick = times.sumOf { it.first }
        val whole = times.sumOf { it.second }
        assertTrue(quick > STUDIES && whole > STUDIES / 10, "$quick without the whole history and $whole with it")
    }

    /** Gives how many times something was added without the whole history, and how many it was needed. */
    private fun endWithTheSame(seed: Int): Pair<Int, Int> {
        val study = RandomStudy(seed)
        val courses = study.courses
        for (device in study.devices) {
            val expected = rebuilt(device.saved, courses)
            if (!device.history.isWhole) {
                val withoutHistory = Device.historyOf(device.saved).let { history ->
                    courses.mapValues { describe(ReviewCalendar(history, it.key, it.value), it.value, false) }
                }
                val quickly = courses.mapValues { describe(device.calendars.getValue(it.key), it.value, false) }
                assertSame(withoutHistory, quickly, "From a snapshot, ${device.name} with seed $seed")
                device.openWhole()
            }
            assertSame(expected, device.describe(courses), "Up to date, ${device.name} with seed $seed")
        }
        val files = study.devices.map { it.file() }
        for (device in study.devices) for (file in files) device.receive(file)
        val expected = rebuilt(study.devices.flatMap { it.saved }.shuffled(Random(seed)), courses)
        for (device in study.devices) {
            assertSame(expected, device.describe(courses), "Merged, ${device.name} with seed $seed")
            assertEquals(0, files.sumOf(device::receive), "Merged once more, ${device.name} with seed $seed")
        }
        val everything = study.devices.flatMap { it.saved }.map { (course, line) -> course to plain(line) }.toSet()
        for (device in study.devices) {
            val kept = (device.history.courseNames + null).flatMap { course ->
                device.history.log(course).events.map { course to plain(writeEvent(it)) }
            }.toSet()
            assertEquals(everything, kept, "What ${device.name} keeps with seed $seed")
        }
        return study.devices.sumOf { it.timesQuick } to study.devices.sumOf { it.timesWhole }
    }

    /** What an import brought is not saved again if the same thing was also recorded here. */
    private fun plain(line: String) = writeEvent(Device.read(line).copy(origin = emptyList()))

    /** The same on every platform, to the last digit. The number is the one that the JVM gave. */
    @Test
    fun everyPlatformGivesTheSame() {
        var digest = 0L
        for (seed in 1..150) {
            val study = RandomStudy(seed, restarts = false)
            for (device in study.devices) for (text in device.describe(study.courses).values) {
                for (character in text) digest = digest * 31 + character.code
            }
        }
        assertEquals("-42122bca9014c411", digest.toString(16))
    }
}
