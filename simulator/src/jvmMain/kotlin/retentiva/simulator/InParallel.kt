/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/. */

package retentiva.simulator

import java.util.stream.Collectors

internal actual fun <T> inParallel(count: Int, work: (Int) -> T): List<T> =
    List(count) { it }.parallelStream().map { work(it) }.collect(Collectors.toList())
