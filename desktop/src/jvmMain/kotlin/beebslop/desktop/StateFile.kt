// SPDX-FileCopyrightText: 2026 The Beebslop contributors
// SPDX-License-Identifier: BSD-3-Clause

package beebslop.desktop

import beebslop.bbc.BbcSnapshot
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream

/**
 * Save states on disk: a [BbcSnapshot], gzipped. The one Beebslop saves
 * on quitting and resumes from is [resumeFile]; others are named by the user.
 */
object StateFile {
    const val EXTENSION = "beebstate"

    /** The largest file read: a full machine with two double-sided discs and a long tape fits easily. */
    private const val MAX_BYTES = 64L shl 20

    /** Where the state to resume from is kept: beside the Master's CMOS RAM, in ~/.beebslop. */
    fun resumeFile(): File = File(System.getProperty("user.home"), ".beebslop/resume.$EXTENSION")

    /** @throws IOException if it can't be read or isn't a save state this version can resume. */
    fun load(file: File): BbcSnapshot {
        if (file.length() > MAX_BYTES) throw IOException("${file.name} is too big for a save state")
        val bytes = try {
            GZIPInputStream(file.inputStream()).use { it.readBytes() }
        } catch (e: java.util.zip.ZipException) {
            throw IOException("${file.name} is not a Beebslop save state", e)
        }
        return try {
            BbcSnapshot.parse(bytes)
        } catch (e: IllegalArgumentException) {
            throw IOException(e.message, e)
        }
    }

    /** Writes [snapshot] to [file], replacing the file only once it is all written. */
    fun save(snapshot: BbcSnapshot, file: File) {
        val target = file.absoluteFile
        target.parentFile?.mkdirs()
        val temporary = File(target.parentFile, ".${target.name}.tmp")
        GZIPOutputStream(temporary.outputStream()).use { it.write(snapshot.toBytes()) }
        Files.move(temporary.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
    }
}
