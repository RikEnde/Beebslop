\ SPDX-FileCopyrightText: 2026 The Beebslop contributors
\ SPDX-License-Identifier: BSD-3-Clause

\ The Mandelbrot set in MODE 2's colours, in 16-bit fixed point (4.12).
\ Real -2.1 to 0.7, imaginary -1.2 to 1.2, 32 iterations; the top half is
\ calculated and mirrored to the bottom. Pixels are written straight into
\ screen memory, two to a byte, instead of through the OS's PLOT.

oswrch  = &FFEE

\ Zero page, in the area kept for user programs (&70-&8F).
cr      = &70                   \ c, the point being tested
ci      = &72
zr      = &74                   \ z
zi      = &76
zr2     = &78                   \ zr squared
zi2     = &7A                   \ zi squared
ar      = &7C                   \ |zr|
ai      = &7E                   \ |zi|
m1      = &80                   \ multiplier inputs
m2      = &82
p       = &84                   \ 32-bit product
n       = &88                   \ iterations so far
rowtop  = &89                   \ screen address of the row, top half
rowbot  = &8B                   \ and of its mirror, bottom half
pend    = &8D                   \ left pixel, waiting for the right one
xc      = &8E                   \ column counter
yc      = &8F                   \ row counter

P% = &2000

.start      LDA #22             \ MODE 2
            JSR oswrch
            LDA #2
            JSR oswrch
            LDX #0
.hide       LDA cursor,X        \ Hide the cursor
            JSR oswrch
            INX
            CPX #10
            BNE hide
            LDA #&ED            \ ci = 1.183 (4845)
            STA ci
            LDA #&12
            STA ci+1
            LDA #&00            \ Line 0 is at &3000
            STA rowtop
            LDA #&30
            STA rowtop+1
            LDA #&87            \ Line 255 is at &3000 + 31*640 + 7
            STA rowbot
            LDA #&7D
            STA rowbot+1
            LDA #0
            STA yc

.row        LDA rowtop          \ Point the stores at this row
            STA sttop+1
            LDA rowtop+1
            STA sttop+2
            LDA rowbot
            STA stbot+1
            LDA rowbot+1
            STA stbot+2
            LDA #&66            \ cr = -2.1 (-8602)
            STA cr
            LDA #&DE
            STA cr+1
            LDA #0
            STA xc

.pixel      LDA #0              \ z = 0
            STA zr
            STA zr+1
            STA zi
            STA zi+1
            STA n

\ ar = |zr|, ai = |zi|; escape if either is 2 or more.
.iter       LDA zr+1
            BPL zrpos
            SEC
            LDA #0
            SBC zr
            STA ar
            LDA #0
            SBC zr+1
            JMP zrabs
.zrpos      LDA zr
            STA ar
            LDA zr+1
.zrabs      STA ar+1
            CMP #&20
            BCC ziabs
            JMP escape
.ziabs      LDA zi+1
            BPL zipos
            SEC
            LDA #0
            SBC zi
            STA ai
            LDA #0
            SBC zi+1
            JMP zidone
.zipos      LDA zi
            STA ai
            LDA zi+1
.zidone     STA ai+1
            CMP #&20
            BCC squares
            JMP escape

.squares    LDA ar              \ zr2 = ar * ar
            STA m1
            STA m2
            LDA ar+1
            STA m1+1
            STA m2+1
            JSR mul
            LDX #4
            JSR shr
            LDA p+1
            STA zr2
            LDA p+2
            STA zr2+1
            LDA ai              \ zi2 = ai * ai
            STA m1
            STA m2
            LDA ai+1
            STA m1+1
            STA m2+1
            JSR mul
            LDX #4
            JSR shr
            LDA p+1
            STA zi2
            LDA p+2
            STA zi2+1
            CLC                 \ Escape if zr2 + zi2 >= 4
            LDA zr2
            ADC zi2
            LDA zr2+1
            ADC zi2+1
            CMP #&40
            BCC step
            JMP escape

