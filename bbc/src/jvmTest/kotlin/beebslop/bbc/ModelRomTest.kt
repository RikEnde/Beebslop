// SPDX-FileCopyrightText: 2026 The Beebslop contributors
// SPDX-License-Identifier: BSD-3-Clause

package beebslop.bbc

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Boots each model's own ROMs from roms/: MOS 1.20 on the A, MOS 2.00 and
 * DFS 2.26 on the B+, and the MOS 3.20 set on the Master. Pictures go to
 * bbc/build/test-frames/. The tests skip, with a message, if the images are
 * missing.
 */
class ModelRomTest {
    @Test
    fun screenDrawnFromMemoryMatchesTheField() {
        for (model in listOf(BbcModel.B, BbcModel.B_PLUS_64, BbcModel.MASTER_128)) withMachine(model) { machine ->
            machine.runForSeconds(2.5)
            val drawn = IntArray(Video.WIDTH * Video.HEIGHT)
            val shadow = if (model.hasShadowRam) (128..135).toList() else emptyList()
            for (mode in (0..7) + shadow) {
                machine.vdu(22, mode)
                // Scroll, so the screen start moves and the picture wraps round memory.
                repeat(5) { machine.vdu(*IntArray(16) { if (it % 2 == 0) 10 else 65 + it }) }
                // Red, flashing, double height in MODE 7; elsewhere ignored or colours.
                if (mode and 7 == 7) machine.vdu(13, 10, 129, 136, 'H'.code, 141, 'I'.code)
                machine.runForSeconds(0.1)
                // The cursor and flashing change between fields, so allow a few tries.
                val matches = (1..60).any {
                    machine.runForSeconds(0.0213)
                    machine.video.drawScreenInto(drawn)
                    drawn.contentEquals(machine.video.pixels)
                }
                assertTrue(drawn.any { it != 0 }, "$model MODE $mode is blank")
                assertTrue(matches, "$model MODE $mode")
            }
        }
    }

    @Test
    fun modelABootsWith16K() = withMachine(BbcModel.A) { machine ->
        machine.runForSeconds(2.0)
        val text = machine.teletextLines().joinToString("\n")
        assertTrue("BBC Computer 16K" in text, text)
        assertTrue("\n>" in text, text)
        // Its 16 KiB repeats at &4000.
        machine.ram[0x1234] = 0x5A
        assertEquals(0x5A, machine.bus.peek(0x5234))
    }

    @Test
    fun bPlus64BootsToBasic() = withMachine(BbcModel.B_PLUS_64) { machine ->
        machine.runForSeconds(2.5)
        val text = machine.teletextLines().joinToString("\n")
        machine.savePicture(File("build/test-frames/b-plus-64.png"))
        assertTrue("Acorn OS 64K" in text, text)
        assertTrue("Acorn 1770 DFS" in text, text)
        assertTrue("\n>" in text, text)
    }

    @Test
    fun bPlus128BootsToBasic() = withMachine(BbcModel.B_PLUS_128) { machine ->
        machine.runForSeconds(2.5)
        val text = machine.teletextLines().joinToString("\n")
        machine.savePicture(File("build/test-frames/b-plus-128.png"))
        assertTrue("Acorn OS 128K" in text, text)
        assertTrue("\n>" in text, text)
        // Sideways RAM in banks 0, 1, 12 and 13 takes writes; the ROMs don't.
        for ((bank, writable) in listOf(0 to true, 1 to true, 12 to true, 13 to true, 14 to false, 15 to false)) {
            machine.roms.select(bank)
            val before = machine.bus.peek(0x9000)
            machine.bus.write(0x9000, before xor 0xFF)
            assertEquals(writable, machine.bus.peek(0x9000) != before, "bank $bank")
        }
    }

    @Test
    fun bPlusShadowRamHoldsTheScreenInShadowModes() = withMachine(BbcModel.B_PLUS_64) { machine ->
        machine.runForSeconds(2.5)
        machine.vdu(22, 128 + 7)
        machine.vdu('S'.code, 'H'.code)
        machine.runForSeconds(0.1)
        assertTrue(machine.bus.displayShadow)
        val text = machine.teletextLines().joinToString("\n")
        assertTrue("SH" in text, text)
        // Main RAM at the screen is left alone.
        val shadow = machine.bus.shadow!!
        assertTrue((0x7C00 until 0x8000).any { shadow[it] == 'S'.code.toByte() })
    }

    @Test
    fun master128BootsToBasic() = withMachine(BbcModel.MASTER_128) { machine ->
        machine.runForSeconds(3.0)
        val text = machine.teletextLines().joinToString("\n")
        machine.savePicture(File("build/test-frames/master-128.png"))
        assertTrue("Acorn MOS" in text, text)
        assertTrue("Acorn 1770 DFS" in text, text)
        assertTrue("BASIC" in text, text)
        assertTrue("\n>" in text, text)
    }

    @Test
    fun masterRunsBasic4AndReadsTheClock() = withMachine(BbcModel.MASTER_128) { machine ->
        machine.rtc!!.time = { intArrayOf(56, 34, 12, 3, 8, 12, 26) }
        machine.runForSeconds(3.0)
        val typist = Typist()
        typist.enqueue("PRINT TIME$\nPRINT ~&FFFF AND -1\n")
        while (typist.busy) {
            typist.onFrame(machine)
            machine.runForSeconds(0.02)
        }
        machine.runForSeconds(0.5)
        val text = machine.teletextLines().joinToString("\n")
        machine.savePicture(File("build/test-frames/master-128-time.png"))
        // MOS 3.20 puts 19 before the clock's two-digit year, as on a real Master.
        assertTrue("Tue,08 Dec 1926.12:34:56" in text, text)
        assertTrue("FFFF" in text, text)
    }

    private fun withMachine(model: BbcModel, block: (BbcMachine) -> Unit) {
        val roms = ModelRoms.load(model)
        if (roms == null) {
            println("Skipping: ROMs for the ${model.title} not found in ${ModelRoms.directory}")
            return
        }
        block(BbcMachine(model, roms.first, roms.second, cmos = null))
    }
}

/** Each model's ROMs from the test ROM directory, as the desktop lays them out. */
object ModelRoms {
    val directory = File(System.getProperty("beebslop.romDirectory") ?: "roms")

    fun load(model: BbcModel): Pair<ByteArray, Map<Int, ByteArray>>? {
        fun file(name: String) = File(directory, name).takeIf { it.isFile }?.readBytes()
        return when (model) {
            BbcModel.A -> (file("os.rom") ?: return null) to mapOf(15 to (file("basic.rom") ?: return null))
            BbcModel.B -> (file("os.rom") ?: return null) to buildMap {
                put(15, file("basic.rom") ?: return null)
                file("dnfs.rom")?.let { put(14, it) }
            }
            BbcModel.B_PLUS_64, BbcModel.B_PLUS_128 -> (file("bplus/os.rom") ?: return null) to mapOf(
                15 to (file("basic.rom") ?: return null),
                14 to (file("bplus/dfs.rom") ?: return null),
            )
            BbcModel.MASTER_128 -> (file("master/mos.rom") ?: return null) to buildMap {
                for ((bank, name) in listOf(9 to "dfs", 10 to "viewsht", 11 to "edit", 12 to "basic4", 13 to "adfs", 14 to "view", 15 to "terminal")) {
                    put(bank, file("master/$name.rom") ?: return null)
                }
            }
        }
    }
}
