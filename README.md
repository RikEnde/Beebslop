# Beebslop

An emulator of the Acorn BBC Microcomputer, in Kotlin Multiplatform: the
Model A, Model B, B+64, B+128 and Master 128. By default it is a Model B with
Acorn's disc interface. It is built the same way as its sibling
[Elkslop](https://github.com/RikEnde/elkslop), an Acorn Electron emulator: a
platform-free emulation core, a Swing desktop front end, and headless tests that
run the real ROMs. It has seven modules:

- `cpu`: a standalone 6502 and 65C12, all 256 opcodes, with a disassembler and
  the core of a debugger.
- `bbc`: the chips, memory map and machine clock of each model, and a headless
  `BbcMachine` that boots the real ROMs.
- `debugger`: a Swing debugger window for any machine built on `cpu`.
- `dap`: a Debug Adapter Protocol server, so editors can debug programs on any
  machine the `debugger` can.
- `devkit`: cross-development: a BBC BASIC tokeniser, a 6502 assembler in the
  syntax of BASIC's inline assembler, and a writer for UEF tapes.
- `host`: runs a BBC Micro in real time without a window: the emulation thread,
  sound, typing, tape, disc and state files, the options and headless runs.
- `desktop`: the window (Swing) around `host`, with menus, the keyboard and the
  debugger.

## Run it

```sh
./run.sh                           # open the emulator window
./run.sh --scale 2                 # a 1408 x 1056 window
./run.sh --model Master            # a Master 128
./run.sh --screenshot boot.png     # no window: boot, save a PNG, exit
./run.sh --tape tapes/welcome-english.uef --type 'CHAIN ""\n'   # load and run from tape
./run.sh --disc discs/welcome.ssd --boot                         # boot a disc
./run.sh --run programs/hello.bas  # build a BASIC source, load it from tape and run it
./run.sh --help
```

`run.sh` builds the desktop jar with Gradle if needed, then runs it. It needs a
JDK 17 or newer: `$JAVA_HOME`, else `.tools/jdk`, else `java` on the `PATH`. The
ROMs are built into the jar, so `desktop/build/libs/beebslop.jar` runs from any
directory without `--roms`; `--roms DIR` reads them from a directory instead.
To run without Gradle or Java installed, see [Standalone app](#standalone-app).

| Option | Meaning |
|---|---|
| `--model NAME` | `A`, `B`, `B+64` (or `B+`), `B+128` or `Master` (default: `B`); see [Models](#models) |
| `--roms DIR` | Directory with the ROMs (default: built in); see [Models](#models) for the files |
| `--cmos FILE` | Where the Master's CMOS RAM is kept (default: `~/.beebslop/cmos.bin`); a missing file starts with the factory settings. Without a window, it is used and saved only if this is given |
| `--scale 1\|2` | Window size; 1 is 704 x 528 (default: 1) |
| `--screenshot FILE` | Run without a window, save a PNG of the picture, then exit |
| `--disassemble A-B` | Run without a window, then print the machine code from hex address A to B, as in `--disassemble FFE3-FFF9`; with `--screenshot`, the picture comes from the same run |
| `--origin ADDR` | Number the listing from hex ADDR, for code that is copied there to run |
| `--frames N` | 50ths of a second to run before the screenshot or listing (default: 150) |
| `--break ADDR` | Stop at hex ADDR and open the debugger; repeat for more. Without a window (with `--disassemble`), the run ends there instead and the registers are printed before the listing |
| `--debug-port N` | Let an editor debug `.asm` sources over the Debug Adapter Protocol on port N of this computer; 0 picks a free one. See [Debugging in IntelliJ and other editors](#debugging-in-intellij-and-other-editors) |
| `--tape FILE` | Put a UEF cassette image in the recorder; a BASIC (`.bas`) or assembler (`.asm`) source is built onto a tape first |
| `--run FILE` | Put FILE in the recorder as `--tape` does, load and run its program, with fast loading on |
| `--disc FILE` | Put an SSD or DSD disc image in drive 0 |
| `--disc1 FILE` | Put an SSD or DSD disc image in drive 1 |
| `--boot` | Press SHIFT+BREAK at power-on, to boot the disc in drive 0 |
| `--state FILE` | Carry on from a save state made with **Machine > Save State As...** |
| `--no-dfs` | Leave out the Model B's disc interface, even if `dnfs.rom` is there |
| `--type TEXT` | Type TEXT after boot; `\n` starts a new line |
| `--no-sound` | Run without sound |
| `--log-keys` | Print each host key event and the BBC key it maps to |

The window shows the picture and runs in real time. **Machine** has Pause
(Cmd+P, or Ctrl+Shift+P off macOS), Power Cycle, Restart As (switch to another
model, keeping the tape, the discs and the Master's CMOS RAM), the
[save states](#save-states) and a Sound switch; **Edit** has Paste as Typing;
**Tape** inserts, rewinds, ejects and saves cassettes, and turns on Fast Loading;
**Disc** inserts, ejects, write-protects and saves the discs in drives 0 and 1;
**Keys** has BREAK and its variants, keys a host keyboard lacks, f0-f9 and the
keyboard layout; **Debug** opens the debugger; **View** sets the size;
**Help > Keyboard** lists the keys.

### Models

| Model | CPU | Memory | ROMs | Discs |
|---|---|---|---|---|
| A | 6502 | 16 KiB | MOS 1.20, BASIC II | None |
| B | 6502 | 32 KiB | MOS 1.20, BASIC II, DNFS 1.20 | 8271 |
| B+64 | 6502 | 32 KiB, 20 KiB shadow, 12 KiB paged | MOS 2.00, BASIC II, DFS 2.26 | WD1770 |
| B+128 | 6502 | as the B+64, and 64 KiB sideways RAM in banks 0, 1, 12 and 13 | as the B+64 | WD1770 |
| Master 128 | 65C12 | 32 KiB, 20 KiB shadow, 4 KiB ANDY, 8 KiB HAZEL, 64 KiB sideways RAM in banks 4-7 | MOS 3.20 and its seven paged ROMs | WD1770 |

The ROM files, built in or in the `--roms` directory:

| Model | Files |
|---|---|
| A | `os.rom`, `basic.rom` |
| B | `os.rom`, `basic.rom`, and `dnfs.rom` for discs |
| B+64, B+128 | `bplus/os.rom` (MOS 2.00), `basic.rom`, `bplus/dfs.rom` (Acorn 1770 DFS 2.26) |
| Master 128 | `master/mos.rom` (MOS 3.20), and in banks 9-15 `master/dfs.rom` (DFS 2.24), `viewsht.rom` (ViewSheet), `edit.rom` (Edit), `basic4.rom` (BASIC IV), `adfs.rom` (ADFS 1.50), `view.rom` (View 3.0) and `terminal.rom` (Terminal) |

The Model A is the B's board with half the RAM and without the user VIA and
the disc interface. Its 16 KiB repeats at `&4000`, so the OS finds 16K, and
modes 0-3, which need more screen memory, are refused with `Bad MODE`.

The B+ and Master can show the screen from shadow RAM, leaving main RAM free
for programs: `MODE 128+n` selects one, and on the Master so does
`*SHADOW`. The B+128's banner says `Acorn OS 128K`.

The Master keeps its `*CONFIGURE` settings in the CMOS RAM of its clock chip,
saved in `~/.beebslop/cmos.bin`. A missing file starts with the factory
settings: BASIC IV, DFS, MODE 7, no boot, `DELAY 32`, `REPEAT 8`. As on a real
Master, holding R at power-on clears the CMOS RAM; after BREAK, `*CONFIGURE LANG
12` and `*CONFIGURE FILE 9` get BASIC and the DFS back. The clock is the host's
local time; MOS 3.20 shows the year as `19` and the last two digits.

Not emulated: the Master's numeric keypad, cartridge sockets and Econet; the
Tube on any model.

### Disassembler

`--disassemble` lists memory as the CPU sees it after the run (RAM, the paged
ROM or the OS), reading it without side effects. Run a program first with
`--type` or `--boot`, and raise `--frames` for one that loads from tape. Addresses
take an optional `$`, `&` or `0x`. The listing uses `$` hex, marks undocumented
opcodes with `*`, and has the same format as Elkslop's:

```sh
./run.sh --disassemble FFE3-FFF9
FFE3  C9 0D     CMP #$0D
FFE5  D0 07     BNE $FFEE
...
FFEE  6C 0E 02  JMP ($020E)
```

The disassembler itself is `cpu/src/commonMain/kotlin/beebslop/cpu/Disassembler.kt`,
from Elkslop. It knows no machine: it reads through a side-effect-free `peek` and
can take a function that names addresses, so a front end can show `JSR OSWRCH`.

With `--break`, a headless run stops as soon as the CPU is about to execute
that address; `--frames` is then the most it runs. For example, to stop at the
first character the OS prints:

```sh
./run.sh --break FFEE --disassemble FFEE-FFF0
Breakpoint at FFEE: PC=FFEE A=0A X=FF Y=03 SP=F9 P=65 nV-bdIzC
FFEE  6C 0E 02  JMP ($020E)
```

### Debugger

**Debug > Debugger...** (Cmd+B on macOS, Ctrl+Shift+B elsewhere; Cmd+D is
Insert Disc) opens a window on the running machine. It shows the code around
the PC, the registers and flags, the stack, the breakpoints and a memory dump.
While the machine runs they update ten times a second. When it stops, the code
view jumps to the next instruction to run, marked `▶`. The window is Elkslop's,
and works the same way.

| Key | Button | |
|---|---|---|
| F5 | Continue | Run until a breakpoint |
| F6 | Pause | Stop at the end of the frame (also Machine > Pause, Cmd+P) |
| F7 | Step Into | Run one instruction, or take one interrupt |
| F8 | Step Over | Run one instruction; a JSR runs until it returns, and interrupts run to their RTI |
| Shift+F8 | Step Out | Run until the current subroutine or interrupt handler returns |
| F9 | | Toggle the breakpoint on the selected line |

These keys work in the debugger window; in the main window F1-F9 are still the
BBC's function keys. On macOS, hold Fn for them if they control the Mac.

Click a line's left edge, or double-click it, to toggle its breakpoint
(shown `●`). Right-click a line to run to it, or to show the code or memory its
operand names. **Go to** takes a hex address or a name such as `OSWRCH` or
`SYSVIA_IFR`, and stops the view following the PC until you click **Follow PC**
again or the machine stops. Scroll the memory dump with the mouse wheel.
Breakpoints stop the machine before their instruction runs, and stay set when
the window closes. **Debug > Break into Debugger** pauses the machine and opens
the window.

The listing names the OS entry points and vectors, and the registers of the
chips in SHEILA (`BbcLabels.kt`), so `STA $FE40` shows as `STA SYSVIA_ORB`. The
memory view reads I/O without side effects, so looking at a VIA doesn't clear
its interrupt flags.

Step Over waits for a JSR to return to the next instruction. A routine that
reads data placed after its JSR returns past that data instead, so Step Over
runs on to the next breakpoint; use Step Into, then Step Out, for those.

Stepping can stop in the middle of a frame; the screen then shows what is in
screen memory at that moment, drawn with the present mode and palette, so
changes made partway down each frame don't show until it runs on. Lines above the PC are found by
decoding forwards from a little way back, so after data they may be wrong; the
lines from the PC on are always right.

### Debugging in IntelliJ and other editors

With `--debug-port`, an editor that speaks the
[Debug Adapter Protocol](https://microsoft.github.io/debug-adapter-protocol/)
can debug an `.asm` source on the BBC Micro: breakpoints in the source, stepping
by line, and the registers, labels and constants when it stops.

To set up IntelliJ, once:

1. Install the LSP4IJ plugin (0.31 or later).
2. In Settings | Build, Execution, Deployment | Debugger | Debug Adapter
   Protocol, add a debug adapter named `Beebslop`. On its Server tab:
   - Command: `./run.sh --debug-port 0` (0 picks any free port);
     add `--model Master` or another model to debug on that
   - Log pattern before proceeding:
     `DAP server listening at: ${address}:${port}`
3. On its Mappings tab, add the file name pattern `*.asm`, with language id
   `6502`. Without it, IntelliJ doesn't allow breakpoints in the source.
4. Add a run configuration of the type Debug Adapter Protocol that uses the
   `Beebslop` adapter. On its Configuration tab:
   - Working directory: the root of this project
   - File: the source to debug, such as `programs/greeting.asm`
   - Debug Mode: Launch
   - DAP parameters: `{"type": "beebslop", "request": "launch", "program": "${file}"}`

Then click in the gutter of the source to set a breakpoint, and debug that
configuration. It starts Beebslop, builds the source, and loads and runs it from
tape. IntelliJ's Console shows Beebslop's own messages; what the program prints
is on the BBC's screen.

Other editors can start `./run.sh --debug-port 4711`, wait for the
`DAP server listening` line, connect to that port and send a `launch`
request with the source as `program`, and `"stopOnEntry": true` to stop at its
first instruction.

There is no VS Code support yet. VS Code speaks the protocol, but it only
debugs with debugger types that an installed extension provides, and has no
built-in way to set up another server by hand, as LSP4IJ has. Beebslop would need
a small extension that names the debugger, starts or connects to it, and allows
breakpoints in `.asm` files. It would be kept outside this repository, which
has no editor-specific files.

A step runs the whole source line. Calls to code without source, such as the OS,
are stepped over, and interrupts run unseen. The 6502 keeps no record of calls,
so the call stack is a guess from the return addresses on the stack. Evaluate
takes a register, a label, a constant or an address such as `&2010`. Breakpoints
are addresses, so they also stop other code that runs there. BASIC programs can't
be debugged this way, and registers and memory can't be changed.

### Keyboard

There are two layouts, chosen in **Keys > Keyboard Layout**:

- **Physical** (the default, for games) maps keys by position, following MAME,
  so the symbols are the BBC's own: Shift+2 is `"` and the `'` key is `:`.
- **Natural** (for typing) types the character your own keyboard produces.
  The key pressed last replaces any key still held, so it is less suited to
  games.

| BBC key | Host key |
|---|---|
| f0-f9 | F10, F1-F9 (on a Mac, hold fn if they control the screen or sound) |
| BREAK | F12 (Keys menu: CTRL+BREAK for a cold start, SHIFT+BREAK to boot) |
| COPY | End |
| CAPS LOCK | Caps Lock, or Option/Alt in the Physical layout |
| SHIFT LOCK | Keys menu |
| DELETE | Backspace or Delete |
| ESCAPE | Esc |
| `^ ~` `_ £` `@` | `=`, `` ` `` and `\` in the Physical layout |
| `\ \|` | The key next to the left Shift on ISO keyboards, or the Keys menu |

The title bar shows `[CAPS]` and `[SHIFT LOCK]` while their LEDs are lit. With
CAPS LOCK on, a letter is a capital with or without SHIFT, as on the real
machine. Paste as Typing turns CAPS LOCK off when it meets lower case, and skips
characters the BBC can't type, such as `` ` ``.

### Tapes

Cassettes are [UEF](https://en.wikipedia.org/wiki/Unified_Emulator_Format)
images, gzipped or plain. **Tape > Insert Tape...** puts one in the recorder.
The disc interface starts the machine on disc, so type `*TAPE` first; then
`CHAIN ""` loads and runs the next program, and `*CAT` lists what's on the
tape. Tapes play at the real 1200 baud, about 120 bytes a second; **Tape > Fast
Loading** runs flat out while the motor is on. The title bar shows the tape's
name, `[FAST]` and `[MOTOR]`.

To save, choose **Tape > New Blank Tape** (or keep a tape in to record over it
from where it's wound), type `SAVE "NAME"` and press RETURN at "RECORD then
RETURN". **Tape > Save Tape As...** then writes the whole tape to a `.uef` file.
Rewind before loading what you just saved. Electron tapes in the same format
load too, for programs that don't need the Electron's hardware.

[`tapes/`](tapes/README.md) holds the Welcome cassette that came with the BBC
Micro, in English and German, as UEF images from the
[Stairway to Hell](https://www.stairwaytohell.com/) archive. They are © Acorn and
not covered by Beebslop's licence. [tapes/README.md](tapes/README.md) lists
what's on each one and where it came from.

### Writing programs

Write BBC BASIC in a `.bas` file or 6502 assembler in a `.asm` file, and run it
on the emulated BBC Micro in one step:

```sh
./run.sh --run programs/hello.bas
./run.sh --run programs/greeting.asm
```

`--run` builds the source onto a tape, puts it in the recorder, turns Fast
Loading on and types the commands that load and run it: `*TAPE`, then
`CHAIN"hello"` for BASIC, or `*LOAD greeting` and `CALL &2000` for machine code.
Insert Tape and `--tape` take sources too. Mistakes are reported with the file
and line, as in `programs/greeting.asm:14: No such label or constant: mesage`.

To make UEF tapes to keep, or to load on another emulator or a real BBC Micro
through its cassette port, build them with the `devkit` command:

```sh
./gradlew :devkit:buildPrograms        # programs/NAME.bas or .asm -> programs/build/NAME.uef
```

[`programs/README.md`](programs/README.md) describes the BASIC and assembler
sources, and the devkit's own command line, which puts several programs on one
tape, such as a BASIC loader and the code it loads. The devkit is Elkslop's,
ported; the same sources build for both machines.

### Discs

With `dnfs.rom` (built in, or in the `--roms` directory), the Model B has Acorn's disc interface and boots with
DFS: the banner says `Acorn DFS`, and PAGE is `&1900` instead of `&0E00`. The
B+ and Master have a WD1770 on the board, with Acorn's 1770 DFS; the Model A
has no disc interface. The 1770 reads and writes the same SSD and DSD images,
at single density, so ADFS discs, which are double density, can't be used yet.
**Disc > Drive 0 > Insert Disc...** (or Drive 1) puts an SSD or DSD image in a
drive. SHIFT+BREAK boots the disc in drive 0, `*CAT` lists it, and
`CHAIN "NAME"` runs a BASIC program. A disc has no "next file", so `CHAIN ""`
only works on tape. A double-sided disc's second side is drive 2 (drive 1's is
drive 3).

Changes go back to the image file: when the drives stop, about two seconds after
the last access, and when the disc is ejected or the window closes. A file you
can't write to is inserted write-protected, and **Write Protect** makes DFS
refuse to write with `Disk read only`. **New Blank Disc** makes a formatted, empty
disc in memory; **Save Disc As...** writes it to a file, which then gets its
changes. The title bar shows each drive's disc and `[DISC]` while the drives run.

[`discs/`](discs/README.md) holds the Welcome disc, with FORM40, FORM80 and
VERIFY, and blank formatted discs. [discs/README.md](discs/README.md) says where
each came from.

### Save states

Beebslop saves the machine when you quit and carries on from there the next time
it starts: the model, the program in memory, the screen mode, the tape in the
recorder and how far it has wound, and the discs. The state is kept in
`~/.beebslop/resume.beebstate`, beside the Master's CMOS RAM. A disc inserted
from a file stays in that file and is read from it again, so changes made to it
in the meantime aren't lost. **Machine > Delete Resume State...** deletes that
state; nothing is saved when you quit that time, so the next start is fresh.
Starting with a tape, disc, `--type`, `--run` or `--boot` also starts fresh, as
does `--model` with a model other than the saved one, or `--no-dfs` when the
saved Model B has its disc interface; the state is then replaced on quitting.

**Machine > Save State As...** saves the machine to a file you name
(`.beebstate`), and **Load State...** or `--state FILE` carries on from it. Named
states keep their own copies of the discs, so they still work however the disc
files change; a disc loaded from one has no file until **Save Disc As...**.

Save states hold everything except the ROMs, including the sideways, shadow and
paged RAM, and the Master's CMOS RAM, which then replaces the one in
`~/.beebslop/cmos.bin`. A state saved while a disc command is running is taken
just after it ends; one that doesn't end within 2 seconds, waiting on an empty
drive, is saved as though it failed, and DFS tries it again. States are tied to
the format's version (`BbcSnapshot.VERSION`); one from another version isn't
loaded, and the machine starts fresh.

### Standalone app

```sh
./gradlew :desktop:packageApp    # desktop/build/jpackage/app-image/Beebslop.app
./gradlew :desktop:packageDmg    # desktop/build/jpackage/dmg/Beebslop-1.0.0.dmg
```

These build an app that needs neither Gradle nor Java: jpackage bundles a
trimmed Java runtime, so it is about 80 MB. It contains the ROMs, the tapes in
`tapes/` and the discs in `discs/`, and **Insert Tape** and **Insert Disc** open
on those. Discs from inside the app are never written back to: their changes stay
in memory until **Save Disc As...**, which opens in `~/Documents`. Writing inside
the app would break its signature, and fails anyway in `/Applications`.

jpackage only builds for the OS it runs on, so `packageDmg` works on macOS only;
on Windows and Linux, `packageApp` makes an app folder with the same contents.
It needs a JDK 17 or newer. The app is unsigned (jpackage signs it ad hoc), so
on first launch macOS refuses to open it by double-click: right-click it, choose
**Open**, then **Open** again.

## Platform independence

The emulation core lives in `commonMain` source sets and depends only on the
common Kotlin standard library. It declares JVM and Kotlin/Native macOS, Linux and
Windows targets. Loading test fixtures and ROM files lives in `jvmTest`. Only the
JVM tests have been run so far. The `desktop` front end and the `debugger` window
are JVM-only, because they use Swing, and so is the `dap` server, for its sockets.
`host` and `devkit` keep what they can in common Kotlin (the Natural keyboard
layout and the sound fade; the tokeniser, assembler and tape writer), but
declare only a JVM target, for files, threads and `javax.sound`.

## Build and test

Use a JDK 17 or newer. The Gradle wrapper pins Gradle 9.7.0 and verifies its
archive checksum; Kotlin is pinned to 2.4.21.

```sh
./gradlew :cpu:jvmTest :bbc:jvmTest :debugger:jvmTest :devkit:jvmTest :dap:jvmTest :host:jvmTest :desktop:jvmTest
```

Tests use checked-in fixtures, ROMs, tapes and discs; they download nothing.
The tests fail if the ROMs, tapes or discs they use are missing.

## CPU module

The production code is in `cpu/src/commonMain/kotlin/beebslop/cpu`.

- `MemoryBus.kt`: the boundary between the CPU and the machine.
- `CpuState.kt`: validated register values for inspection and initialization.
- `StatusFlag.kt`: named processor-status bits.
- `Instruction.kt`: instruction and addressing-mode names, and the
  `UndocumentedOpcodeException` thrown in strict mode.
- `InstructionSet.kt`: explicit lookup table for all 256 opcodes, with the 105
  undocumented ones in a separate, marked section.
- `StateData.kt`: `StateWriter` and `StateReader`, which write and read the
  values of a save state in order.
- `Cpu6502.kt`: instruction execution, address calculation, arithmetic, stack,
  and interrupt handling. Each instruction emits its actual read/write sequence;
  cycle counts are derived from those accesses rather than a separate table.
  `lastStep` (`StepKind.kt`) says whether the last step ran an instruction, took
  an IRQ or NMI, or idled halted.
- `Disassembler.kt`: a listing of any range of memory, read through a
  side-effect-free `peek`, with undocumented opcodes marked and optional names
  for addresses; for the NMOS 6502, or the 65C12 with `cmos = true`.
- `Debugger.kt`: breakpoints, step into, over and out, and run to an address.
  It never runs the CPU: the machine's loop asks `shouldStop(cpu)` before each
  step and calls `stepped(cpu)` after, so timing and interrupt lines stay the
  machine's business, and any 6502 machine can use it. `active` is false with no
  breakpoints and no step under way, so the loop can skip both calls.

### Connecting a machine

Implement `MemoryBus` to route reads and writes to RAM, ROM, or hardware:

```kotlin
import beebslop.cpu.Cpu6502
import beebslop.cpu.MemoryBus

val memory = ByteArray(65536)
val bus = object : MemoryBus {
    override fun read(address: Int): Int = memory[address].toInt() and 0xFF

    override fun write(address: Int, value: Int) {
        memory[address] = value.toByte()
    }
}

// A tiny program: LDA #$42; STA $80; JMP $0204.
memory[0x0200] = 0xA9.toByte()
memory[0x0201] = 0x42
memory[0x0202] = 0x85.toByte()
memory[0x0203] = 0x80.toByte()
memory[0x0204] = 0x4C
memory[0x0205] = 0x04
memory[0x0206] = 0x02
memory[0xFFFC] = 0x00
memory[0xFFFD] = 0x02

val cpu = Cpu6502(bus)
cpu.reset() // Seven bus cycles; loads PC from $FFFC/$FFFD.
cpu.step()  // LDA: two cycles.
cpu.step()  // STA: three cycles. memory[$80] is now $42.
```

`step()` completes one instruction, or services one interrupt, and returns its
CPU cycle count. `totalCycles` accumulates bus cycles, including reset. It is not
reset by `reset()` or `loadState()`.

Every bus call represents a CPU cycle, including dummy reads and the original-
value write of an NMOS read-modify-write instruction. The machine can advance
its hardware clock in those calls and account for contention separately. The
CPU itself performs no sleeping, pacing, allocation of machine memory, or
host I/O. Bus callbacks must not re-enter the CPU or throw.

Registers are readable but not directly mutable. `state()` returns their values;
`loadState()` validates and loads them without accessing memory. It clears pending
NMI and resamples I, preserves the IRQ input and cycle count, and is intended for
tests/debuggers. It is not an exact whole-machine save-state facility:
`saveState()` and `restoreState()` are, keeping the interrupt pipeline and the
cycle count too.

### Implemented behavior

- All 256 NMOS 6502 opcodes: the 151 documented ones and the 105 undocumented
  ones (see below), with their addressing modes and bus cycles.
- Binary and NMOS decimal ADC/SBC, including NMOS flag behavior.
- Zero-page, stack, and 16-bit address wrapping; indirect JMP page-wrap quirk.
- Page-crossing cycles, taken-branch cycles, dummy accesses, and RMW double writes.
- Reset, BRK, IRQ, NMI, RTI, and the status-byte conventions for stack operations.
- IRQ-mask delay after CLI, SEI, and PLP; immediate mask restoration after RTI.
- With `cmos = true`, the Master's 65C12 (`InstructionSet.cmos`): BRA, PHX,
  PHY, PLX, PLY, STZ, TRB, TSB, INC A, DEC A, the new BIT modes, `(zp)`
  addressing and `JMP (abs,X)`; valid N and Z in decimal mode, with its extra
  cycle; D cleared by interrupts and BRK; `JMP (abs)` without the page-wrap bug;
  shifts and rotates with absolute X a cycle shorter without a page crossing;
  dummy reads where the NMOS chip writes twice or reads the wrong page; and
  every other opcode a NOP of the 65C02's length and timing. It has no Rockwell
  bit instructions, WAI or STP, as on the 65C12.

IRQ is level-sensitive: set `irqAsserted` and leave it set until its source is
cleared. `requestNmi()` represents one active NMI edge and latches a pending
request. At a step boundary, pending NMI wins over eligible IRQ. Reset clears
pending NMI but leaves the externally driven IRQ level alone.

This is an instruction-stepped CPU with bus-access sequencing, **not a pin-level
6502 model**. IRQ/NMI are serviced at step boundaries. Exact intra-instruction
interrupt polling, branch interrupt-poll quirks, NMI hijacking of BRK/IRQ vectors,
RDY stalls, SO input, and asynchronous reset are not implemented. Full BBC Micro
timing compatibility will require further work around these boundaries.

#### Undocumented opcodes

They run as on a real NMOS 6502, because some BBC Micro software uses them:

- Stable combinations: SLO, RLA, SRE, RRA, DCP, ISC (read-modify-write, then an
  ALU operation), SAX, LAX, ANC, ALR, ARR (including its NMOS decimal-mode
  behavior), SBX, LAS, the `$EB` duplicate of SBC, and 27 NOPs that still perform
  their addressing mode's reads.
- Unstable on real chips: ANE (`$8B`) and LXA (`$AB`) use the magic constant
  `$EE`; SHA, SHX, SHY and TAS AND the value with the base address's high byte + 1,
  and on a page crossing the value also replaces the address's high byte. These
  follow the reference vectors; software relying on them is unreliable on real
  6502s too.
- JAM (12 opcodes) halts the CPU: `halted` becomes true, IRQ and NMI are ignored,
  and each `step()` performs one idle read of `$FFFF` so machine time continues.
  `reset()` restarts it. The desktop app pauses and reports a JAM.

Set `rejectUndocumentedOpcodes = true` for a strict mode that throws
`UndocumentedOpcodeException` after the opcode fetch instead. This helps catch a
program, or an emulator bug, that has jumped into data.

Hardware power-on register values
are undefined; the core starts deterministically with zeroed A/X/Y/PC/SP and I
set. The initial reset takes SP from $00 to $FD. Subsequent resets decrement the
current SP by three and preserve A/X/Y and decimal mode.

### Verification

`commonTest` covers reset/interrupt sequences, stack behavior, bus accesses,
address boundaries, flags, and errors. Arithmetic tests exhaust all 131,072
input/carry combinations for each binary ADC and SBC, plus 40,000 valid BCD
addition/subtraction cases.

`jvmTest` additionally runs:

- 60,700 pinned [SingleStepTests](https://github.com/SingleStepTests/65x02)
  cases covering all 256 opcodes, comparing registers, memory, every bus
  address/value/direction, and cycle counts. This includes all 10,000 cases for
  immediate ADC, SBC and ARR, with valid and invalid decimal digits.
- [Klaus Dormann's functional test](https://github.com/Klaus2m5/6502_65C02_functional_tests),
  starting at $0400 and requiring the success loop at $3469, with an instruction
  limit to make failures terminate.
- The same suite's 65C02 extended opcodes test, built without the Rockwell and
  WDC instructions, on the 65C12, to its success loop at $23F0; and Bruce
  Clark's decimal mode test, built for the 65C02.

See `cpu/src/jvmTest/resources/reference/README.md` for provenance and licenses.
These tests establish the CPU behavior above; they do not establish
complete BBC Micro compatibility or pin-level interrupt accuracy.

## BBC machine module

The production code is in `bbc/src/commonMain/kotlin/beebslop/bbc`.

| File | Contents |
|---|---|
| `BbcModel.kt` | The models and how they differ |
| `BbcMachine.kt` | One machine of a model: the chips and their wiring, with BASIC in ROM 15 on the A and B |
| `BbcMemoryBus.kt` | Address decoding, per the *Advanced User Guide*, chapter 17, and the B+ and Master's shadow and paged RAM and ACCCON |
| `PagedRoms.kt` | The paged ROM sockets and sideways RAM, and ROMSEL |
| `Sheila.kt` | The SHEILA device table and the `IoDevice` interface |
| `BbcClock.kt` | Machine time in 2 MHz ticks, with 1 MHz cycle stretching |
| `Via6522.kt` | The 6522 VIA, used twice: the system VIA and the user VIA |
| `AddressableLatch.kt` | IC32, the 74LS259 on system VIA port B |
| `KeyboardMatrix.kt` | The keyboard matrix, its scan counter and the start-up links |
| `KeyboardText.kt` | Which key and SHIFT type each character |
| `Typist.kt` | Presses keys frame by frame, for pasted text and menu chords |
| `Crtc6845.kt` | The HD6845S CRTC: registers, counters and vertical sync |
| `VideoUla.kt` | The video ULA's control and palette registers |
| `ScreenAddress.kt` | The board's screen address logic, including scroll wrap-around |
| `Video.kt` | The picture, built one character at a time from the 6845's outputs |
| `Saa5050.kt` | The SAA5050 teletext character generator for MODE 7 |
| `TeletextFont.kt` | The SAA5050's character shapes, generated from Bedstead |
| `Sn76489.kt` | The SN76489A sound chip, and resampling for the host |
| `Acia6850.kt` | The 6850 ACIA: receiver, transmitter, DCD and interrupts |
| `SerialUla.kt` | The serial ULA: cassette cells, motor relay and baud clocks |
| `Tape.kt` | A cassette: playing, recording, and reading and writing UEF images |
| `Disc.kt` | A floppy disc as tracks of sectors with ID fields, and SSD/DSD images |
| `DiscController.kt` | A drive, and what the machine needs of a disc controller |
| `Fdc8271.kt` | The 8271 disc controller and its two drives, with rotation timing |
| `Wd1770.kt` | The B+ and Master's WD1770 disc controller and its drive control latch |
| `Mc146818.kt` | The Master's clock, with its CMOS RAM, on the system VIA |
| `BbcLabels.kt` | Names for the OS entry points, the vectors and the SHEILA registers, for the disassembler and the debugger |
| `BbcSnapshot.kt` | A save state: the machine's state with its tape, discs and the host's notes |

`BbcMachine.saveState` and `restoreState` save and restore the hardware: the
CPU, all the RAM, and every chip's registers and counters, built on
`StateWriter` and `StateReader` in `cpu`. A state only goes back into a machine
of the same model with the same disc interface. Keys held down, the picture
drawn so far and the host's sound samples are left out; the picture is drawn
again within a field. `BbcSnapshot` adds the tape, discs and the host's notes,
such as file names, in one byte array, so every host gets the same save states.

### Memory map

| Address | Contents | Bus cycle |
|---|---|---|
| `&0000-&7FFF` | RAM, 32 KiB | 2 MHz |
| `&8000-&BFFF` | Paged ROM, selected by ROMSEL | 2 MHz |
| `&C000-&FBFF`, `&FF00-&FFFF` | MOS 1.20 | 2 MHz |
| `&FC00-&FDFF` | FRED and JIM, the 1 MHz bus; nothing fitted reads `&FF` | 1 MHz |
| `&FE00-&FEFF` | SHEILA; see below | per device |

| SHEILA | Device | Bus cycle | Emulated |
|---|---|---|---|
| `&00-&07` | 6845 CRTC | 1 MHz | Registers, counters, vsync |
| `&08-&0F` | 6850 ACIA | 1 MHz | Yes; RS423 has nothing connected |
| `&10-&17` | Serial ULA | 1 MHz | Cassette; RS423 has nothing connected |
| `&18-&1F` | STATID (Econet station number) | 1 MHz | No |
| `&20-&2F` | Video ULA | 2 MHz | Registers |
| `&30-&3F` | ROMSEL | 2 MHz | Yes |
| `&40-&5F` | System VIA | 1 MHz | Yes, without the shift register |
| `&60-&7F` | User VIA | 1 MHz | Yes, with nothing on its ports |
| `&80-&9F` | 8271 disc controller | 2 MHz | With `dnfs.rom`; otherwise reads `&FF`. The B+ has its WD1770 here: the drive control latch at `&80`, the 1770 at `&84-&87` |
| `&A0-&BF` | 68B54 ADLC (Econet) | 2 MHz | No |
| `&C0-&DF` | uPD7002 ADC | 1 MHz | No |
| `&E0-&FF` | Tube | 2 MHz | No |

The address ranges are from the *Advanced User Guide*, chapter 17. The list of
1 MHz devices is from
[BeebWiki: Cycle stretching](https://beebwiki.mdfs.net/Cycle_stretching). SHEILA
addresses with no device attached read `&FE`, and the empty disc controller slot
reads `&FF` when no disc interface is fitted, as in MAME. Real hardware leaves
the data bus floating, and emulators differ: b2 returns 0. The Model A has no
user VIA, so `&60-&7F` reads `&FE` there.

**The B+ and Master** add RAM, paged by ROMSEL bit 7 and the access control
register ACCCON at `&FE34`. This follows MAME's `bbcbp.cpp` and `bbcm.cpp`,
and Tom Seddon's notes in [b2](https://github.com/tom-seddon/b2).

| | B+ | Master 128 |
|---|---|---|
| ROMSEL | Bits 0-3 pick one of 16 banks; bit 7 pages RAM in at `&8000` | The same; it reads back |
| Paged RAM | 12 KiB at `&8000-&AFFF` | 4 KiB (ANDY) at `&8000-&8FFF` |
| Shadow RAM | 20 KiB at `&3000-&7FFF`: ACCCON bit 7 shows it, and gives it to code in the VDU driver, `&C000-&DFFF` (and `&A000-&AFFF` with the paged RAM in) | The same 20 KiB: ACCCON bit 0 (D) shows it; bit 2 (X) gives it to all code, bit 1 (E) to the VDU driver unless HAZEL is in |
| HAZEL | | 8 KiB at `&C000-&DFFF` over the MOS, with ACCCON bit 3 (Y) |
| Other ACCCON bits | | Bit 6 (TST) reads the MOS at `&FC00-&FEFF`; bit 7 (IRR) asserts IRQ |

The CPU tells the bus where each instruction starts, which is how the bus
knows whether the VDU driver is running.

On the Master, SHEILA is laid out differently: the 6845, ACIA and serial ULA
as on the B, the ADC at `&18-&1F` (not emulated), the video ULA at `&20-&23`,
the 1770's drive control latch at `&24` and the 1770 at `&28-&2B`, ROMSEL at
`&30`, ACCCON at `&34`, and the VIAs at `&40-&7F`. The MC146818 clock hangs off
the system VIA: port A is its data bus, port B bits 6 and 7 its chip select and
address strobe, and latch bits 1 and 2, the B's speech lines, its read and data
strobe lines.

**Paged ROMs.** The board has four sockets, which the *Advanced User Guide*
numbers as ROMs 12-15 (chapter 21). ROMSEL is write-only, and without an
expansion board only its two low bits select a socket, so each ROM also answers
under three other numbers: BASIC, in ROM 15, also appears as 3, 7 and 11. This
follows MAME's `bbcb.cpp`. Empty sockets read `&FF`.

**Timing.** Machine time counts 2 MHz ticks. The CPU and video share RAM by
interleaving, so the display never holds up the CPU, and an ordinary bus cycle is
one tick. A 1 MHz access is stretched until it ends on a 1 MHz clock edge, which
makes it 2 or 3 ticks depending on the phase it starts in. Each access in an
instruction is stretched separately, so `INC &FE60` stretches its read and both
writes. In this model the 1 MHz edges fall on even ticks. The VIAs and the
keyboard's scan counter tick on those edges; the CRTC ticks once per character,
at 2 MHz or 1 MHz as the video ULA selects.

### Chips and wiring

The wiring follows MAME's `bbcb.cpp` and the *Advanced User Guide*, chapter 23.

- **System VIA.** Port A is the slow data bus to the keyboard and the sound
  chip. Port B bits 0-3 drive the addressable latch; bits 4-7 read 1 (fire
  buttons up, no speech chip). CA1 is the CRTC's vertical sync and CA2 the
  keyboard interrupt.
- **Addressable latch.** B0 enables sound writes, B3 switches the keyboard
  between polled and free-running, B4-B5 give the screen size for wrap-around,
  B6-B7 drive the lock LEDs.
- **Interrupts.** IRQ is the OR of both VIAs and the ACIA. The ACIA has to be
  there for the OS to run: its interrupt handler checks the ACIA first, and an
  absent device reading `&FE` looks like an ACIA interrupt that never clears.
- **Power-on and BREAK.** The machine starts powered on, with both VIAs reset.
  BREAK resets the CPU and the user VIA but not the system VIA, which is how the
  OS tells BREAK from power-on: it reads the system VIA's interrupt enable
  register first thing.
- **6522 timers.** Timer 1 counts N ... 0, `&FFFF`, then reloads N, flagging as
  it reaches `&FFFF`, so it runs N+2 cycles; it reloads in one-shot mode too.
  Timer 2 is one-shot and keeps counting. After T1C-H or T2C-H is written, the
  counter holds for one cycle. This follows MAME's `6522via.cpp`. MOS 1.20
  loads timer 1's latch with `&270E` (9998) in free-running mode, which gives
  its 100 Hz clock: 10,000 cycles.
- **6845 in MODE 7.** MODE 7 uses interlace sync and video mode, where the
  raster counter steps by 2 and a row ends when it matches R9 ignoring bit 0.
  Each field then has 31 rows of 10 lines plus 2, which is 312 lines of 64 µs,
  and vertical sync comes at 50 Hz. The extra half line of an interlaced field
  is not produced yet.
- **Screen wrap-around.** MOS 1.20 writes latch B5 B4 = 1 0 for modes 0-2, 0 0
  for mode 3, 1 1 for modes 4-5 and 0 1 for mode 6, and MAME's address logic
  wraps each to the right screen start. The table in the online copy of the
  *Advanced User Guide* (23.2) has the values for modes 0-2 and 4-5 swapped.
- **Sound.** The SN76489A is the variant in MAME's BBC driver, clocked at 4 MHz
  and dividing by 16, so its counters step at 250 kHz: every 8 machine ticks.
  A tone flips every N counts (250 kHz / 2N; N = 0 acts as 1024). Noise is a
  16-bit shift register with taps 2 and 3 for white noise, stepped every 32, 64
  or 128 counts or at half tone 2's rate, and reset when its register is written.
  Attenuation is 2 dB a step and 15 is off. The chip takes a byte as latch B0
  goes low. At power-on it plays all channels at full volume until MOS silences
  it. This follows MAME's `sn76496.cpp`. For the host, the output is averaged
  over each sample and passed through a DC-blocking filter, like the BBC's
  output capacitor.
- **Cassette.** The tape is modelled as cells of 1/1200 s, each one cycle of
  1200 Hz (a 0) or two of 2400 Hz (a 1), or silence: 1664 machine ticks, from
  the serial ULA's 16 MHz / 13 / 1024. While the motor relay (serial ULA bit 7)
  is on, each cell plays to the ACIA, which gets the bit and 16 receive clocks,
  as in MAME's `acorn_serproc.cpp`. So the ACIA at divide by 16 reads 1200 baud,
  and at 64, 300 baud. More than 100 ones in a row raise DCD, which MOS uses to
  find the leader tone. While the ACIA holds RTS low, the cells record its
  transmit data instead. MOS 1.20 sets the serial ULA to `&85` and the ACIA to
  `&15` (divide by 16, 8N1) to save. The ACIA follows MAME's `6850acia.cpp`,
  with two changes found by saving with MOS: a byte written to an idle
  transmitter starts at the next bit boundary, not the next clock, because MOS's
  cassette interrupt routine (`&F588`) relies on that gap, and waiting bytes go
  back to back without an extra clock, which would otherwise drift against the
  tape cells.
- **Disc.** The Acorn disc interface puts the 8271 at `&FE80` (status and
  command at offset 0, result and parameter at 1, reset at 2, data at 4, as in
  MAME's `bbc/fdc/acorn.cpp`), DNFS in ROM 14, and the 8271's INT on the
  6502's NMI. DFS runs the 8271 in non-DMA mode, so INT also rises for each data
  byte, and DFS's NMI handler at `&0D00` moves it. Commands, results and special
  registers follow MAME's `i8271.cpp`, but the disc is modelled sector by sector
  rather than as flux. It turns at 300 rpm (400,000 ticks), a byte passes the
  head every 64 µs (128 ticks), a sector is found where it lies on its track, a
  step takes 2 ms per unit of the step rate, and a missing sector is reported at
  the second index hole. A byte the CPU doesn't take within 64 µs ends the
  command with a late-DMA error (`&0A`). The head unloads, stopping the motors,
  after the number of idle turns DFS specifies (12). Format Track takes the ID
  fields from the CPU, so discs formatted by FORM40 and FORM80 have the IDs and
  gaps those programs ask for. Three differences from the hardware: on the real
  board both READY inputs follow the head-load line, but here an empty drive is
  never ready, so DFS waits for ESCAPE instead of searching forever;
  deleted-data marks, CRC errors and the Scan commands aren't modelled; and the
  TRK0 and WR PROT bits of Read Drive Status (bits 1 and 3) are from memory of
  the datasheet, not checked, because DFS only reads the ready bit.

### Video

`Video.kt` builds a 768 by 576 RGB picture the way a PAL monitor would: one
character at a time as the 6845 produces it, so palette and register changes in
the middle of a frame appear where they happen. The rendering follows MAME's
`bbc_v.cpp` and `saa5050.cpp`.

- **Geometry.** Horizontally each pixel is 1/16 µs, so 2 MHz characters are 8
  pixels and 1 MHz characters 16. The picture starts 10 µs after horizontal sync
  and 22 lines after vertical sync. In every mode the MOS's settings put the
  display 32 lines after vertical sync and 13-15 µs after horizontal sync, so
  all modes land in about the same place. Interlaced fields are woven together;
  a non-interlaced picture has each line drawn twice. The desktop shows a
  704 by 528 part of it: the 640 by 512 display of modes 0-6 at (80, 20) with a
  border of 32 pixels at the sides and 8 at the top and bottom. MODE 7's
  display is 3 pixels narrower and lands at (83, 22).
- **Modes 0-6.** Each byte is shifted out at the video ULA's pixel rate (2, 4, 8
  or 16 MHz). The logical colour is bits 7, 5, 3 and 1, and 1s are shifted in, so
  the same logic serves 2, 4 and 16 colours. The palette maps it to a physical
  colour, stored inverted, with bit 3 for flashing. Raster lines 8-9 of a
  character row are blank, giving the gaps in modes 3 and 6.
- **MODE 7.** With MA13 set, the byte at `&7C00` onwards goes to the SAA5050.
  Its 12 dots per 1 µs character are stretched to 16 pixels. It implements
  coloured text and graphics, contiguous and separated graphics, hold graphics,
  double height, flash, conceal, and new and black backgrounds. Each displayed
  line starts fresh with white text on black. The field (the 6845's RA0) chooses
  which half of each rounded dot row is drawn. The board's latch holds each byte
  for one character, and the SAA5050 outputs each character one character after
  taking it in. So the picture comes 2 µs after the 6845's timing, which lines
  MODE 7 up with the other modes. MOS sets the 6845's skew to match: display
  enable 1 character (the latch), cursor 2 (the whole path).
- **Cursor.** The 6845's cursor inverts the colours of 1, 2 or 4 characters, as
  the video ULA's control register sets, from where the skewed cursor signal
  arrives.
- **Stopped partway.** `drawScreenInto` draws the whole screen from memory for the
  debugger, by running two fields on a copy of the 6845 and the SAA5050. The
  machine itself doesn't change.
- **Not yet emulated:** the extra half line of an interlaced field; teletext
  boxing, which the BBC doesn't use.

### Teletext font

The SAA5050's character shapes come from Ben Harris's
[Bedstead](https://bjh21.me.uk/bedstead/). `TeletextFont.kt` was generated
from `bedstead.c` in Bedstead 3.261, whose SHA-256 is in its header. It holds
the 5×9 bitmaps for codes `&20-&7F` of the English
SAA5050. Character rounding is done in `Saa5050.kt`.

Bedstead has no table of the English character set, so it was built from
Bedstead's US ASCII (SAA5055) table, with the eleven glyphs it lists as "Extra
characters found in the English (SAA5050) character set" at `&23` (£), `&27`,
`&5B-&5E` (← ½ → ↑), `&60` (—) and `&7B-&7E` (¼ ‖ ¾ ÷), and `#` moved to `&5F`.
The *Advanced User Guide* confirms three of these: the MOS stores `#` as `&5F`,
`_` as `&60` and `£` as `&23` in MODE 7 screen memory (section 11, the table at
`&C4B6`). Bedstead's metrics (a 10-row cell, ascent 8, cap height 7) put the 9
glyph rows below one blank row.

Bedstead's code and new glyphs are dedicated to the public domain (CC0). The
original SAA5050 designs are covered by its authors' reading of CDPA 1988 s.55,
which Debian considers too narrow to make the package free. `TeletextFont.kt` is
marked `CC0-1.0 AND LicenseRef-CDPA-s55`; see
[`LICENSES/LicenseRef-CDPA-s55.txt`](LICENSES/LicenseRef-CDPA-s55.txt).

### Verification

`commonTest` checks:

- RAM, MOS and paged ROM decoding, ROMSEL for all 256 values, and the SHEILA
  table.
- The stretched timing of every SHEILA address from both clock phases, and of
  whole instructions (`LDA`, `STA` and `INC`) to 1 MHz and 2 MHz devices.
- The 6522's timer sequences, one-shot and free-running interrupts, interrupt
  enable and flag registers, CA1 and CA2 edges and handshake clearing, and port
  reads and writes.
- The latch, keyboard polling, scanning and links, sound chip registers, CRTC
  register masks and read-back, vertical sync length, and MODE 7's 50 Hz field.
- Screen addresses for MODE 7, MODE 0 and the wrap-around of every screen size.
- The ACIA's status and transmit interrupt, receiving a framed byte, the DCD
  interrupt and how reading clears it, back-to-back transmission, and an idle
  transmitter starting at a bit boundary.
- Tapes: every UEF chunk type read, 300 baud, playing past the end, recording
  over and past the end, and writing a UEF image that reads back the same.
- The sound chip: tone pitch, period 0, the attenuation steps, periodic and
  white noise, and resampled output with no DC offset.
- Discs: the SSD and DSD layouts, padding a short image to its catalogue size,
  writing an image back unchanged, and blank discs. The 8271 through its
  registers: drive status, seek timing, reading sectors within a turn, the
  late-DMA error, sector not found at the second index hole, an empty drive,
  writing and write protection, formatting a track and reading its IDs, side
  select, and unloading the head after the idle count.

`jvmTest` uses the real ROMs. It runs MOS 1.20 from its reset vector to its first
I/O access, and checks that it reads the system VIA's interrupt enable register
with a stretched cycle and gets `&80`. The tests also check that vertical sync
runs at 50 Hz, and that BREAK is a warm start. On BREAK the MOS prints "BBC Computer" without the memory size, because the size
and its beep come from separate strings that it prints only at power-on. Fitting
start-up links 6-8 boots in MODE 0. BASIC is found in ROM 15 and its three
aliases, and the I/O pages hide the MOS bytes beneath them. MOS silences the
sound chip at reset, and VDU 7 sounds a tone that stops again.

The cassette tests `SAVE` a BASIC program to a blank tape: MOS starts the motor
and asks for RECORD, then writes about 11 s of tape. The tape goes through a UEF
image and back, then `LOAD` on a fresh machine reads it at 1200 baud and `LIST`
shows the program. A tape with one cell flipped near the end of the block gives
`Data?`. `TapeLoadTest` loads INTRO from both Welcome cassettes in `tapes/` and
compares RAM with the file on the tape. On the desktop, Fast Loading loads the same tape at more than 3 times
real time.

The disc tests run DFS 1.20 from `dnfs.rom`. It boots with `Acorn DFS` and
PAGE at `&1900`; `*CAT` lists the Welcome disc, and SHIFT+BREAK boots it to its
welcome message. A program saved to a blank disc goes through an SSD image and
back, then loads and lists on a fresh machine, with `*INFO` showing its
addresses and length; a save to `:2` lands on the second side. Acorn's FORM40,
from the Welcome disc, formats an unformatted disc in drive 1, and VERIFY reads
it all back. A write-protected disc gives `Disk read only`, and `*CAT` of an
empty drive waits until ESCAPE. On the desktop, a disc inserted from a file is
saved back to it when the drive stops after a `SAVE`.

The typing tests press keys in the matrix as the typist does. They type
`10 REM` followed by every character the BBC can type and read the line back
from BASIC's program memory, check that the typist turns SHIFT LOCK and CAPS
LOCK off when it needs to, that CTRL+BREAK is a cold start that clears the
program, and that f0 types its `*KEY` definition. The table in `KeyboardText`
came from pressing every key, with and without SHIFT, on the real ROM; it agrees
with MAME.

The video tests draw through the real MOS VDU drivers: a small routine in RAM
sends bytes through OSWRCH, which is quicker than typing. They check
pixels, and write PNGs to `bbc/build/test-frames/`:

- the boot screen, white text on black, with row 0 blank;
- MODE 7 graphics colour bars in all seven colours, and double-height text;
- the MODE 7 cursor on the cell after the prompt, one character wide;
- MODE 2 bars in its eight colours;
- MODE 0 text, and MODE 6's 8 lit and 2 blank lines per row;
- on the B, B+64 and Master, that the screen drawn from memory for the debugger
  is the same as the field in every mode, scrolled and in shadow RAM.

The save state tests restore every model, just switched on and after saving a
program to disc partway through the save, and a Model B recording a tape, and
check that each runs on in step with the original: after running both, every
chip, all the RAM and the picture match. A Model B saved with its 8271 in the
middle of a command carries on, DFS tries the command again, and the program
loads. A Master keeps its CMOS RAM. A state won't go into another model, or a
Model B without its disc interface, and damaged or foreign files are refused. On
the desktop, the state to resume from leaves a disc in its file and reads it
back from there, a missing disc file leaves its drive empty, and the options
that set up the machine start afresh.

`commonTest` also checks the SAA5050: the letter A with character rounding,
solid and separated mosaics, when colour changes take effect, and held graphics.

## Debugger module

`debugger/src/jvmMain/kotlin/beebslop/debugger` is Elkslop's Swing debugger for
any 6502 machine, the same apart from its package and the 65C12. It depends on `cpu` and
nothing else.

- `DebugSession.kt`: the machine's half, used only on the emulation thread. It
  owns the `cpu` module's `Debugger`, says in words why the machine stopped, and
  copies the registers and all 64 KiB into a `DebugSnapshot` whenever the machine
  stops or a breakpoint changes, and ten times a second while it runs with a
  window watching. The machine loop calls `shouldStop`/`stepped` around each
  step, and `pausedChanged`/`tick` once per frame.
- `DebugTarget.kt`: what the window asks of the machine. `DebugSession.target`
  makes one from the machine's command queue, so requests from the window's
  thread run on the machine's thread.
- `DebugSnapshot.kt`: the machine as the window shows it.
- `DebuggerWindow.kt`: the window. It draws only from snapshots and sends
  requests through its `DebugTarget`. The machine passes in a title, names for
  addresses (`BbcLabels`), and a hook for the frame (Beebslop sets its icon there).
  An editor's server (`dap`) can watch the same machine at the same time.

The `Emulator` in `host` runs frames through `Emulator.runFrame`, which asks the
session before each step. When it stops partway through a frame, the next run
finishes that frame instead of starting a new one, so typing and keys aren't
repeated. Its tests drive a session with a bare `Cpu6502` on RAM and a fake
command queue; the `host` tests stop a headless run in the OS's IRQ handler.

## DAP module

`dap/src/jvmMain/kotlin/beebslop/dap` is a Debug Adapter Protocol server for any
machine with a `DebugTarget`, ported from Elkslop. It depends on `debugger` and nothing else.

- `DapServer.kt`: listens on 127.0.0.1, for one editor at a time. It refuses
  anything but the protocol's own headers, so a web page can't send it requests.
- `DapSession.kt`: answers the editor's requests and turns snapshots into its
  events, on a thread of its own.
- `DapHost.kt`: what the emulator provides: building and running a source, and
  its line table. Beebslop's is `EditorHost.kt` in `host`.
- `Json.kt`: a small JSON reader and writer.

`host` tests play an editor's part over a socket, debugging `greeting.asm` on
the Model B's and the Master's real ROMs.

## Devkit module

`devkit/src/commonMain/kotlin/beebslop/devkit` builds programs for the BBC Micro
on the host. It is Elkslop's devkit, ported: the code is the same apart from the
package and the few things that differ between the machines (PAGE, and the
names in messages). It depends on `cpu`, for the opcode table, and nothing else.

- `BasicTokeniser.kt`, `BasicKeywords.kt`: turn BASIC source into the
  tokenised program BASIC II keeps at PAGE (&1900 on a Model B with the disc
  interface). The tokeniser follows BASIC II's own, rule for rule: which words
  become tokens (`PRINTX` is `PRINT X`, `TOP` is `TO P`, `COUNTER` stays a
  name), the pseudo-variables' second tokens at the start of a statement
  (`TIME=0`), and line numbers after `GOTO` and friends encoded behind &8D.
  Lines without numbers are numbered in tens.
- `Assembler.kt`, `Expression.kt`: a two-pass 6502 assembler in the syntax of
  BASIC's `[ ... ]`: `.label`, `&` hex, `P%`, `EQUB`/`EQUW`/`EQUD`/`EQUS`, `\`
  and `;` comments, and BASIC expressions with `DIV`, `MOD`, `AND`, `ASC`,
  `CHR$` and the rest. It looks up opcodes in the `cpu` module's `Opcodes`,
  the same table the CPU and the disassembler use. An `Assembly` also has the
  source line of each instruction, for debuggers.
- `CassetteFile.kt`, `UefWriter.kt`: files in the cassette filing system's
  format (256-byte blocks with CRCs, load and exec addresses), written as UEF.
- `Devkit.kt` (JVM): builds `.bas` and `.asm` files, and the `devkit` command
  line behind `:devkit:buildPrograms`.

In `host`, `Cassette.kt` builds a source onto a tape for Insert Tape,
`--tape` and `--run`, and knows what to type to run it.

The tests check the keyword table against the one in the BASIC ROM, every
documented opcode against the disassembler, and the CRC against Acorn's own
cassettes. Against the real ROMs in `host`, they type a program into BASIC
and compare what it stores with the tokeniser's output byte for byte, and load
and run BASIC and machine code from the devkit's tapes, with the disc interface
fitted.

## Host module

`host` runs a machine for a front end, and uses no Swing or AWT, so another front
end can be built on it. It contains no emulation logic. What needs no Java is in
`host/src/commonMain/kotlin/beebslop/host`, the rest in
`host/src/jvmMain/kotlin/beebslop/host`, using only the JDK.

- `Emulator.kt`: runs the machine on its own thread, one field at a time. Other
  threads send it commands through a queue and read finished pictures. With
  sound, the blocking audio device paces it; without, it sleeps to match
  emulated time to wall time. With Fast Loading on, it runs flat out while the
  cassette motor runs. If the CPU executes a JAM opcode, the machine stops on an
  error, or a command sent to it fails, it pauses and tells its `Listener`, the
  front end. It also saves discs and the Master's CMOS RAM back to their files,
  and takes and restores save states.
- `AudioOutput.kt`, `SoundFade.kt`: 48 kHz sound from the SN76489's resampled
  output, faded in and out when the machine pauses, so it doesn't click.
- `NaturalKeyboard.kt`, `NaturalStroke.kt`: the Natural layout's modifier
  overrides and event queue, and which BBC key and modifiers type a character
  (from `KeyboardText` in `bbc`).
- `DiscFile.kt`, `TapeFile.kt`: reads and writes SSD and DSD disc images, and UEF
  tape images, gzipped or plain. `Cassette.kt` builds a BASIC or assembler source
  onto a tape with the `devkit`, for Insert Tape, `--tape` and `--run`, and knows
  what to type to run it.
- `StateFile.kt`: reads and writes save states (gzipped `BbcSnapshot`s), and
  knows where the state to resume from is kept.
- `MediaFiles.kt`: where to look for tapes, discs and save states, and which
  files are inside the packaged app.
- `Options.kt`, `Roms.kt`, `Headless.kt`: the command line, ROM loading, and the
  run without a window behind `--screenshot` and `--disassemble`.
- `EditorHost.kt`: debugs assembler sources from an editor, for `--debug-port`.

`host` tests check that tape and disc images read and write back, that
`--disassemble` and `--break` parse and run, that `--model` and the options
parse, that programs built from source load and run, that an editor can debug
`greeting.asm` over a socket, that the Natural layout types symbols whose SHIFT
differs between the keyboards, that a failing command pauses the machine, and
that save states write and read back and which options start afresh.

## Desktop front end

`desktop/src/jvmMain/kotlin/beebslop/desktop` is the Swing window around `host`.

- `EmulatorWindow.kt`, `Main.kt`: menus and dialogs, start-up, PNG screenshots,
  and the host's own Swing look and feel. The Debug menu opens the `debugger`
  module's window on `Emulator.debugTarget`, with `BbcLabels` (in `bbc`) naming
  the OS entry points, vectors and SHEILA registers.
- `ScreenPanel.kt`: draws the picture, cropped to 704 x 528, letterboxed, with
  nearest-neighbour scaling.
- `KeyMapping.kt`: the host's keys to the BBC's, for both keyboard layouts.
- `AppIcon.kt`: the owl used as the window and Dock icon, drawn in code.
  `IconExport.kt` writes it out for `jpackage`.

`desktop` tests check the key mappings and that the icon renders.

## License

Beebslop is licensed under the [BSD 3-Clause License](LICENSE). Third-party files
keep their own licenses: see [`NOTICE`](NOTICE), [`REUSE.toml`](REUSE.toml) and
[`LICENSES/`](LICENSES/).

## Acknowledgements

See [`ACKNOWLEDGEMENTS.md`](ACKNOWLEDGEMENTS.md).

## ROMs

`roms/` holds the two ROMs the Model B needs, and the disc filing system;
`roms/bplus/` and `roms/master/` hold the B+ and Master's. The
`host` build puts them in its jar, and so in the desktop jar and app. They are copyright Acorn Computers Ltd and are included without a licence; see
[`LICENSES/LicenseRef-Acorn-ROM.txt`](LICENSES/LicenseRef-Acorn-ROM.txt).

| File | Contents | SHA-1 | Matches |
|---|---|---|---|
| `roms/os.rom` | MOS 1.20, 16 KiB | `0d9bcaf6a393c9ce2359ed700ddb53c232c2c45d` | MAME `os12.rom` (CRC `3c14fc70`) |
| `roms/basic.rom` | BBC BASIC II, 16 KiB | `4a7393f3a45ea309f744441c16723e2ef447a281` | MAME `basic2.rom` (CRC `79434781`) |
| `roms/dnfs.rom` | DNFS: DFS 1.20 and NFS 3.60, 16 KiB | `7e3c536baeae84d6498a14e8405319e01ee78232` | MAME `dnfs120.rom` (CRC `8ccd2157`) |

The first two were taken from [b2](https://github.com/tom-seddon/b2)'s
`etc/roms/` (`OS12.ROM`, `BASIC2.ROM`). `dnfs.rom` is
[BeebEm](https://github.com/stardot/beebem-windows)'s
`UserData/BeebFile/BBC/DNFS.rom`; b2 has no DFS for the 8271. DNFS is the ROM
most disc-equipped Model Bs had. Its NFS half finds no Econet hardware, and
stays quiet. The BASIC image is byte-identical to Elkslop's,
because the Electron runs the same BASIC II.

| File | Contents | SHA-1 |
|---|---|---|
| `roms/bplus/os.rom` | MOS 2.00 | `1a663b9d1022aeea65f07d3d1d6e0a4ad81c0330` |
| `roms/bplus/dfs.rom` | Acorn 1770 DFS 2.26 | `cf2ebc422a8d24ec6f1a0320520c38a0e704109a` |
| `roms/master/mos.rom` | MOS 3.20 | `04d5876999f93fc61a18f172b1fbb3b75db733ac` |
| `roms/master/dfs.rom` | DFS 2.24 | `cff80460954b3b9f75c83bd6a301c45d24d118a6` |
| `roms/master/adfs.rom` | ADFS 1.50 | `7557e99be10d81c0395df2dc6c2f8e2f95896c29` |
| `roms/master/basic4.rom` | BASIC IV | `c45fd3c0abdcd32b78d2288addd2a777b19e9a1d` |
| `roms/master/edit.rom` | Edit | `96d209441f4cabacf3d4e8e9da68cce918ea923e` |
| `roms/master/view.rom` | View 3.0 | `14820174e8ea802f1ae95186285a4592fd519699` |
| `roms/master/viewsht.rom` | ViewSheet | `b7e85a55f517959912422b02248a03a4d32f6998` |
| `roms/master/terminal.rom` | Terminal | `d990f41a3a0605127083a3cf7a3a676dd30423ef` |

All are 16 KiB, from b2's `etc/roms/`: `B+MOS.rom`, `acorn/DFS-2.26.rom`, and
the `M128/3.20` set.
