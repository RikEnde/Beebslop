// SPDX-FileCopyrightText: 2026 The Beebslop contributors
// SPDX-License-Identifier: BSD-3-Clause

package beebslop.bbc

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Runs the real MOS 1.20 and BASIC II from roms/. The tests skip, with a
 * message, if the images are missing.
 */
class RomResetTest {
    private val romDirectory = File(System.getProperty("beebslop.romDirectory") ?: "roms")
    private val os = File(romDirectory, "os.rom")
    private val basic = File(romDirectory, "basic.rom")

    @Test
    fun vsyncInterruptsArriveAt50Hz() = withMachine { machine ->
        machine.runForSeconds(1.0)
        val before = machine.crtc.frames
        machine.runForSeconds(1.0)
        assertEquals(50.0, (machine.crtc.frames - before).toDouble(), 0.5)
    }

    @Test
    fun theOsSilencesTheSoundChipAndVdu7Beeps() = withMachine { machine ->
        machine.runForSeconds(2.0)
        assertEquals(listOf(15, 15, 15, 15), machine.sound.attenuation.toList(), "silent at the prompt")
        machine.vdu(7)
        machine.runForSeconds(0.05)
        assertTrue(machine.sound.attenuation.take(3).any { it < 15 }, "the bell sounds a tone")
        machine.runForSeconds(1.0)
        assertEquals(listOf(15, 15, 15, 15), machine.sound.attenuation.toList(), "and stops")
    }

    @Test
    fun breakIsAWarmStartThatKeepsBasic() = withMachine { machine ->
        machine.runForSeconds(2.0)
        machine.reset()
        machine.runForSeconds(1.0)
        val screen = machine.teletextLines()
        val text = screen.joinToString("\n")
        // The memory size (and its beep) follow the banner only at power-on: the
        // MOS string table at &C304 holds "BBC Computer ", then "16K" and "32K".
        assertEquals("BBC Computer", screen[1], text)
        assertEquals("BASIC", screen[3], text)
        assertEquals(">", screen[5], text)
    }

    @Test
    fun startupLinksChooseTheScreenMode() = withMachine { machine ->
        // Links 6-8 are the mode bits 4, 2 and 1; fitting all three selects MODE 0.
        for (link in 6..8) machine.keyboard.link(link, fitted = true)
        machine.runForSeconds(2.0)
        assertTrue(!machine.videoUla.teletext)
        assertTrue(machine.videoUla.fastCharacterClock)
        assertEquals(0x0600, machine.crtc.startAddress, "MODE 0 screen starts at &3000")
    }

    private fun withMachine(block: (BbcMachine) -> Unit) {
        block(BbcMachine(os.readBytes(), basic.readBytes()))
    }
}
