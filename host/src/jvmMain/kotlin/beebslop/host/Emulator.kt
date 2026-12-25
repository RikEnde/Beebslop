// SPDX-FileCopyrightText: 2026 The Beebslop contributors
// SPDX-License-Identifier: BSD-3-Clause

package beebslop.host

import beebslop.bbc.BbcClock
import beebslop.bbc.BbcMachine
import beebslop.bbc.BbcSnapshot
import beebslop.bbc.Disc
import beebslop.bbc.KeyboardMatrix.Key
import beebslop.bbc.KeyboardText
import beebslop.bbc.SerialUla
import beebslop.bbc.Tape
import beebslop.bbc.Typist
import beebslop.bbc.Video
import beebslop.debugger.DebugSession
import beebslop.debugger.DebugTarget
import java.io.File
import java.io.IOException
import java.util.concurrent.ConcurrentLinkedQueue

/**
 * Runs one BBC Micro on a dedicated thread in real time, one field (a 50th of a
 * second) at a time.
 *
 * Only the emulation thread touches the machine. Other threads talk to it
 * through [post] and read the picture through [copyFrame]. With sound on, the
 * blocking audio device sets the pace (its sample clock is the master clock);
 * without sound, the thread sleeps to match emulated time to wall time. With
 * [fastTape] on, it runs flat out while the cassette motor runs, so software
 * still sees the real timing and can't tell.
 *
 * A disc inserted from a file is saved back to it when the drive's head
 * unloads after writing, when it is ejected, and when the emulator stops. The
 * Master's CMOS RAM is saved to [cmosFile], if there is one, a couple of
 * seconds after the MOS changes it and when the emulator stops; a missing
 * file starts with the factory settings.
 *
 * [snapshot] saves the machine and its media for [restore] to carry on from,
 * as a save state.
 */
