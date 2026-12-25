// SPDX-FileCopyrightText: 2026 The Beebslop contributors
// SPDX-License-Identifier: BSD-3-Clause

package beebslop.host

import beebslop.bbc.BbcMachine
import beebslop.bbc.BbcModel
import java.io.File
import java.io.IOException

/**
 * The ROMs (© Acorn), read as each model needs them:
 *
 * | Model | Files |
 * |---|---|
 * | A | `os.rom` (MOS 1.20), `basic.rom` (BASIC II) |
 * | B | as the A, and `dnfs.rom` (DNFS 1.20) for the disc interface |
 * | B+64, B+128 | `bplus/os.rom` (MOS 2.00), `basic.rom`, `bplus/dfs.rom` (DFS 2.26) |
 * | Master 128 | `master/mos.rom` (MOS 3.20) and its paged ROMs: `dfs.rom`, `viewsht.rom`, `edit.rom`, `basic4.rom`, `adfs.rom`, `view.rom`, `terminal.rom` |
 *
 * The build copies them into the jar, so it runs from anywhere; --roms DIR
 * reads them from a directory instead. Without [dfs], or without dnfs.rom,
 * the Model B has no disc interface.
 */
class Roms private constructor(private val directory: File?, private val dfs: Boolean) {
    private val images = HashMap<String, ByteArray>()

    /** The Model B has its disc interface. */
    val hasDfs: Boolean get() = dfs && exists(DFS)

    /** [name], such as `master/mos.rom`, which must be 16 KiB. */
    fun read(name: String): ByteArray = images.getOrPut(name) {
        val (where, bytes) = if (directory == null) {
            val stream = builtIn(name) ?: throw IOException("The built-in $name is missing from the jar")
            "Built-in $name" to stream.use { it.readBytes() }
        } else {
            val file = File(directory, name)
            if (!file.isFile) throw IOException("Missing ${file.absolutePath}")
            // Check before reading, so a wrong file can't be huge.
            if (file.length() != 0x4000L) {
                throw IOException("${file.absolutePath} must be 16 KiB, was ${file.length()} bytes")
            }
            file.absolutePath to file.readBytes()
        }
        if (bytes.size != 0x4000) throw IOException("$where must be 16 KiB, was ${bytes.size} bytes")
        bytes
    }

    private fun builtIn(name: String) = Roms::class.java.getResourceAsStream(RESOURCES + name)

    private fun exists(name: String): Boolean =
        if (directory == null) builtIn(name)?.use { true } == true else File(directory, name).isFile

    /** The OS and the paged ROMs by bank for [model]; throws if one is missing. */
    fun forModel(model: BbcModel): Pair<ByteArray, Map<Int, ByteArray>> = when (model) {
        BbcModel.A -> read("os.rom") to mapOf(15 to read("basic.rom"))
        BbcModel.B -> read("os.rom") to buildMap {
            put(15, read("basic.rom"))
            if (hasDfs) put(14, read(DFS))
        }
        BbcModel.B_PLUS_64, BbcModel.B_PLUS_128 ->
            read("bplus/os.rom") to mapOf(15 to read("basic.rom"), 14 to read("bplus/dfs.rom"))
        BbcModel.MASTER_128 -> read("master/mos.rom") to MASTER_BANKS.mapValues { (_, name) -> read("master/$name") }
    }

    /**
     * A [model] just switched on, with the Master's CMOS RAM from [cmos], or
     * the factory settings if it is null.
     */
    fun newMachine(model: BbcModel = BbcModel.DEFAULT, cmos: ByteArray? = null, discInterface: Boolean = hasDiscs(model)): BbcMachine {
        val (os, paged) = forModel(model)
        // A Model B without its disc interface has no DNFS either.
        val fitted = if (model == BbcModel.B && !discInterface) paged - 14 else paged
        return BbcMachine(model, os, fitted, discInterface = discInterface, cmos = cmos)
    }

    /** [model] has a disc interface: its own 1770, or the Model B's with DNFS. */
    fun hasDiscs(model: BbcModel): Boolean = model.has1770 || model == BbcModel.B && hasDfs

    /**
     * Checks that a [model] with or without a [discInterface] can be made
     * from these ROMs, as a save state needs.
     * @throws IOException saying why not.
     */
    fun check(model: BbcModel, discInterface: Boolean) {
        forModel(model)
        if (model == BbcModel.B && discInterface && !hasDfs) {
            throw IOException(
                "It needs the disc interface: " +
                    (directory?.let { "put $DFS in ${it.path}" } ?: "this build has no $DFS") + ", and don't pass --no-dfs.",
            )
        }
    }

    companion object {
        const val DFS = "dnfs.rom"
        private const val RESOURCES = "/beebslop/roms/"

        /** The Master 128's paged ROMs, as MOS 3.20 has them. */
        val MASTER_BANKS = mapOf(
            9 to "dfs.rom", 10 to "viewsht.rom", 11 to "edit.rom", 12 to "basic4.rom",
            13 to "adfs.rom", 14 to "view.rom", 15 to "terminal.rom",
        )

        /**
         * The ROMs in [directory], or the built-in ones if it is null; [model]'s
         * are read now, so a missing one is reported at once.
         */
        fun load(directory: File?, dfs: Boolean = true, model: BbcModel = BbcModel.DEFAULT): Roms =
            Roms(directory, dfs).also { it.forModel(model) }
    }
}
