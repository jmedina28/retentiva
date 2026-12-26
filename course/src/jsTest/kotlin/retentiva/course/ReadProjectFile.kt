/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/. */

package retentiva.course

@JsModule("node:fs")
private external object FileSystem {
    fun readFileSync(path: String, encoding: String): String
    fun existsSync(path: String): Boolean
}

@JsModule("node:process")
private external object Process {
    val env: dynamic
}

private fun file(path: String) = "${Process.env.ROOT}/$path"

internal actual fun readProjectFile(path: String): String = FileSystem.readFileSync(file(path), "utf8")

internal actual fun existsInProject(path: String): Boolean = FileSystem.existsSync(file(path))

internal actual fun normalize(text: String, form: String): String = text.asDynamic().normalize(form) as String
