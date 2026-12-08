# Independent test fixtures

These are test inputs, not production code. They are stored locally so test runs
are repeatable without a network connection. Upstream licenses are included.

## SingleStepTests / 65x02

Repository: https://github.com/SingleStepTests/65x02

Pinned commit: `2f6980a2d95757486c7bee24355c360e40e2a224`

`6502-vectors.jsonl.gz` contains entries from each of the 256 opcode files
`6502/v1/xx.json`, taken from the start of each upstream array:

- all 10,000 entries of `69.json` (ADC), `e9.json` (SBC) and `6b.json` (ARR);
- the first 1,000 entries of `0b.json`, `2b.json` (ANC), `4b.json` (ALR),
  `8b.json` (ANE), `ab.json` (LXA) and `cb.json` (SBX);
- the first 100 entries of every other file.

Ordering is ascending opcode, then upstream array order. Total: 60,700 cases.
The vectors for ANE and LXA imply the magic constant `$EE`. The JAM vectors
record the first 11 bus cycles after the opcode.

Each original JSON object is preserved semantically, serialized as compact JSON
on one line, followed by a newline, then gzip-compressed with mtime zero.
The runner interprets virtual status bits B/U as stack conventions and compares
the remaining register state, final RAM, and the complete ordered bus trace.

Fixture SHA-256:
`b03005a6db2c6b766f2b7aca4543737fb8f81e2d405369f954a1d817c58f356f`

License: MIT, Copyright (c) 2024 Thomas Harte et al. See `single-step-LICENSE.txt`.
These vectors derive from an independent implementation; they are not physical
silicon measurements and are not exhaustive across all processor inputs.

## Klaus Dormann functional test

Repository: https://github.com/Klaus2m5/6502_65C02_functional_tests

Pinned commit: `7954e2dbb49c469ea286070bf46cdd71aeb29e4b`

`6502_functional_test.bin` is the unmodified upstream
`bin_files/6502_functional_test.bin`. The associated assembly source is included
as `6502_functional_test.a65`. Start PC: $0400. Success trap: $3469.

Binary SHA-256:
`fa12bfc761e6f9057e4cc01a665a7b800ff01ae91f598af1e39a1201d01953fd`

Source SHA-256:
`f2665bd02288866c2b210b908e3f387926b4c9f0e0af5ad5513c474361ad1265`

License: GPL-3.0; see the upstream source header and `klaus-LICENSE.txt`.
The fixture and its source/license are kept together. The test runner loads the
binary into an emulated RAM image; it is not included in the production library.

## Klaus Dormann 65C02 extended opcodes test

The same repository's `65C02_extended_opcodes_test.a65c`, assembled with
`wdc_op = 0` and `rkwl_wdc_op = 0`: the 65C02 instructions without the
Rockwell bit instructions or WDC's WAI and STP, which is the 65C12's set, and
with `zero_page` at 0. `65c02_extended_opcodes_test.bin` is that build, as
Tom Seddon's b2 emulator carries it (`etc/6502_65C02_functional_tests`). The
source it was built from is included. Start PC: $0400. Success trap: $23F0.

Binary SHA-256:
`a62e46a6c75dd0e820fb9417edae57b0a73be37f2a0a3274469d605dedce0df2`

License: GPL-3.0, as above.

## Bruce Clark decimal mode test

`6502_decimal_test.a65`, from the same repository, checks ADC and SBC in
decimal mode against predictions computed in binary. `65c02_decimal_test.bin`
is it assembled for the 65C02 (`cputype = 1`), with every check on, as b2
carries it. It loads at $0200 and starts there; it ends at $024E with
`ERROR` ($0B) 0 if it passed.

Binary SHA-256:
`b19cf0b75bf22ebc3164d1529e78dbd28509997e38da1d758254420c792141a5`

License: public domain ("Written by Bruce Clark. This code is public domain.").
