// SPDX-FileCopyrightText: 2026 The Beebslop contributors
// SPDX-License-Identifier: BSD-3-Clause

package beebslop.desktop

import beebslop.bbc.BbcMachine
import beebslop.bbc.BbcModel
import beebslop.bbc.BbcSnapshot
import beebslop.bbc.Disc
import java.io.File
import java.nio.file.Files
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The window's save states, through the [Emulator] running in real time: the
 * state to resume from leaves a disc in its file and reads it back from there.
 */
class EmulatorStateTest {
    private val roms = Roms.load(File("../roms"))
    private val directory = Files.createTempDirectory("beebslop").toFile()
    private val running = ArrayList<Emulator>()

    private fun emulator(): Emulator = Emulator(
        newMachine = { roms.newMachine(BbcModel.B, it) },
        soundEnabled = false,
        listener = object : Emulator.Listener {
            override fun frameReady(frameCount: Long) {}
            override fun stopped(error: Throwable) {}
        },
    ).also { running += it }

    @AfterTest
    fun cleanUp() {
        for (emulator in running) emulator.stop()
        directory.deleteRecursively()
    }

    /** Runs [block] on [emulator]'s thread and waits for it. */
    private fun <T> Emulator.onThread(block: (BbcMachine) -> T): T {
        var result: T? = null
        val done = CountDownLatch(1)
        post {
            result = block(it)
            done.countDown()
        }
        check(done.await(10, TimeUnit.SECONDS)) { "The emulator didn't answer" }
        @Suppress("UNCHECKED_CAST")
        return result as T
    }

    private fun Emulator.screen(): List<String> = onThread { it.teletextLines() }

    private fun Emulator.waitFor(seconds: Int, done: (List<String>) -> Boolean) {
        val until = System.nanoTime() + seconds * 1_000_000_000L
        while (!done(screen())) {
            check(System.nanoTime() < until) { "timed out:\n" + screen().joinToString("\n") }
            Thread.sleep(100)
        }
    }

    @Test
    fun theResumeStateReadsItsDiscFromTheFile() {
        val file = File(directory, "work.ssd")
        DiscFile.save(Disc.blank(1), file)
        val first = emulator()
        first.insertDisc(0, DiscFile.load(file), file)
        first.start()
        first.type("10 PRINT 6*7\nSAVE \"PROG\"\n", delayFrames = BOOT_FRAMES)
        first.waitFor(15) { it.any { line -> line.startsWith(">SAVE") } && it.last { line -> line.isNotEmpty() } == ">" }
        first.stop()
        val snapshot = BbcSnapshot.parse(first.snapshotAfterStop(mapOf("disc0.name" to "work.ssd"), embedDiscs = false).toBytes())
        assertNull(snapshot.discs[0], "the disc stays in its file")
        assertEquals(file.absolutePath, snapshot.notes["disc0.file"])
        assertTrue(String(DiscFile.load(file).toImage(), Charsets.ISO_8859_1).contains("PROG"), "the disc was saved to its file")

        val second = emulator()
        var missing: List<String>? = null
        var error: Exception? = null
        second.restore(snapshot, { roms.newMachine(BbcModel.B, it) }) { m, e ->
            missing = m
            error = e
        }
        second.start()
        second.type("NEW\nLOAD \"PROG\"\n")
        second.waitFor(10) { it.any { line -> line.startsWith(">LOAD") } && it.last { line -> line.isNotEmpty() } == ">" }
        second.type("RUN\n")
        second.waitFor(5) { lines -> lines.any { it.trim() == "42" } }
        assertNull(error)
        assertEquals(emptyList(), missing)

        // A disc file that has gone leaves its drive empty, and says so.
        assertTrue(file.delete())
        val third = emulator()
        third.restore(snapshot, { roms.newMachine(BbcModel.B, it) }) { m, _ -> missing = m }
        third.start()
        third.onThread { assertNull(it.fdc!!.drives[0].disc) }
        assertEquals(listOf(file.absolutePath), missing)
    }
}
