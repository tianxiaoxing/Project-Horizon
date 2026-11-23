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
    sub sp, sp, #16
    str x30, [sp]
    add x1, x1, #1
    cbnz x1, fail

    ldr w5, [x0]
    sub x5, x5, #1
    cbnz x5, fail
    ldr w5, [x0, #24]
    sub x5, x5, #10
    cbnz x5, fail

    ldr x5, [x0, #8]
    movz x6, #0x8000
    movk x6, #0xffff, lsl #16
    eor x5, x5, x6
    cbnz x5, fail
    str x0, [sp, #8]
    bl check_handles
    sub x0, x0, #1 // The two specified pseudo handles differ only in bit zero.
    cbnz x0, fail
    ldr x4, [sp, #8]

    ldr w5, [x4, #48]
    sub x5, x5, #5
    cbnz x5, fail
    ldr x1, [x4, #64]
    adr x6, expected_arg
    ldr x5, [x1]
    ldr x7, [x6]
    eor x5, x5, x7
    cbnz x5, fail
    ldr x5, [x1, #8]
    ldr x7, [x6, #8]
    eor x5, x5, x7
    cbnz x5, fail
    ldrb w5, [x1, #16]
    cbnz w5, fail

    ldr w5, [x4, #72]
    sub x5, x5, #6
    cbnz x5, fail
    ldr x5, [x4, #80]
    ubfx x6, x5, #39, #1 // OutputDebugString is supported.
    cbz x6, fail
    ubfx x6, x5, #32, #1 // SendSyncRequestLight is unsupported.
    cbnz x6, fail

    ldr w5, [x4, #96]
    sub x5, x5, #7
    cbnz x5, fail
    ldr x5, [x4, #104]
    add x5, x5, #2
    cbnz x5, fail

    ldr w5, [x4, #120]
    cbnz w5, fail
    ldr x0, [x4, #128]
    ldr x1, [x4, #136]
    sub x1, x1, #1
    svc #0x27
    cbnz w0, fail
    movz x0, #42
    b finish

fail:
    movz x0, #1
finish:
    ldr x6, [sp]
    add sp, sp, #16
    br x6

.p2align 2
check_handles:
    .incbin "native-boot-check.bin"
mod0:
    .ascii "MOD0"
    .long dynamic - mod0
    .long end - mod0, end - mod0
    .long 0, 0, 0

.org 0x1000
rodata:
expected_arg:
    .asciz "hnr:/program.nro"
.org 0x2000
data:
dynamic:
    .quad 0, 0
.org 0x3000
end:
