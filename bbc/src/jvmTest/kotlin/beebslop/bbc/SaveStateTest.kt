// SPDX-FileCopyrightText: 2026 The Beebslop contributors
// SPDX-License-Identifier: BSD-3-Clause

package beebslop.bbc

import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

/**
 * A machine carried on from a save state runs exactly as the one it was saved
 * from: after running both on, every chip and all the RAM match. Skips
 * without the ROMs.
 */
class SaveStateTest {
    private fun machine(model: BbcModel, discInterface: Boolean = model != BbcModel.A): BbcMachine? {
        val roms = ModelRoms.load(model) ?: return null.also { println("Skipping: no ROMs for the ${model.title}") }
        val paged = if (discInterface || model.has1770) roms.second else roms.second - 14
        return BbcMachine(model, roms.first, paged, discInterface = discInterface)
    }

    /** Types [text], then runs on a little, so no key is held. */
    private fun BbcMachine.type(text: String) {
        val typist = Typist()
        typist.enqueue(text)
        var frames = 0
        while (typist.busy || frames < 10) {
            typist.onFrame(this)
            runForTicks(BbcClock.TICKS_PER_SECOND / 50L)
            frames++
        }
    }

    /** A fresh machine like [original], carried on from [snapshot], as a host would. */
    private fun restored(snapshot: BbcSnapshot): BbcMachine {
        val copy = machine(snapshot.model, snapshot.discInterface)!!
        copy.serialUla.tape = snapshot.tape
        for (drive in 0..1) copy.fdc?.drives?.get(drive)?.disc = snapshot.discs[drive]
        snapshot.restoreInto(copy)
        return copy
    }

    private fun assertInStep(original: BbcMachine, copy: BbcMachine, what: String) {
        assertEquals(original.clock.ticks, copy.clock.ticks, what)
        assertEquals(original.cpu.state(), copy.cpu.state(), what)
        assertContentEquals(original.saveState(), copy.saveState(), what)
        assertContentEquals(original.video.pixels, copy.video.pixels, what)
    }

    @Test
    fun everyModelCarriesOnInStepFromADiscSave() {
        for (model in BbcModel.entries) {
            val original = machine(model) ?: continue
            val disc = original.fdc?.let { Disc.blank(1) }
            original.fdc?.drives?.get(0)?.disc = disc
            original.runForSeconds(3.0)
            // Shadow MODE 7 where there is one, so shadow RAM and ACCCON are in use.
            original.type((if (model.hasShadowRam) "MODE 135\n" else "") + "10 PRINT 6*7\n")
            if (disc != null) {
                // Save partway through writing the program to disc: the command under way finishes first.
                original.type("SAVE \"PROG\"\n")
                original.runForSeconds(0.1)
                original.finishDiscCommand()
            }
            val snapshot = BbcSnapshot.parse(
                BbcSnapshot.of(original, discs = listOf(disc, null), notes = mapOf("disc0.name" to "blank")).toBytes(),
            )
            assertEquals(model, snapshot.model)
            assertEquals("blank", snapshot.notes["disc0.name"])
            val copy = restored(snapshot)
            assertEquals(original.cpu.state(), copy.cpu.state(), model.title)

            for (machine in listOf(original, copy)) {
                machine.runForSeconds(3.0)
                if (disc != null) {
                    machine.type("NEW\nLOAD \"PROG\"\n")
                    machine.runForSeconds(3.0)
                }
                machine.type("RUN\n")
                machine.runForSeconds(0.5)
            }
            assertInStep(original, copy, model.title)
            if (disc != null) assertContentEquals(disc.toImage(), snapshot.discs[0]!!.toImage(), model.title)
            val screen = copy.teletextLines()
            assertTrue(screen.any { it.trim() == "42" }, model.title + "\n" + screen.joinToString("\n"))
        }
    }