class Emulator(
    private var newMachine: (cmos: ByteArray?) -> BbcMachine,
    private val soundEnabled: Boolean,
    private val listener: Listener,
    private val cmosFile: File? = null,
) {
    /** Make a machine with the saved CMOS RAM, and the host's clock. */
    private fun createMachine(cmos: ByteArray?): BbcMachine =
        newMachine(cmos).also { it.rtc?.time = ::hostTime }

    interface Listener {
        /** Called on the emulation thread after each completed field. */
        fun frameReady(frameCount: Long)

        /** Called on the emulation thread when the machine stops on an error. */
        fun stopped(error: Throwable)

        /** Called on the emulation thread when the CAPS LOCK or SHIFT LOCK LED changes. */
        fun ledsChanged(capsLock: Boolean, shiftLock: Boolean) {}

        /** Called on the emulation thread when the cassette motor starts or stops. */
        fun motorChanged(on: Boolean) {}

        /** Called on the emulation thread when the disc drives start or stop. */
        fun discMotorChanged(on: Boolean) {}

        /** Called when a changed disc couldn't be written back to [file]; it stays in, unsaved. */
        fun discSaveFailed(drive: Int, file: File, error: IOException) {}

        /** Called on the emulation thread when the machine pauses or runs again, for any reason. */
        fun pausedChanged(paused: Boolean) {}

        /** Called on the emulation thread when the debugger stops the machine. */
        fun debuggerStopped() {}
    }

    /** A disc in a drive, and the file it is saved to, if any. */
    private class Slot(val disc: Disc, var file: File?, var saved: Long)

    private val commands = ConcurrentLinkedQueue<(BbcMachine) -> Unit>()
    private val frameLock = Any()
    private val published = IntArray(Video.WIDTH * Video.HEIGHT)
    private val typist = Typist()
    private val natural = NaturalKeyboard()
    private var machine = createMachine(loadCmos())
    private var cmosSaved = machine.rtc?.changes ?: 0L
    private var cmosDirtySince = -1L
    private var thread: Thread? = null
    private var leds: Pair<Boolean, Boolean>? = null
    private var motorRunning = false
    private var tape: Tape? = null
    private val slots = arrayOfNulls<Slot>(2)
    private var discMotor = false

    /** Breakpoints, stepping and snapshots; only the emulation thread touches it. */
    private val debug = DebugSession({ machine.bus.peek(it) })

    /** The frame under way, if the debugger stopped the machine partway through it. */
    private var unfinished: Frame? = null
    private var reportedPaused = false

    /** For the debugger window: its requests reach [debug] through the command queue. */
    val debugTarget: DebugTarget = debug.target(
        post = { block -> post { block() } },
        cpu = { machine.cpu },
        setPaused = { paused = it },
    )

    @Volatile private var running = false
    @Volatile var paused = false
    @Volatile var volume = 1f
    @Volatile var fastTape = false
    @Volatile var frameCount = 0L
        private set

    fun start() {
        check(thread == null)
        running = true
        thread = Thread(::run, "bbc-emulation").apply {
            isDaemon = true
            priority = Thread.MAX_PRIORITY
            start()
        }
    }

    fun stop() {
        running = false
        thread?.join(1000)
        thread = null
        for (drive in slots.indices) saveDisc(drive)
        saveCmos()
    }

    /** Run [command] on the emulation thread before the next field. */
    fun post(command: (BbcMachine) -> Unit) { commands += command }

    fun press(key: Key) = post { it.keyboard.press(key) }
    fun release(key: Key) = post { it.keyboard.release(key) }

    /** Let go of every key, for when key-up events may have been lost. */
    fun releaseAll() = post {
        it.keyboard.releaseAll()
        natural.reset()
    }

    fun naturalModifier(key: Key, down: Boolean) = post { natural.modifier(key, down) }
    fun naturalKeyDown(hostKey: Int, stroke: NaturalStroke) = post { natural.keyDown(hostKey, stroke) }
    fun naturalKeyUp(hostKey: Int) = post { natural.keyUp(hostKey) }

    /** BREAK: resets the CPU and user VIA; RAM survives, so BASIC programs can be OLDed. */
    fun pressBreak() = post { it.reset() }

    /**
     * BREAK with [modifier] held, as the OS reads it while restarting:
     * CTRL gives a cold start (memory cleared), SHIFT an autoboot.
     */
    fun pressBreakWith(modifier: Key) = post {
        typist.enqueueChord(listOf(modifier), holdFrames = MODIFIER_BREAK_FRAMES) { machine -> machine.reset() }
    }

    /** Press keys together briefly, for keys a menu click can't hold down. */
    fun tap(vararg keys: Key) = post { typist.enqueueChord(keys.toList()) }

    /** Set or clear a breakpoint, as for --break; the debugger window has [debugTarget]. */
    fun setBreakpoint(address: Int, on: Boolean) = debugTarget.setBreakpoint(address, on)

    /** Type [text]; characters the BBC cannot type are skipped and returned. */
    fun type(text: String, delayFrames: Int = 0): Set<Char> {
        val skipped = text.filter { it != '\t' && it != '\r' && !KeyboardText.canType(it) }.toSet()
        post { typist.enqueue(text, delayFrames) }
        return skipped
    }

    fun cancelTyping() = post { typist.cancel(it) }

    /** Put a cassette in the recorder, as it is wound. */
    fun insertTape(cassette: Tape) = post {
        tape = cassette
        it.serialUla.tape = cassette
    }

    fun ejectTape() = post {
        tape = null
        it.serialUla.tape = null
    }

    fun rewindTape() = post { tape?.rewind() }

    /** The cassette as a UEF image, delivered to [receive] on the emulation thread. */
    fun exportTape(receive: (ByteArray?) -> Unit) = post { receive(tape?.toUef()) }

    /** Whether the machine has a disc interface. */
    val hasDiscs: Boolean get() = machine.fdc != null

    /** Put [disc] in drive 0 or 1; if [file] is given, changes are saved to it. */
    fun insertDisc(drive: Int, disc: Disc, file: File?) = post {
        saveDisc(drive)
        slots[drive] = Slot(disc, file, disc.changes)
        it.fdc?.drives?.get(drive)?.disc = disc
    }

    fun ejectDisc(drive: Int) = post {
        saveDisc(drive)
        slots[drive] = null
        it.fdc?.drives?.get(drive)?.disc = null
    }

    fun setWriteProtected(drive: Int, on: Boolean) = post { slots[drive]?.disc?.writeProtected = on }

    /**
     * Write the disc in [drive] to [file], and save later changes there too.
     * [done] gets null, or the error, on the emulation thread.
     */
    fun saveDiscAs(drive: Int, file: File, done: (IOException?) -> Unit) = post {
        val slot = slots[drive]
        if (slot == null) {
            done(IOException("There is no disc in drive $drive."))
            return@post
        }
        try {
            DiscFile.save(slot.disc, file)
            slot.file = file
            slot.saved = slot.disc.changes
            done(null)
        } catch (e: IOException) {
            done(e)
        }
    }

    /**
     * Hands [receive], on the emulation thread, the machine and its media as
     * they are between frames, with [notes] for the host. A disc command under
     * way is finished first. With [embedDiscs] off, a disc saved to a file is
     * saved now and left out, its file named in the notes, for [restore] to read
     * again: the state to resume from does that, so the file stays the disc's
     * only copy. A named state keeps its own copies, so it still works later.
     */
    fun snapshot(notes: Map<String, String>, embedDiscs: Boolean, receive: (BbcSnapshot) -> Unit) = post {
        receive(takeSnapshot(it, notes, embedDiscs))
    }

    /** [snapshot] of the machine as [stop] left it, taken on the calling thread. */
    fun snapshotAfterStop(notes: Map<String, String>, embedDiscs: Boolean): BbcSnapshot {
        check(thread == null) { "Stop the emulator first" }
        return takeSnapshot(machine, notes, embedDiscs)
    }

    private fun takeSnapshot(machine: BbcMachine, notes: Map<String, String>, embedDiscs: Boolean): BbcSnapshot {
        machine.finishDiscCommand()
        val all = LinkedHashMap(notes)
        val discs = slots.mapIndexed { drive, slot ->
            val file = slot?.file
            if (slot == null || file == null || embedDiscs) return@mapIndexed slot?.disc
            saveDisc(drive)
            if (slot.file == null) return@mapIndexed slot.disc // It couldn't be saved: keep this copy.
            all[discFileNote(drive)] = file.absolutePath
            all[discProtectedNote(drive)] = slot.disc.writeProtected.toString()
            null
        }
        return BbcSnapshot.of(machine, tape, discs, all)
    }

    /**
     * Carries on from [snapshot] on a machine [newMachine] makes, which must
     * be its model, with its disc interface, tape and discs; the ones in now
     * come out. A disc it left in a file is read from there again, write
     * protected as it was; if that fails the drive is left empty and its file
     * is named in the list [done] gets. A disc that came in the snapshot has
     * no file: Save Disc As keeps its changes. The Master's CMOS RAM is the
     * state's, and is saved as usual. [done] gets that list, or the error that
     * kept the machine as it was, on the emulation thread.
     */
    fun restore(
        snapshot: BbcSnapshot,
        newMachine: (cmos: ByteArray?) -> BbcMachine,
        done: (missing: List<String>, error: Exception?) -> Unit = { _, _ -> },
    ) = post { old ->
        val missing = ArrayList<String>()
        val discs = List(2) { drive ->
            snapshot.discs[drive]?.let { return@List Slot(it, null, it.changes) }
            val path = snapshot.notes[discFileNote(drive)] ?: return@List null
            try {
                val file = File(path)
                val disc = DiscFile.load(file)
                if (snapshot.notes[discProtectedNote(drive)] == "true") disc.writeProtected = true
                Slot(disc, file.takeUnless(::isBundled), disc.changes)
            } catch (e: IOException) {
                missing += path
                null
            }
        }
        var freshCmosSaved = 0L
        val fresh = try {
            newMachine(old.rtc?.ram?.copyOf() ?: loadCmos()).also { fresh ->
                fresh.rtc?.time = ::hostTime
                fresh.serialUla.tape = snapshot.tape
                for (drive in 0..1) fresh.fdc?.drives?.get(drive)?.disc = discs[drive]?.disc
                // A CMOS RAM that differs from the one saved counts as a change.
                freshCmosSaved = fresh.rtc?.changes ?: 0L
                snapshot.restoreInto(fresh)
            }
        } catch (e: Exception) {
            done(emptyList(), e)
            return@post
        }
        for (drive in slots.indices) saveDisc(drive)
        saveCmos()
        this.newMachine = newMachine
        tape = snapshot.tape
        discs.toTypedArray().copyInto(slots)
        typist.cancel(old)
        natural.reset()
        unfinished = null
        machine = fresh
        cmosSaved = freshCmosSaved
        cmosDirtySince = -1
        paused = false
        done(missing, null)
    }

    /** Switch off and on: fresh RAM and chips, and a cold start. Cassette, discs and CMOS RAM stay. */
    fun powerCycle() = post { restart(it) }

    /**
     * Switch off, and on again as the machine [newMachine] makes, such as
     * another model. The cassette, discs and CMOS RAM stay.
     */
    fun changeMachine(newMachine: (cmos: ByteArray?) -> BbcMachine) = post {
        this.newMachine = newMachine
        restart(it)
    }

    private fun restart(old: BbcMachine) {
        typist.cancel(old)
        natural.reset()
        unfinished = null
        saveCmos()
        val cmos = old.rtc?.ram?.copyOf() ?: loadCmos()
        machine = createMachine(cmos).also { fresh ->
            fresh.serialUla.tape = tape
            for (drive in slots.indices) fresh.fdc?.drives?.get(drive)?.disc = slots[drive]?.disc
        }
        cmosSaved = machine.rtc?.changes ?: 0L
        cmosDirtySince = -1
        paused = false
    }

    private fun loadCmos(): ByteArray? = try {
        cmosFile?.takeIf { it.isFile }?.readBytes()
    } catch (e: IOException) {
        null
    }

    /** Writes the Master's CMOS RAM to [cmosFile] if it changed. */
    private fun saveCmos() {
        val rtc = machine.rtc ?: return
        val file = cmosFile ?: return
        if (rtc.changes == cmosSaved) return
        cmosSaved = rtc.changes
        try {
            file.absoluteFile.parentFile?.mkdirs()
            file.writeBytes(rtc.ram)
        } catch (e: IOException) {
            System.err.println("Couldn't save the CMOS RAM to $file: ${e.message}")
        }
    }

    /** Writes a changed disc back to its file. */
    private fun saveDisc(drive: Int) {
        val slot = slots[drive] ?: return
        val file = slot.file ?: return
        if (slot.disc.changes == slot.saved) return
        slot.saved = slot.disc.changes
        try {
            DiscFile.save(slot.disc, file)
        } catch (e: IOException) {
            // Don't keep failing: the disc stays in, and Save Disc As can still save it.
            slot.file = null
            listener.discSaveFailed(drive, file, e)
        }
    }

    fun copyFrame(destination: IntArray) {
        synchronized(frameLock) { published.copyInto(destination) }
    }

    /** Runs what [post] queued. One that fails pauses the machine, as an error in the machine does; the rest still run. */
    private fun runCommands() {
        while (true) {
            val command = commands.poll() ?: return
            try {
                command(machine)
            } catch (e: Exception) {
                paused = true
                listener.stopped(e)
            }
        }
    }

    private fun run() {
        val audio = if (soundEnabled) AudioOutput.open(SAMPLE_RATE, SAMPLE_RATE / 15) else null
        try {
            runWith(audio)
        } finally {
            audio?.close()
        }
    }

    private fun runWith(audio: AudioOutput?) {
        val samples = FloatArray(SAMPLE_RATE / 5)
        var soundMachine: BbcMachine? = null
        var paceStart = System.nanoTime()
        var paceTicks = 0L
        while (running) {
            runCommands()
            if (audio != null && machine !== soundMachine) {
                machine.sound.startSampling(SAMPLE_RATE, samples.size)
                soundMachine = machine
            }
            val isPaused = paused
            if (isPaused != reportedPaused) {
                reportedPaused = isPaused
                debug.pausedChanged(isPaused)
                listener.pausedChanged(isPaused)
            }
            debug.tick(machine.cpu, isPaused, frameCount)
            if (isPaused) {
                audio?.rest()
                Thread.sleep(10)
                paceStart = System.nanoTime()
                paceTicks = 0
                continue
            }
            val elapsed = try {
                runField()
            } catch (e: Exception) {
                paused = true
                listener.stopped(e)
                continue
            }
            if (fastTape && tapeMoving(machine.serialUla, tape)) {
                soundMachine?.sound?.drainSamples(samples)
                audio?.rest()
                paceStart = System.nanoTime()
                paceTicks = 0
                continue
            }
            if (audio != null) {
                audio.write(samples, soundMachine!!.sound.drainSamples(samples), volume)
                continue
            }
            paceTicks += elapsed
            val ahead = paceStart + paceTicks * NANOS_PER_TICK - System.nanoTime()
            if (ahead > 0) {
                Thread.sleep(ahead / 1_000_000, (ahead % 1_000_000).toInt())
            } else if (ahead < -100_000_000) {
                // Fell far behind (host stall): don't try to catch up.
                paceStart = System.nanoTime()
                paceTicks = 0
            }
        }
    }

    /**
     * Runs one frame and publishes the picture, or runs until the debugger stops
     * the machine partway through one; returns the elapsed machine ticks. A
     * frame the debugger stopped is finished on the next call, and its
     * once-a-frame work (typing, keys) isn't repeated.
     */
    private fun runField(): Long {
        val machine = machine
        val start = machine.clock.ticks
        val frame = unfinished ?: Frame(start).also {
            typist.onFrame(machine)
            natural.onFrame(machine.keyboard)
        }
        val cpu = machine.cpu
        val debug = debug
        val finished = runFrame(machine, frame, { debug.shouldStop(cpu) }, { debug.stepped(cpu) })
        val elapsed = machine.clock.ticks - start
        if (!finished) {
            unfinished = frame
            paused = true
            // The frame isn't finished: show what the program has drawn so far.
            synchronized(frameLock) { machine.video.drawScreenInto(published) }
            listener.frameReady(frameCount)
            listener.debuggerStopped()
            return elapsed
        }
        unfinished = null
        synchronized(frameLock) { machine.video.pixels.copyInto(published) }
        listener.frameReady(++frameCount)
        val motor = machine.serialUla.motorOn
        if (motor != motorRunning) {
            motorRunning = motor
            listener.motorChanged(motor)
        }
        val discs = machine.fdc?.motorOn == true
        if (discs != discMotor) {
            discMotor = discs
            listener.discMotorChanged(discs)
            // The head unloads a couple of seconds after the last access: a good time to save.
            if (!discs) for (drive in slots.indices) saveDisc(drive)
        }
        // Save the CMOS RAM once the MOS has left it alone for two seconds.
        val rtc = machine.rtc
        if (rtc != null && rtc.changes != cmosSaved) {
            if (cmosDirtySince < 0) cmosDirtySince = frameCount
            if (frameCount - cmosDirtySince > 100) {
                saveCmos()
                cmosDirtySince = -1
            }
        }
        val lit = machine.latch.capsLockLed to machine.latch.shiftLockLed
        if (lit != leds) {
            leds = lit
            listener.ledsChanged(lit.first, lit.second)
        }
        if (machine.cpu.halted) {
            // Like the real machine, a jammed CPU leaves the display running and
            // only BREAK recovers it. Pause so the user knows why it froze.
            paused = true
            val address = (machine.cpu.programCounter - 1) and 0xFFFF
            debug.stopped("Halted by JAM at $%04X".format(address))
            listener.stopped(IllegalStateException("The 6502 executed a JAM opcode at &%04X and halted.".format(address)))
        }
        return elapsed
    }

    companion object {
        const val SAMPLE_RATE = 48_000

        /** The motor runs with a tape to play or record; past the end there's nothing to hurry to. */
        internal fun tapeMoving(ula: SerialUla, tape: Tape?): Boolean =
            tape != null && ula.motorOn && (ula.recording || !tape.atEnd)

        private fun discFileNote(drive: Int) = "disc$drive.file"
        private fun discProtectedNote(drive: Int) = "disc$drive.protected"
        private const val MODIFIER_BREAK_FRAMES = 25
        private const val NANOS_PER_TICK = 1_000_000_000L / BbcClock.TICKS_PER_SECOND
        const val MIN_FRAME_TICKS = 35_000L // 17.5 ms
        const val MAX_FRAME_TICKS = 80_000L // 40 ms

        /**
         * The host's local time for the Master's clock: seconds, minutes,
         * hours, day of the week (Sunday 1), date, month, year.
         */
        fun hostTime(): IntArray {
            val now = java.time.LocalDateTime.now()
            return intArrayOf(
                now.second, now.minute, now.hour, now.dayOfWeek.value % 7 + 1,
                now.dayOfMonth, now.monthValue, now.year % 100,
            )
        }

        /** Runs one frame; returns the elapsed machine ticks. */
        fun runFrame(machine: BbcMachine): Long {
            val start = machine.clock.ticks
            runFrame(machine, Frame(start))
            return machine.clock.ticks - start
        }

        /**
         * Runs [frame]: at least 17.5 ms of machine time from its start, then on
         * to the next vertical sync, so at the normal 50 Hz each frame is one
         * whole field. A 6845 that is not yet programmed (at power-on) or syncs
         * at an odd rate still gives frames of 17.5-40 ms.
         *
         * [shouldStop] is asked before each step and [stepped] told after it,
         * for a debugger. True means the frame is done; false means
         * [shouldStop] stopped it, and calling again with the same [frame]
         * carries on where it left off.
         */
        inline fun runFrame(
            machine: BbcMachine,
            frame: Frame,
            shouldStop: () -> Boolean = { false },
            stepped: () -> Unit = {},
        ): Boolean {
            while (true) {
                val elapsed = machine.clock.ticks - frame.start
                if (elapsed >= MIN_FRAME_TICKS) {
                    // The field count when the minimum is reached; the frame ends when it changes.
                    if (frame.field < 0) frame.field = machine.video.fields
                    else if (machine.video.fields != frame.field) return true
                }
                if (elapsed >= MAX_FRAME_TICKS) return true
                if (shouldStop()) return false
                machine.step()
                stepped()
            }
        }
    }
}

/** A frame under way: where it started, and the field count once its minimum length has run. */
class Frame(val start: Long) {
    var field = -1L
}
