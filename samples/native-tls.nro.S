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
    mrs x4, tpidrro_el0
    adr x1, sm_port
    svc #0x1f
    cbnz w0, fail
    add x3, x1, #0

    // Control command 3: query the session's pointer-buffer size.
    movz x0, #8
    movz x1, #3
    movz x2, #5
    bl prepare
    add x0, x3, #0
    svc #0x21
    cbnz w0, fail
    ldr w0, [x4, #24]
    cbnz w0, fail
    ldrh w0, [x4, #32]
    cbnz w0, fail

    // RegisterClient: special HIPC header carries a PID placeholder.
    bl clear_tls
    movz x5, #4
    str w5, [x4]
    movz x5, #10
    movk x5, #0x8000, lsl #16
    str w5, [x4, #4]
    movz x5, #1
    str w5, [x4, #8]
    movz x5, #0x4653
    movk x5, #0x4943, lsl #16
    str w5, [x4, #32]
    add x0, x3, #0
    svc #0x21
    cbnz w0, fail
    ldr w0, [x4, #24]
    cbnz w0, fail

    movz x0, #10
    movz x1, #1
    movz x2, #4
    bl prepare
    movz x5, #0x6573
    movk x5, #0x74, lsl #16
    str x5, [x4, #32]
    add x0, x3, #0
    svc #0x21
    cbnz w0, fail
    ldr w0, [x4, #24]
    cbnz w0, fail
    ldr w7, [x4, #12]
    cbz w7, fail

    movz x0, #8
    movz x1, #0
    movz x2, #4
    bl prepare
    add x0, x7, #0
    svc #0x21
    cbnz w0, fail
    ldr w0, [x4, #24]
    cbnz w0, fail
    add x0, x4, #32
    movz x1, #5
    svc #0x27

    movz x5, #2 // CMIF close request before releasing the handle.
    str w5, [x4]
    str wzr, [x4, #4]
    add x0, x7, #0
    svc #0x21
    cbnz w0, fail
    add x0, x7, #0
    svc #0x16
    cbnz w0, fail
    add x0, x3, #0
    svc #0x16
    cbnz w0, fail
    add sp, sp, #16
    movz x0, #42
    svc #7
fail:
    movz x0, #1
    svc #7

prepare:
    str x30, [sp, #8]
    bl clear_tls
    ldr x30, [sp, #8]
    str w2, [x4]
    str w0, [x4, #4]
    movz x5, #0x4653
    movk x5, #0x4943, lsl #16
    str w5, [x4, #16]
    str w1, [x4, #24]
    ret

clear_tls:
    movz x5, #8
    add x6, x4, #0
clear_word:
    str xzr, [x6]
    add x6, x6, #8
    sub x5, x5, #1
    cbnz x5, clear_word
    ret

mod0:
    .ascii "MOD0"
    .long dynamic - mod0
    .long end - mod0, end - mod0
    .long 0, 0, 0
.org 0x1000
rodata:
sm_port:
    .asciz "sm:"
.org 0x2000
data:
dynamic:
    .quad 0, 0
.org 0x3000
end:
