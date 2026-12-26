/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/. */

package retentiva.progress

import java.io.IOException
import java.nio.file.AccessDeniedException
import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class SafeFileTest {
    private val folder: Path = Files.createTempDirectory("retentiva")
    private val file = folder.resolve("backup.jsonl")
    private fun content(path: Path = file) = String(Files.readAllBytes(path), Charsets.UTF_8)
    private fun names() = Files.newDirectoryStream(folder).use { all -> all.map { "${it.fileName}" }.sorted() }

    @AfterTest
    fun clean() {
        Files.newDirectoryStream(folder).use { all -> all.forEach(Files::delete) }
        Files.delete(folder)
    }

    @Test
    fun itWritesTheTextAndLeavesNothingElse() {
        writeSafely(file, "le pain\n")
        assertEquals("le pain\n", content())
        writeSafely(file, "la crème 🥐\n")
        assertEquals("la crème 🥐\n", content())
        writeSafely(file, "")
        assertEquals("", content())
        assertEquals(listOf("backup.jsonl"), names())
    }

    /** What is in the file, and what is left aside, when the power goes off in the middle of a step. */
    private fun cut(writer: SafeWriter): Pair<String, List<String>> {
        writeSafely(file, "old")
        assertFailsWith<PowerCut> { writer.write(file, "new and longer".toByteArray()) }
        val left = content() to names()
        // The next time it is written as if nothing had happened.
        writeSafely(file, "newer")
        assertEquals("newer", content())
        assertEquals(listOf("backup.jsonl"), names())
        return left
    }

    private class PowerCut : Error()

    @Test
    fun aWriteThatIsCutLeavesAWholeFile() {
        val aside = listOf("backup.jsonl", "backup.jsonl.part")
        assertEquals("old" to aside, cut(object : SafeWriter() {
            override fun save(aside: Path, content: ByteArray) {
                super.save(aside, content.copyOf(content.size / 2))
                throw PowerCut()
            }
        }))
        assertEquals("old" to aside, cut(object : SafeWriter() {
            override fun read(aside: Path) = throw PowerCut()
        }))
        assertEquals("old" to aside, cut(object : SafeWriter() {
            override fun swap(aside: Path, target: Path) = throw PowerCut()
        }))
        assertEquals("new and longer" to listOf("backup.jsonl"), cut(object : SafeWriter() {
            override fun swap(aside: Path, target: Path) {
                super.swap(aside, target)
                throw PowerCut()
            }
        }))
    }

    /** If the disk does not keep what it was given, the good file stays. */
    @Test
    fun whatIsReadBackHasToBeWhatWasWritten() {
        writeSafely(file, "old")
        val damaged = object : SafeWriter() {
            override fun save(aside: Path, content: ByteArray) = super.save(aside, content.copyOf(2))
        }
        assertFailsWith<IOException> { damaged.write(file, "new".toByteArray()) }
        assertEquals("old", content())
        assertEquals(listOf("backup.jsonl"), names())
    }

    /** Another program can have it open for a moment. */
    @Test
    fun itTriesAgainIfTheFileIsBusy() {
        class Busy(private var times: Int) : SafeWriter() {
            var pauses = 0
            override fun pause() {
                pauses++
                if (--times == 0) Files.delete(file.resolve("inside")).also { Files.delete(file) }
            }
        }
        // A folder with something inside cannot be replaced by a file.
        fun occupy() = Files.createDirectory(file).also { Files.createFile(file.resolve("inside")) }
        occupy()
        val short = Busy(times = 3).also { it.write(file, "new".toByteArray()) }
        assertEquals("new" to 3, content() to short.pauses)
        Files.delete(file)
        occupy()
        val long = Busy(times = 100)
        assertFailsWith<IOException> { long.write(file, "new".toByteArray()) }
        assertEquals(9, long.pauses)
        Files.delete(file.resolve("inside"))
    }

    @Test
    fun itSaysThatItCannotBeWritten() {
        assertFailsWith<IOException> { writeSafely(folder.resolve("missing").resolve("a"), "x") }
    }
}
