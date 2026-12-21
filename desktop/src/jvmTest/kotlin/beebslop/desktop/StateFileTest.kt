// SPDX-FileCopyrightText: 2026 The Beebslop contributors
// SPDX-License-Identifier: BSD-3-Clause

package beebslop.desktop

import beebslop.bbc.BbcModel
import beebslop.bbc.BbcSnapshot
import beebslop.bbc.Disc
import java.io.File
import java.io.IOException
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class StateFileTest {
    @Test
    fun savesAndLoadsAState() {
        val directory = Files.createTempDirectory("beebslop").toFile()
        try {
            val file = File(directory, "game.${StateFile.EXTENSION}")
            val disc = Disc.blank(sides = 2)
            val snapshot = BbcSnapshot(
                BbcModel.B_PLUS_128, true, byteArrayOf(1, 2, 3), discs = listOf(null, disc), notes = mapOf("disc1.name" to "work.dsd"),
            )
            StateFile.save(snapshot, file)
            assertEquals(listOf(file.name), directory.list()!!.toList(), "no temporary file is left")
            val loaded = StateFile.load(file)
            assertEquals(BbcModel.B_PLUS_128, loaded.model)
            assertTrue(loaded.discInterface)
            assertContentEquals(byteArrayOf(1, 2, 3), loaded.machine)
            assertContentEquals(disc.toImage(), loaded.discs[1]!!.toImage())
            assertEquals("work.dsd", loaded.notes["disc1.name"])

            val tape = File(directory, "tape.uef").apply { writeBytes(File("../tapes/welcome-english.uef").readBytes()) }
            assertFailsWith<IOException> { StateFile.load(tape) }
        } finally {
            directory.deleteRecursively()
        }
    }

    @Test
    fun theResumeStateIsKeptWithTheCmosRam() {
        val file = StateFile.resumeFile()
        assertEquals("resume.${StateFile.EXTENSION}", file.name)
        assertEquals(Options().cmosFile!!.parentFile, file.parentFile)
    }

    @Test
    fun optionsThatSetUpTheMachineStartAfresh() {
        assertTrue(Options.parse(arrayOf()).resumes)
        assertTrue(Options.parse(arrayOf("--model", "master", "--scale", "2")).resumes)
        assertFalse(Options.parse(arrayOf("--tape", "x.uef")).resumes)
        assertFalse(Options.parse(arrayOf("--disc", "x.ssd")).resumes)
        assertFalse(Options.parse(arrayOf("--type", "RUN")).resumes)
        assertFalse(Options.parse(arrayOf("--boot")).resumes)
        assertFalse(Options.parse(arrayOf("--screenshot", "x.png")).resumes)
        val state = Options.parse(arrayOf("--state", "game.beebstate"))
        assertFalse(state.resumes)
        assertEquals(File("game.beebstate"), state.state)
        assertFailsWith<IllegalArgumentException> { Options.parse(arrayOf("--state", "game.beebstate", "--model", "B+")) }
        assertFailsWith<IllegalArgumentException> { Options.parse(arrayOf("--state", "game.beebstate", "--tape", "x.uef")) }
        assertFailsWith<IllegalArgumentException> { Options.parse(arrayOf("--state", "game.beebstate", "--screenshot", "x.png")) }
    }

    @Test
    fun aModelBStateFitsAMachineLikeIt() {
        val roms = Roms.load(null, dfs = true)
        val withDiscs = roms.newMachine(BbcModel.B)
        val withoutDiscs = roms.newMachine(BbcModel.B, discInterface = false)
        assertTrue(withDiscs.fdc != null)
        assertEquals(null, withoutDiscs.fdc)
        assertEquals(null, withoutDiscs.roms.bank(14), "no DNFS without the interface")
        roms.check(BbcModel.B, discInterface = true)
        assertFailsWith<IOException> { Roms.load(null, dfs = false).check(BbcModel.B, discInterface = true) }
        val state = BbcSnapshot.of(withDiscs)
        assertFailsWith<IllegalArgumentException> { state.restoreInto(withoutDiscs) }
        state.restoreInto(roms.newMachine(BbcModel.B))
    }
}
