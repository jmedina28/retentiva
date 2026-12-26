/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/. */

package retentiva.grading

internal actual val STUDIES: Int = 300

internal actual fun <T> tryAll(numbers: IntRange, test: (Int) -> T): List<T> = numbers.map(test)