.step       LDA ar              \ p = 2 * ar * ai
            STA m1
            LDA ar+1
            STA m1+1
            LDA ai
            STA m2
            LDA ai+1
            STA m2+1
            JSR mul
            LDX #3
            JSR shr
            LDA zr+1            \ With the sign of zr * zi
            EOR zi+1
            BPL positive
            SEC
            LDA #0
            SBC p+1
            STA p+1
            LDA #0
            SBC p+2
            STA p+2
.positive   CLC                 \ zi = p + ci
            LDA p+1
            ADC ci
            STA zi
            LDA p+2
            ADC ci+1
            STA zi+1
            SEC                 \ zr = zr2 - zi2 + cr
            LDA zr2
            SBC zi2
            STA zr
            LDA zr2+1
            SBC zi2+1
            STA zr+1
            CLC
            LDA zr
            ADC cr
            STA zr
            LDA zr+1
            ADC cr+1
            STA zr+1
            INC n
            LDA n
            CMP #32
            BEQ inside
            JMP iter

.inside     LDA #0              \ Black
            BEQ plot
.escape     LDA n               \ Colour 1 + n MOD 7
.mod7       CMP #7
            BCC colour
            SBC #7
            JMP mod7
.colour     ADC #1

.plot       TAX                 \ The colour's bits for a left pixel
            LDA xc
            LSR A
            BCS right
            LDA left,X          \ Even column: keep it for the next
            STA pend
            JMP advance
.right      LDA left,X          \ Odd column: a right pixel, with the left
            LSR A
            ORA pend
.sttop      STA &3000           \ Addresses set for each row and byte
.stbot      STA &3000
            CLC                 \ Next byte along: 8 bytes on
            LDA sttop+1
            ADC #8
            STA sttop+1
            BCC sttopok
            INC sttop+2
.sttopok    CLC
            LDA stbot+1
            ADC #8
            STA stbot+1
            BCC advance
            INC stbot+2

.advance    CLC                 \ cr += 0.0176
            LDA cr
            ADC #72
            STA cr
            BCC nextx
            INC cr+1
.nextx      INC xc
            LDA xc
            CMP #160
            BEQ nextrow
            JMP pixel

.nextrow    SEC                 \ ci -= 0.0093
            LDA ci
            SBC #38
            STA ci
            BCS nexty
            DEC ci+1
\ Next line: one byte on within a character row, or 633 on (640 - 7)
\ from its last line to the next row's first. The mirror goes back.
.nexty      LDX #1
            LDY #0
            LDA yc
            AND #7
            CMP #7
            BNE lines
            LDX #&79            \ 633 = &279
            LDY #2
.lines      STX p
            STY p+1
            CLC
            LDA rowtop
            ADC p
            STA rowtop
            LDA rowtop+1
            ADC p+1
            STA rowtop+1
            SEC
            LDA rowbot
            SBC p
            STA rowbot
            LDA rowbot+1
            SBC p+1
            STA rowbot+1
            INC yc
            LDA yc
            CMP #128
            BEQ done
            JMP row
.done       RTS

\ p = m1 * m2, unsigned 16 x 16 bits. Shifts m2 out.
.mul        LDA #0
            STA p+2
            STA p+3
            LDY #16
.mulbit     LSR m2+1
            ROR m2
            BCC mulshift
            CLC
            LDA p+2
            ADC m1
            STA p+2
            LDA p+3
            ADC m1+1
            STA p+3
.mulshift   ROR p+3
            ROR p+2
            ROR p+1
            ROR p
            DEY
            BNE mulbit
            RTS

\ Shift p+1..p+3 right X times, leaving the fixed-point result in p+1, p+2.
.shr        LSR p+3
            ROR p+2
            ROR p+1
            DEX
            BNE shr
            RTS

.cursor     EQUB 23, 1, 0, 0, 0, 0, 0, 0, 0, 0     \ VDU 23,1,0;0;0;0;

\ MODE 2 keeps two pixels in a byte: the left one's colour bits 3, 2, 1, 0
\ in bits 7, 5, 3, 1, the right one's in bits 6, 4, 2, 0. Colours 0 to 7,
\ as a left pixel; shifted right one bit, as a right pixel.
.left       EQUB &00, &02, &08, &0A, &20, &22, &28, &2A
