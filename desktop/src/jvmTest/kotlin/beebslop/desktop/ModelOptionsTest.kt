// SPDX-FileCopyrightText: 2026 The Beebslop contributors
// SPDX-License-Identifier: BSD-3-Clause

package beebslop.desktop

import beebslop.bbc.BbcModel
import beebslop.bbc.Mc146818
import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class ModelOptionsTest {
    @Test
    fun parsesModelNames() {
        assertEquals(BbcModel.B, Options.parse(arrayOf()).model)
        assertEquals(BbcModel.A, Options.parse(arrayOf("--model", "a")).model)
        assertEquals(BbcModel.B_PLUS_64, Options.parse(arrayOf("--model", "B+")).model)
        assertEquals(BbcModel.B_PLUS_128, Options.parse(arrayOf("--model", "B+128")).model)
        assertEquals(BbcModel.MASTER_128, Options.parse(arrayOf("--model", "Master")).model)
        assertEquals(BbcModel.MASTER_128, Options.parse(arrayOf("--model", "Master 128")).model)
        assertFailsWith<IllegalArgumentException> { Options.parse(arrayOf("--model", "Electron")) }
    }

    @Test
    fun everyModelRunsBasicFromTheBuiltInRoms() {
        val roms = Roms.load(null)
        for (model in BbcModel.entries) {
            val run = runHeadless(roms, Options(model = model, screenshotFrames = 200, typeText = "PRINT 6*7\n"))
            val text = run.machine.teletextLines().joinToString("\n")
            assertTrue(text.lines().any { it.trim() == "42" }, "${model.title}:\n$text")
        }
    }

    @Test
    fun theMastersCmosRamIsReadAndSavedOnlyWhenGiven() {
        val dir = Files.createTempDirectory("cmos").toFile()
        val file = File(dir, "cmos.bin")
        val options = Options.parse(arrayOf("--model", "Master", "--cmos", file.path, "--frames", "250", "--type", "*CONFIGURE REPEAT 4\n"))
        runHeadless(Roms.load(null), options)
        val saved = file.readBytes()
        val expected = Mc146818.DEFAULTS.also { it[13] = 4 }
        assertContentEquals(expected, saved)
        // The next run starts with it.
        val again = runHeadless(Roms.load(null), options.copy(typeText = null, screenshotFrames = 1))
        assertEquals(4, again.machine.rtc!!.ram[13].toInt())
        dir.deleteRecursively()
    }
}
