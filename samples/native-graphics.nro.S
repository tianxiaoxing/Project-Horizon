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
    svc #0x7f03 // Input snapshot.
    movz x1, #2
    eor x1, x0, x1
    cbz x1, shifted_frame
    adr x0, frame_left
    b draw
shifted_frame:
    adr x0, frame_right
draw:
    movz x1, #80
    svc #0x7f02 // Submit validated HNR rectangle commands.
    cbnz x0, failure
    adr x0, message
    movz x1, #22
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
frame_left:
    .long 0x52464e48, 96, 54, 3, 0xff102a38
    .long 12, 13, 72, 28, 0xff176d79
    .long 23, 19, 12, 16, 0xffffb45f
    .long 44, 25, 18, 4, 0xff75dfcb
frame_right:
    .long 0x52464e48, 96, 54, 3, 0xff102a38
    .long 12, 13, 72, 28, 0xff176d79
    .long 65, 19, 12, 16, 0xffffb45f
    .long 35, 25, 18, 4, 0xff75dfcb
message:
    .ascii "HNR graphics submitted"
message_end:
.if message_end - message != 22
    .error "graphics message length changed"
.endif
.org 0x2000
data:
dynamic:
    .quad 0, 0
.org 0x3000
end:
