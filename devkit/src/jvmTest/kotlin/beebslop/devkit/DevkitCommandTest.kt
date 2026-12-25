// SPDX-FileCopyrightText: 2026 The Beebslop contributors
// SPDX-License-Identifier: BSD-3-Clause

package beebslop.devkit

import beebslop.bbc.Tape
import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class DevkitCommandTest {
    private val directory = Files.createTempDirectory("devkit").toFile().apply { deleteOnExit() }

    private fun source(name: String, text: String) = File(directory, name).apply { writeText(text) }

    private fun run(vararg args: String): List<String> = mutableListOf<String>().also { lines -> runDevkit(args.toList(), lines::add) }

    @Test
    fun buildsSeveralSourcesOntoOneTape() {
        val loader = source("loader.bas", "PRINT \"Loading\"\n*RUN code\n")
        val code = source("code.asm", "P%=&2000\n.entry RTS\n.data EQUB 1\n")
        val tape = File(directory, "both.uef")
        val output = run("-o", tape.path, "--symbols", loader.path, code.path)
        assertTrue(output.any { it.trim() == "data                 &2001" }, output.joinToString("\n"))
        assertTrue(output.last().endsWith("loader (BASIC, 30 bytes), code (&2000-&2001, exec &2000)"), output.last())
        Tape.parse(tape.readBytes())
    }

    @Test
    fun takesTheExecAddressFromALabel() {
        val code = source("entry.asm", "P%=&2000\n.data EQUB 1\n.entry RTS\n")
        assertEquals(0x2001, Devkit.build(code, exec = "entry").file.exec)
        assertEquals(0x3000, Devkit.build(code, exec = "&3000").file.exec)
        assertFailsWith<BuildError> { Devkit.build(code, exec = "nowhere") }
    }

    @Test
    fun takesMachineCodeWithItsLoadAddress() {
        val code = source("code.bin", "\u0001`")
        val file = Devkit.build(File("${code.path}@1900")).file
        assertEquals(listOf("code", 0x1900, 0x1900, listOf<Byte>(1, 0x60)), listOf(file.name, file.load, file.exec, file.data.toList()))
        assertEquals(0x1901, Devkit.build(File("${code.path}@1900"), exec = "1901").file.exec)
        for (bad in listOf("", "@", "@start", "@FFFF")) {
            assertFailsWith<BuildError>(bad) { Devkit.build(File(code.path + bad)) }
        }
        assertFailsWith<BuildError> { Devkit.build(File(directory, "missing.bin@1900")) }
    }

    @Test
    fun buildsAWholeDirectory() {
        source("one.bas", "PRINT 1\n")
        source("two.asm", "P%=&2000\nRTS\n")
        val output = File(directory, "out")
        run("--all", directory.path, "-o", output.path)
        assertEquals(listOf("one.uef", "two.uef"), output.list()!!.sorted())
        source("one.asm", "P%=&2000\nRTS\n")
        assertFailsWith<BuildError> { run("--all", directory.path, "-o", output.path) }
    }

    @Test
    fun namesErrorsByFileAndLine() {
        val broken = source("broken.bas", "10 PRINT\n5 PRINT\n")
        val error = assertFailsWith<BuildError> { Devkit.build(broken) }
        assertEquals("${broken.path}:2: Line 5 comes after line 10; line numbers must go up", error.message)
    }
}
