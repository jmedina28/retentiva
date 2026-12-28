/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/. */

package retentiva.simulator

@JsModule("node:fs")
private external object FileSystem {
    fun readFileSync(path: String, encoding: String): String
}

@JsModule("node:process")
private external object Process {
    val env: dynamic
}

private fun file(path: String) = "${Process.env.ROOT}/$path"

internal actual fun readProjectFile(path: String): String = FileSystem.readFileSync(file(path), "utf8")
