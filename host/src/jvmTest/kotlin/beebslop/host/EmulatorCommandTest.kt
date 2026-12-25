// SPDX-FileCopyrightText: 2026 The Beebslop contributors
// SPDX-License-Identifier: BSD-3-Clause

package beebslop.host

import beebslop.bbc.BbcModel
import java.io.File
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class EmulatorCommandTest {
    @Test
    fun aFailingCommandPausesTheMachineAndLaterOnesStillRun() {
        val reported = CompletableFuture<Throwable>()
        val emulator = Emulator(
            newMachine = { Roms.load(File("../roms")).newMachine(BbcModel.B, it) },
            soundEnabled = false,
            listener = object : Emulator.Listener {
                override fun frameReady(frameCount: Long) {}
                override fun stopped(error: Throwable) { reported.complete(error) }
            },
        )
        emulator.start()
        try {
            emulator.post { throw IllegalStateException("no such thing") }
            assertEquals("no such thing", reported.get(5, TimeUnit.SECONDS).message)
            assertTrue(emulator.paused)

            val later = CompletableFuture<Boolean>()
            emulator.post { later.complete(true) }
            assertTrue(later.get(5, TimeUnit.SECONDS))
        } finally {
            emulator.stop()
        }
    }
}
