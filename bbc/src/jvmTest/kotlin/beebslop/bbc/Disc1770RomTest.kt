// SPDX-FileCopyrightText: 2026 The Beebslop contributors
// SPDX-License-Identifier: BSD-3-Clause

package beebslop.bbc

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Acorn's 1770 DFS on the WD1770: DFS 2.26 on the B+ and DFS 2.24 on the
 * Master, with the discs in `discs/`. Skips without the ROMs.
 */
class Disc1770RomTest {
    private val discDirectory = File(System.getProperty("beebslop.discDirectory") ?: "discs")
    private val models = listOf(BbcModel.B_PLUS_64, BbcModel.MASTER_128)

    private fun welcome() = Disc.parse(File(discDirectory, "welcome.ssd").readBytes(), 1)

    @Test
    fun cataloguesTheWelcomeDisc() = forEachModel { model ->
        boot(model, welcome()) { machine, typist ->
            typist.type(machine, "*CAT\n")
            machine.runForSeconds(2.0)
            val screen = machine.screen()
            val title = screen.indexOfFirst { it.startsWith("WELCOME-DISK") }
            assertTrue(title >= 0, "$model\n" + screen.joinToString("\n"))
            assertTrue(screen.any { "!BOOT" in it }, screen.joinToString("\n"))
            assertTrue(screen.any { "W.WELCOME" in it }, screen.joinToString("\n"))
            assertEquals(">", screen.last())
        }
    }

    @Test
    fun shiftBreakBootsTheWelcomeDisc() = forEachModel { model ->
        boot(model, welcome()) { machine, typist ->
            typist.enqueueChord(listOf(KeyboardMatrix.Key.SHIFT), holdFrames = 25) { it.reset() }
            typist.type(machine, "")
            machine.runForSeconds(8.0)
            val screen = machine.screen()
            machine.savePicture(File("build/test-frames/welcome-${model.name.lowercase()}.png"))
            assertTrue(screen.any { "this is the BBC Microcomputer" in it }, "$model\n" + screen.joinToString("\n"))
        }
    }

    @Test
    fun savesAndLoadsThroughADiscImage() = forEachModel { model ->
        val disc = Disc.blank(1)
        boot(model, disc) { machine, typist ->
            typist.type(machine, "10 PRINT \"HELLO FROM DISC\"\nSAVE \"PROG\"\n")
            machine.runForSeconds(2.0)
        }
        boot(model, Disc.parse(disc.toImage(), 1)) { machine, typist ->
            typist.type(machine, "LOAD \"PROG\"\nLIST\n")
            machine.runForSeconds(2.0)
            val screen = machine.screen()
            assertEquals("   10 PRINT \"HELLO FROM DISC\"", screen[screen.indexOf(">LIST") + 1], "$model\n" + screen.joinToString("\n"))
        }
    }

    @Test
    fun formatsADisc() = forEachModel { model ->
        val unformatted = Disc.parse(ByteArray(512), 1)
        boot(model, Disc.blank(1), unformatted) { machine, typist ->
            fun answer(prompt: String, seconds: Double, text: String) {
                machine.runUntil(seconds) { prompt in it.screen().last() }
                typist.type(machine, text)
            }
            typist.type(machine, "*FORM 40 1\n")
            answer("Go (Y/N) ?", 5.0, "Y")
            machine.runUntil(60.0) { it.screen().last() == ">" }
            typist.type(machine, "*CAT 1\n")
            machine.runForSeconds(2.0)
            val screen = machine.screen()
            assertTrue(screen.any { it.startsWith("Drive 1") }, "$model\n" + screen.joinToString("\n"))
        }
        assertEquals(40 * 10, (0 until 80).sumOf { unformatted.track(0, it)!!.sectors.size }, "$model")
    }

    @Test
    fun aWriteProtectedDiscIsReadOnly() = forEachModel { model ->
        val disc = Disc.blank(1).apply { writeProtected = true }
        boot(model, disc) { machine, typist ->
            typist.type(machine, "SAVE \"P\"\n")
            machine.runForSeconds(2.0)
            val screen = machine.screen()
            assertTrue(screen.dropLast(1).last().contains("protected", ignoreCase = true) ||
                screen.dropLast(1).last().contains("read only", ignoreCase = true), "$model\n" + screen.joinToString("\n"))
        }
    }

    private fun forEachModel(test: (BbcModel) -> Unit) = models.forEach(test)

    private fun BbcMachine.screen() = teletextLines().filter { it.isNotEmpty() }

    private fun BbcMachine.runUntil(seconds: Double, done: (BbcMachine) -> Boolean) {
        var elapsed = 0.0
        while (!done(this)) {
            runForSeconds(0.5)
            elapsed += 0.5
            check(elapsed < seconds) { "timed out:\n" + screen().joinToString("\n") }
        }
    }

    private fun Typist.type(machine: BbcMachine, text: String) {
        enqueue(text)
        var frames = 0
        while (busy || frames < 20) {
            onFrame(machine)
            machine.runForTicks(BbcClock.TICKS_PER_SECOND / 50L)
            frames++
        }
    }

    private fun boot(model: BbcModel, drive0: Disc?, drive1: Disc? = null, test: (BbcMachine, Typist) -> Unit) {
        val roms = ModelRoms.load(model) ?: return println("Skipping: no ROMs for the ${model.title}")
        val machine = BbcMachine(model, roms.first, roms.second)
        machine.fdc!!.drives[0].disc = drive0
        machine.fdc.drives[1].disc = drive1
        machine.runForSeconds(3.0)
        test(machine, Typist())
    }
}
