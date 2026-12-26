/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/. */

/* The example of the README, from the first import to the end. A test checks that the two are the same. */
package retentiva.example

import retentiva.course.findWarnings
import retentiva.course.readCourse
import retentiva.course.validate
import retentiva.course.writeCourse

fun check(text: String): String? {
    val result = readCourse(text)
    for (problem in validate(result)) println("Line ${problem.location.line}: ${problem.message}")
    for (warning in findWarnings(result)) println("${warning.kind.description}: ${warning.count}")
    // There is no course if part of the text could not be understood.
    val course = result.course ?: return null
    return writeCourse(course.copy(name = "Another name"))
}