    @Test
    fun theModelBWith8271CarriesOnMidCommand() {
        val original = machine(BbcModel.B) ?: return
        val disc = Disc.blank(1)
        original.fdc!!.drives[0].disc = disc
        original.runForSeconds(3.0)
        original.type("10 PRINT 6*7\nSAVE \"PROG\"\n")
        while (!original.fdc!!.commandRunning) original.step()
        // A command still under way is saved as though it failed; DFS retries it.
        val copy = restored(BbcSnapshot.parse(BbcSnapshot.of(original, discs = listOf(Disc.parse(disc.toImage(), 1), null)).toBytes()))
        copy.runForSeconds(4.0)
        copy.type("NEW\nLOAD \"PROG\"\n")
        copy.runForSeconds(3.0)
        copy.type("RUN\n")
        copy.runForSeconds(0.5)
        val screen = copy.teletextLines()
        assertTrue(screen.any { it.trim() == "42" }, screen.joinToString("\n"))
    }

    @Test
    fun aTapeKeepsItsRecordingAndPlace() {
        val original = machine(BbcModel.B, discInterface = false) ?: return
        val tape = Tape.blank()
        original.serialUla.tape = tape
        original.runForSeconds(3.0)
        original.type("10 PRINT 6*7\nSAVE \"PROG\"\n\n")
        // Partway through recording.
        original.runForSeconds(2.0)
        assertTrue(original.serialUla.recording)
        val snapshot = BbcSnapshot.parse(BbcSnapshot.of(original, tape).toBytes())
        assertEquals(tape.position, snapshot.tape!!.position)
        val copy = restored(snapshot)
        original.runForSeconds(10.0)
        copy.runForSeconds(10.0)
        assertInStep(original, copy, "recording")
        assertContentEquals(tape.toUef(), snapshot.tape.toUef())
    }

    @Test
    fun theMasterKeepsItsCmosRam() {
        val original = machine(BbcModel.MASTER_128) ?: return
        original.runForSeconds(3.0)
        original.type("*CONFIGURE MODE 3\n")
        original.runForSeconds(0.5)
        assertTrue(original.rtc!!.changes > 0)
        val copy = restored(BbcSnapshot.parse(BbcSnapshot.of(original).toBytes()))
        assertContentEquals(original.rtc!!.ram, copy.rtc!!.ram)
        assertTrue(copy.rtc.changes > 0, "a restored CMOS RAM counts as a change, for the host to save")
    }

    @Test
    fun aMachineJustSwitchedOnCarriesOn() {
        for (model in BbcModel.entries) {
            val original = machine(model) ?: continue
            val copy = restored(BbcSnapshot.parse(BbcSnapshot.of(original).toBytes()))
            original.runForSeconds(2.0)
            copy.runForSeconds(2.0)
            assertInStep(original, copy, model.title)
        }
    }

    @Test
    fun aStateOnlyFitsItsModelAndDiscInterface() {
        val b = machine(BbcModel.B) ?: return
        b.runForSeconds(0.5)
        val state = b.saveState()
        val error = assertFailsWith<IllegalArgumentException> { machine(BbcModel.A)!!.restoreState(state) }
        assertTrue("Model B" in error.message!!, error.message)
        val noDiscs = assertFailsWith<IllegalArgumentException> { machine(BbcModel.B, discInterface = false)!!.restoreState(state) }
        assertTrue("disc interface" in noDiscs.message!!, noDiscs.message)
        assertFailsWith<IllegalArgumentException> { machine(BbcModel.B)!!.restoreState(state.copyOf(state.size - 1)) }
    }

    @Test
    fun damagedOrForeignFilesAreRefused() {
        val machine = machine(BbcModel.B) ?: return
        val image = BbcSnapshot.of(machine).toBytes()
        assertFailsWith<IllegalArgumentException> { BbcSnapshot.parse(image.copyOf(image.size - 3)) }
        assertFailsWith<IllegalArgumentException> { BbcSnapshot.parse("UEF File!".encodeToByteArray() + ByteArray(20)) }
        val newer = image.copyOf().also { it[12] = 99 }
        assertTrue("version" in assertFailsWith<IllegalArgumentException> { BbcSnapshot.parse(newer) }.message!!)
    }
}
