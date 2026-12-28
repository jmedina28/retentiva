/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/. */

package retentiva.session

import java.util.concurrent.Callable
import java.util.concurrent.ForkJoinPool
import java.util.stream.Collectors

internal actual val STUDIES: Int = Integer.getInteger("studies", 3000)

/** With some of the processors, because the tests of the other modules run at the same time. */
internal actual fun <T> tryAll(numbers: IntRange, test: (Int) -> T): List<T> {
    val pool = ForkJoinPool(maxOf(1, Runtime.getRuntime().availableProcessors() / 3))
    val all = Callable { numbers.toList().parallelStream().map { test(it) }.collect(Collectors.toList()) }
    return try {
        pool.submit(all).get()
    } finally {
        pool.shutdown()
    }
}
