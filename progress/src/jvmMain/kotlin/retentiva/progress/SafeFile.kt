/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/. */

package retentiva.progress

import java.io.IOException
import java.nio.ByteBuffer
import java.nio.channels.FileChannel
import java.nio.file.FileSystemException
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.nio.file.StandardOpenOption

/**
 * Writes a file so that, whatever happens, there is always a whole one: the one that there was or the new one. It is
 * written aside, in the same folder, and takes the place of the other once it has reached the disk and has been read
 * back.
 *
 * It throws an [IOException] if it could not be written, and then the file is as it was. It is slow, so it should not
 * run in the thread of the screen. In a program, one file is written after another. Two programs must not write the
 * same file.
 */
@Throws(IOException::class)
fun writeSafely(file: Path, text: String) {
    val content = text.encodeToByteArray()
    synchronized(ONE_AT_A_TIME) { SafeWriter().write(file, content) }
}

/** Two writers of the same file would write over what the other has aside. */
private val ONE_AT_A_TIME = Any()

/** What it does to the disk, step by step. In the tests, one of them fails. */
internal open class SafeWriter {
    fun write(file: Path, content: ByteArray) {
        val target = file.toAbsolutePath()
        // Always the same name, so that one that was interrupted does not stay there forever.
        val aside = target.resolveSibling("${target.fileName}.part")
        try {
            save(aside, content)
            if (!read(aside).contentEquals(content)) throw IOException("What was written in $aside is not what it has")
            swap(aside, target)
        } catch (problem: IOException) {
            discard(aside)
            throw problem
        }
        saveFolder(target.parent)
    }

    private fun discard(aside: Path) {
        try {
            Files.deleteIfExists(aside)
        } catch (_: IOException) {
            // It takes little room, and the next time it is written over.
        }
    }

    protected open fun save(aside: Path, content: ByteArray) {
        val options = arrayOf(
            StandardOpenOption.CREATE, StandardOpenOption.TRUNCATE_EXISTING, StandardOpenOption.WRITE,
        )
        FileChannel.open(aside, *options).use { channel ->
            val pending = ByteBuffer.wrap(content)
            while (pending.hasRemaining()) channel.write(pending)
            channel.force(true)
        }
    }

    protected open fun read(aside: Path): ByteArray = Files.readAllBytes(aside)

    protected open fun swap(aside: Path, target: Path) {
        var attempts = 0
        while (true) {
            try {
                Files.move(aside, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
                return
            } catch (problem: FileSystemException) {
                // On Windows, a program that copies the folder can have the file open for a moment.
                if (++attempts == MOST_ATTEMPTS) throw problem
                pause()
            }
        }
    }

    protected open fun pause() = Thread.sleep(WAIT_BETWEEN_ATTEMPTS)

    /** So that the new name also reaches the disk. Windows does not need it, and does not allow it. */
    private fun saveFolder(folder: Path) {
        try {
            FileChannel.open(folder, StandardOpenOption.READ).use { it.force(true) }
        } catch (_: IOException) {
            // The file is whole in any case. At worst, after a power cut, it is the one before.
        }
    }

    private companion object {
        const val MOST_ATTEMPTS = 10
        const val WAIT_BETWEEN_ATTEMPTS = 50L
    }
}
