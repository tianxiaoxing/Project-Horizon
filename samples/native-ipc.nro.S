// SPDX-License-Identifier: MIT
// Standalone NRO performing non-domain CMIF over a page-aligned user buffer.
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
    adr x1, sm_port
    svc #0x1f
    add x3, x1, #0

    adr x0, register_client
    movz x1, #0x1000
    add x2, x3, #0
    svc #0x22

    adr x4, get_service
    add x0, x4, #0
    movz x1, #0x1000
    add x2, x3, #0
    svc #0x22
    ldr w5, [x4, #12] // One moved "set" handle.

    adr x0, get_language
    movz x1, #0x1000
    add x2, x5, #0
    svc #0x22
    adr x0, language_result
    ldr w6, [x0]
    movz x7, #0x6e65
    movk x7, #0x552d, lsl #16
    eor x6, x6, x7 // Only the real reply's first four locale bytes compare equal.
    movz x1, #5
    svc #0x27

    add x0, x5, #0
    svc #0x16
    add x0, x3, #0
    svc #0x16
    add x0, x5, #0
    svc #0x16
    // Check the Horizon InvalidHandle result (0xe401) from the second close.
    sub x0, x0, #14, lsl #12
    sub x0, x0, #0x401
    orr x0, x0, x6
    add x0, x0, #42
    svc #7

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
register_client:
    .long 4, 0x8000000a, 1
    .quad 0 // Kernel PID placeholder.
    .space 12
    .long 0x49434653, 0, 0, 0
    .quad 0 // RegisterClient reserves eight bytes for the PID input.

.org 0x3000
get_service:
    .long 4, 10
    .space 8
    .long 0x49434653, 0, 1, 0
    .ascii "set"
    .space 5

.org 0x4000
get_language:
    .long 4, 8
    .space 8
    .long 0x49434653, 0, 0, 0
language_result:
    .quad 0
dynamic:
    .quad 0, 0

.org 0x5000
end:
