/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/. */

package retentiva.progress

/** What could be read of some lines that an app saved one by one. */
class SavedLines internal constructor(
    val events: List<Event>,
    /** Which lines could not be read, counting from 1. The last one may have been left half written. */
    val damagedLines: List<Int>,
)

/**
 * Reads events that were saved one in each line, without a header or an end line: the store of an app that adds a line
 * for each event. Blank lines do not matter. It never throws, and what cannot be read is said.
 *
 * Write a line break before each event as well as after it. Then a line that was left half written by a power cut does
 * not spoil the next one.
 */
fun readSavedLines(text: String): SavedLines {
    val events = mutableListOf<Event>()
    val damaged = mutableListOf<Int>()
    text.split('\n').forEachIndexed { n, line ->
        if (line.all { it == ' ' || it == '\t' || it == '\r' }) return@forEachIndexed
        val event = readEvent(line).event
        if (event != null) events += event else damaged += n + 1
    }
    return SavedLines(events, damaged)
}
