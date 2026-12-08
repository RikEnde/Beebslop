// SPDX-FileCopyrightText: 2026 The Beebslop contributors
// SPDX-License-Identifier: BSD-3-Clause

package beebslop.bbc

/**
 * The BBC Micro models. They share the video, sound, keyboard, cassette and
 * VIAs, and differ in memory, CPU, ROMs and disc interface:
 *
 * | Model | CPU | RAM | OS | Disc |
 * |---|---|---|---|---|
 * | A | 6502 | 16 KiB | MOS 1.20 | none |
 * | B | 6502 | 32 KiB | MOS 1.20 | 8271, with DNFS |
 * | B+64 | 6502 | 32 KiB, 20 KiB shadow, 12 KiB paged | MOS 2.00 | 1770, with DFS 2.26 |
 * | B+128 | 6502 | as B+64, and 64 KiB sideways | MOS 2.00 | 1770, with DFS 2.26 |
 * | Master 128 | 65C12 | 32 KiB, 20 KiB shadow, 4 KiB ANDY, 8 KiB HAZEL, 64 KiB sideways | MOS 3.20 | 1770 |
 *
 * The Model A has the B's board with half the RAM chips, and without the
 * user VIA, the disc interface and the other parts a B adds.
 */
enum class BbcModel(
    val title: String,
    /** Main RAM: 16 KiB on the A, which repeats it at `&4000`, 32 KiB on the rest. */
    val ramSize: Int,
    /** The sideways RAM banks. */
    val sidewaysRam: List<Int>,
) {
    A("Model A", 0x4000, emptyList()),
    B("Model B", 0x8000, emptyList()),
    B_PLUS_64("Model B+64", 0x8000, emptyList()),
    B_PLUS_128("Model B+128", 0x8000, listOf(0, 1, 12, 13)),
    MASTER_128("Master 128", 0x8000, listOf(4, 5, 6, 7)),
    ;

    val isBPlus: Boolean get() = this == B_PLUS_64 || this == B_PLUS_128
    val isMaster: Boolean get() = this == MASTER_128

    /** The B+ and Master have 20 KiB of shadow screen RAM at `&3000-&7FFF`. */
    val hasShadowRam: Boolean get() = isBPlus || isMaster

    /** ROMSEL decodes all four bits: 16 banks. The A and B have four sockets. */
    val fullRomDecoding: Boolean get() = isBPlus || isMaster

    /** The 65C12, a CMOS 6502. */
    val cmosCpu: Boolean get() = isMaster

    /** The WD1770 disc controller is on the main board. */
    val has1770: Boolean get() = isBPlus || isMaster

    /** The Model A has no user VIA. */
    val hasUserVia: Boolean get() = this != A

    /** A short name for menus and the command line, such as `B+128`. */
    val shortName: String get() = when (this) {
        A -> "A"
        B -> "B"
        B_PLUS_64 -> "B+64"
        B_PLUS_128 -> "B+128"
        MASTER_128 -> "Master"
    }

    companion object {
        val DEFAULT = B

        /**
         * The model called [name], ignoring case, spaces and "Model": `A`,
         * `B`, `B+` or `B+64`, `B+128`, and `Master`, `Master 128` or `M128`;
         * or null.
         */
        fun named(name: String): BbcModel? {
            val key = name.uppercase().replace(" ", "").replace("-", "").removePrefix("MODEL")
            return when (key) {
                "A" -> A
                "B" -> B
                "B+", "B+64", "BPLUS", "BPLUS64" -> B_PLUS_64
                "B+128", "BPLUS128" -> B_PLUS_128
                "MASTER", "MASTER128", "M128" -> MASTER_128
                else -> null
            }
        }
    }
}
