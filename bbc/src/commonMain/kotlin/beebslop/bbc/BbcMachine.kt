// SPDX-FileCopyrightText: 2026 The Beebslop contributors
// SPDX-License-Identifier: BSD-3-Clause

package beebslop.bbc

import beebslop.cpu.Cpu6502
import beebslop.cpu.StateReader
import beebslop.cpu.StateWriter

/**
 * One BBC Micro of [model] ([BbcModel]), as just powered on, with the OS in
 * [osRom] and the paged ROMs in [sidewaysRoms] by bank number. UI, file
 * loading and real-time pacing live outside.
 *
 * On the Model A and B, BASIC goes in ROM 15, the highest-priority socket, as
 * on a standard machine; an 8 KiB ROM appears twice in its socket.
 *
 * Wiring, from MAME's `bbcb.cpp` and the *Advanced User Guide*, chapter 23:
 * - System VIA port A is the slow data bus to the keyboard and the SN76489;
 *   port B bits 0-3 drive the addressable latch, and bits 4-7 read 1 (no
 *   joystick buttons pressed, no speech chip).
 * - CA1 is the 6845's vertical sync; CA2 is the keyboard interrupt.
 * - IRQ is the OR of both VIAs and the ACIA; the Model A has no user VIA.
 * - The ACIA and serial ULA run the cassette; RS423 has nothing connected.
 * - With [discInterface] on the Model B, the Acorn disc interface is fitted:
 *   its 8271 controller, whose INT is the 6502's NMI. The B+ and Master always
 *   have their WD1770 ([Wd1770]).
 *
 * The Master differs as MAME's `bbcm.cpp` has it: a 65C12 CPU; the devices at
 * the addresses [Wd1770] and [BbcMemoryBus] give; the MC146818 clock and CMOS
 * RAM ([rtc]) on the system VIA, whose RAM starts as [cmos] (50 bytes) if
 * given; and ACCCON's IRR bit as a further source of IRQ.
 *
 * The Econet controller, ADC and Tube are not emulated, and read as absent.
 */
