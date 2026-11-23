// SPDX-License-Identifier: MIT
.section .rodata.hnr_nro,"a",@progbits
image:
    b entry
    .long mod0 - image
    .quad 0
    .ascii "NRO0"
    .long 0, end - image, 0
    .long 0, rodata - image
    .long rodata - image, data - rodata
    .long data - image, end - data
    .long 0, 0

.org 0x80
entry:
    movz x6, #8
frame_loop:
    svc #0x7f03
    movz x1, #2
    eor x1, x0, x1
    cbz x1, on_right
    adr x0, left_frame
    b present
on_right:
    adr x0, right_frame
present:
    movz x1, #60
    svc #0x7f02
    cbnz w0, failure

    adr x0, tone
    movz x1, #6408
    svc #0x7f04
    cbnz w0, failure

    movz x0, #0xc200
    movk x0, #0x0beb, lsl #16
    svc #0x0b // 200 ms per audio block.
    sub x6, x6, #1
    cbnz x6, frame_loop

    adr x0, message
    movz x1, #24
    svc #0x27
    movz x0, #42
    svc #7
failure:
    movz x0, #1
    svc #7
mod0:
    .ascii "MOD0"
    .long dynamic - mod0
    .long end - mod0, end - mod0
    .long 0, 0, 0

.org 0x1000
rodata:
left_frame:
    .long 0x52464e48, 96, 54, 2, 0xff152536
    .long 8, 17, 80, 20, 0xff254d66
    .long 22, 20, 14, 14, 0xfff3b36e
right_frame:
    .long 0x52464e48, 96, 54, 2, 0xff152536
    .long 8, 17, 80, 20, 0xff254d66
    .long 60, 20, 14, 14, 0xfff3b36e
tone:
    .long 0x55414e48, 3200
    .rept 80
    .short 0, 600, 1200, 1800, 2400, 3000, 3600, 4200, 4800, 5400
    .short 6000, 5400, 4800, 4200, 3600, 3000, 2400, 1800, 1200, 600
    .short 0, -600, -1200, -1800, -2400, -3000, -3600, -4200, -4800, -5400
    .short -6000, -5400, -4800, -4200, -3600, -3000, -2400, -1800, -1200, -600
    .endr
message:
    .ascii "HNR media stream drained"
message_end:
.if message_end - message != 24
    .error "media message length changed"
.endif
.org 0x3000
data:
dynamic:
    .quad 0, 0
.org 0x4000
end:
