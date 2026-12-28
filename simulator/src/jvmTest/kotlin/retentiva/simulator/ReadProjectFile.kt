/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/. */

package retentiva.simulator

import java.io.File

private fun file(path: String) = File(System.getProperty("root"), path)

internal actual fun readProjectFile(path: String): String = file(path).readText()