class BbcMachine(
    val model: BbcModel,
    osRom: ByteArray,
    sidewaysRoms: Map<Int, ByteArray>,
    discInterface: Boolean = model.has1770,
    cmos: ByteArray? = null,
) {
    /** A Model B with BASIC, and the disc interface if there is a DFS ROM. */
    constructor(osRom: ByteArray, basicRom: ByteArray, dfsRom: ByteArray? = null) : this(
        BbcModel.B,
        osRom,
        buildMap {
            put(15, basicRom)
            if (dfsRom != null) put(14, dfsRom)
        },
        discInterface = dfsRom != null,
    )

    val ram = ByteArray(0x8000)
    val clock = BbcClock()
    val roms = PagedRoms(model.fullRomDecoding).apply {
        for ((bank, image) in sidewaysRoms) {
            // DFS 0.90 is an 8 KiB ROM, which appears twice in its socket.
            install(bank, if (image.size == PagedRoms.ROM_SIZE / 2) image + image else image)
        }
        for (bank in model.sidewaysRam) installRam(bank)
    }
    val bus = BbcMemoryBus(ram, osRom, roms, clock, model)
    val cpu = Cpu6502(bus, cmos = model.cmosCpu)

    val keyboard = KeyboardMatrix()
    val latch = AddressableLatch()
    val sound = Sn76489()
    val crtc = Crtc6845()
    val videoUla = VideoUla()
    val acia = Acia6850()
    val serialUla = SerialUla(acia)

    /** The disc controller, if there is one. */
    val fdc: DiscController? = when {
        model.isBPlus -> Wd1770(Wd1770.Board.B_PLUS)
        model.isMaster -> Wd1770(Wd1770.Board.MASTER)
        discInterface && model == BbcModel.B -> Fdc8271()
        else -> null
    }
    private var nmiLine = false

    /** The Master's clock and CMOS RAM. */
    val rtc: Mc146818? = if (model.isMaster) Mc146818(cmos) else null

    /** The slow data bus between system VIA port A, the keyboard and the sound chip. */
    private var slowDataBus = 0xFF
    private var soundWriting = false
    private var portB = 0xFF

    val systemVia = Via6522(object : ViaPorts {
        override fun readA(driven: Int): Int {
            slowDataBus = driven
            updateSlowDataBus()
            return slowDataBus
        }

        override fun writeA(driven: Int) {
            slowDataBus = driven
            updateSlowDataBus()
        }

        override fun writeB(driven: Int) {
            portB = driven
            latch.write(driven)
            updateSlowDataBus()
        }
    })

    val userVia = Via6522()
    private val hasUserVia = model.hasUserVia

    val video = Video(ram, latch, videoUla, crtc, clock) { systemVia.setCa1(it) }

    init {
        if (model == BbcModel.A) video.addressMask = 0x3FFF
        bus.onDisplayChange = { video.memory = bus.screenMemory }
        if (model.isMaster) {
            bus.attach(0x00, 0x07, crtc)
            bus.attach(0x08, 0x0F, acia)
            bus.attach(0x10, 0x17, serialUla)
            bus.attach(0x20, 0x23, videoUla)
            bus.attach(0x24, 0x2F, fdc)
            bus.attach(0x40, 0x5F, systemVia)
            bus.attach(0x60, 0x7F, userVia)
        } else {
            bus.attach(SheilaRegion.CRTC, crtc)
            bus.attach(SheilaRegion.ACIA, acia)
            bus.attach(SheilaRegion.SERIAL_ULA, serialUla)
            bus.attach(SheilaRegion.VIDEO_ULA, videoUla)
            bus.attach(SheilaRegion.SYSTEM_VIA, systemVia)
            if (hasUserVia) bus.attach(SheilaRegion.USER_VIA, userVia)
            bus.attach(SheilaRegion.FDC, fdc)
        }
        crtc.output = video
        clock.onTick = ::tick
        systemVia.reset()
        userVia.reset()
        cpu.reset()
    }

    /**
     * Press BREAK. It resets the CPU and the user VIA, but not the system VIA, so
     * the OS can tell BREAK from power-on (MAME `bbcb.cpp`, `trigger_reset`).
     */
    fun reset() {
        userVia.reset()
        // The disc interface's reset line follows the board's.
        fdc?.reset()
        cpu.reset()
    }

    /** Execute one CPU instruction or interrupt; return the elapsed machine ticks. */
    fun step(): Int {
        val before = clock.ticks
        cpu.irqAsserted = systemVia.irq || (hasUserVia && userVia.irq) || acia.irq || bus.interruptRequested
        // NMI is edge-triggered: one request per rising edge of the line.
        val nmi = fdc?.interrupt == true
        if (nmi && !nmiLine) cpu.requestNmi()
        nmiLine = nmi
        cpu.step()
        return (clock.ticks - before).toInt()
    }

    /** Run until at least [count] ticks have elapsed; stops at an instruction boundary. */
    fun runForTicks(count: Long) {
        require(count >= 0)
        val start = clock.ticks
        while (clock.ticks - start < count) step()
    }

    fun runForSeconds(seconds: Double) = runForTicks((seconds * BbcClock.TICKS_PER_SECOND).toLong())

    /** Which disc interface is fitted, so a state only goes back into a machine like it. */
    private val discInterfaceName: String get() = when (fdc) {
        is Wd1770 -> "1770"
        is Fdc8271 -> "8271"
        else -> "none"
    }

    /**
     * The machine's state: CPU, all the RAM, and every chip, enough for
     * [restoreState] on a machine of the same [model] and disc interface to
     * carry on exactly here. The ROMs and the media (tape and discs) are not
     * in it: [BbcSnapshot] keeps the media. Keys held now are not kept. Call
     * [finishDiscCommand] first, as a disc command under way can't be kept.
     */
    fun saveState(): ByteArray {
        val out = StateWriter()
        out.string(model.shortName)
        out.string(discInterfaceName)
        cpu.saveState(out)
        out.bytes(ram)
        out.long(clock.ticks)
        bus.save(out)
        keyboard.save(out)
        latch.save(out)
        sound.save(out)
        crtc.save(out)
        videoUla.save(out)
        video.save(out)
        acia.save(out)
        serialUla.save(out)
        systemVia.save(out)
        userVia.save(out)
        when (val controller = fdc) {
            is Wd1770 -> controller.save(out)
            is Fdc8271 -> controller.save(out)
        }
        rtc?.save(out)
        out.boolean(nmiLine)
        out.int(slowDataBus)
        out.boolean(soundWriting)
        out.int(portB)
        return out.toByteArray()
    }

    /**
     * Carries on from [state], which [saveState] made on a machine like this
     * one. The media must already be in.
     * @throws IllegalArgumentException if [state] is from another model or disc
     * interface, or damaged; the machine is then in no fit state to run.
     */
    fun restoreState(state: ByteArray) {
        val input = StateReader(state)
        val saved = input.string()
        require(saved == model.shortName) { "The saved state is for the ${BbcModel.named(saved)?.title ?: saved}, not the ${model.title}" }
        val savedDiscs = input.string()
        require(savedDiscs == discInterfaceName) {
            if (savedDiscs == "none") "The saved state is for a ${model.title} without a disc interface"
            else "The saved state is for a ${model.title} with a disc interface"
        }
        cpu.restoreState(input)
        val savedRam = input.bytes()
        require(savedRam.size == ram.size) { "The save state is damaged" }
        savedRam.copyInto(ram)
        clock.restore(input.long())
        bus.restore(input)
        keyboard.restore(input)
        latch.restore(input)
        sound.restore(input)
        crtc.restore(input)
        videoUla.restore(input)
        video.restore(input)
        acia.restore(input)
        serialUla.restore(input)
        systemVia.restore(input)
        userVia.restore(input)
        when (val controller = fdc) {
            is Wd1770 -> controller.restore(input)
            is Fdc8271 -> controller.restore(input)
        }
        rtc?.restore(input)
        nmiLine = input.boolean()
        slowDataBus = input.int(0..0xFF)
        soundWriting = input.boolean()
        portB = input.int(0..0xFF)
        require(input.atEnd) { "The save state is damaged" }
    }

    /**
     * Runs on until the disc controller is between commands, for at most
     * [limitTicks]: a command waiting on an empty drive never ends.
     */
    fun finishDiscCommand(limitTicks: Int = 2 * BbcClock.TICKS_PER_SECOND) {
        val controller = fdc ?: return
        val start = clock.ticks
        while (controller.commandRunning && clock.ticks - start < limitTicks) step()
    }

    /**
     * The MODE 7 screen as text: 25 rows of R1 characters from the 6845 start
     * address. Codes below 32 (teletext control codes) show as spaces.
     */
    fun teletextLines(): List<String> {
        val width = crtc.register(1)
        return (0 until 25).map { row ->
            (0 until width).map { column ->
                val ma = (crtc.startAddress + row * width + column) and 0x3FFF
                val code = video.memory[ScreenAddress.of(ma, 0, latch.screenWrap) and video.addressMask].toInt() and 0x7F
                if (code < 0x20) ' ' else code.toChar()
            }.joinToString("").trimEnd()
        }
    }

    private fun tick(ticks: Long) {
        sound.tick()
        serialUla.tick()
        fdc?.tick()
        val oneMhzEdge = ticks and 1L == 0L
        if (oneMhzEdge) {
            systemVia.tick()
            if (hasUserVia) userVia.tick()
            if (!latch.keyboardPolled) {
                keyboard.scan()
                systemVia.setCa2(keyboard.keyInColumn)
            }
        }
        if (oneMhzEdge || videoUla.fastCharacterClock) crtc.tick()
    }

    private fun updateSlowDataBus() {
        // The SN76489 takes the byte as its write enable (latch B0) goes low.
        if (latch.soundWriteEnabled && !soundWriting) sound.write(slowDataBus)
        soundWriting = latch.soundWriteEnabled
        if (latch.keyboardPolled) {
            slowDataBus = keyboard.poll(slowDataBus)
            systemVia.setCa2(keyboard.keyInColumn)
        }
        rtc?.let {
            slowDataBus = it.bus(slowDataBus, portB, latch[AddressableLatch.SPEECH_READ], latch[AddressableLatch.SPEECH_WRITE])
        }
    }
}
