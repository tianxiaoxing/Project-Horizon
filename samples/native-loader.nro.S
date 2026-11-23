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
    .long 0x1000, 0

.org 0x80
entry:
    adr x4, rela_slot
    ldr x6, [x4]
    adr x7, message
    eor x5, x6, x7
    cbnz x5, failure
    adr x4, relr_slot
    ldr x5, [x4]
    eor x5, x5, x7
    cbnz x5, failure
    ldr x5, [x4, #8]
    eor x5, x5, x7
    cbnz x5, failure

    adr x4, end
    ldr x5, [x4]
    cbnz x5, failure

    movz x2, #0x8001
    movk x2, #0xffff, lsl #16
    movz x1, #4
    svc #0x29
    cbnz w0, failure
    add x4, x1, #0

    movz x1, #0x20, lsl #16
    svc #1
    cbnz w0, failure
    eor x5, x4, x1
    cbnz x5, failure
    ldr x5, [x4]
    cbnz x5, failure
    str x6, [x4]
    ldr x5, [x4]
    eor x5, x5, x6
    cbnz x5, failure

    movz x1, #0
    svc #1
    cbnz w0, failure
    movz x1, #0x20, lsl #16
    svc #1
    cbnz w0, failure
    ldr x5, [x4]
    cbnz x5, failure

    add x0, x6, #0
    movz x1, #25
    svc #0x27
    movz x0, #42
    svc #7
failure:
    movz x0, #1
    svc #7

.org 0x1000
rodata:
mod0:
    .ascii "MOD0"
    .long dynamic - mod0
    .long end - mod0, end + 0x1000 - mod0
    .long 0, 0, 0
.p2align 3
rela:
    .quad rela_slot - image, 1027, message - image
relr:
    .quad relr_slot - image, 3 // The next contiguous slot is relocated via its bitmap.
message:
    .ascii "NRO loader and heap ready"
message_end:
.if message_end - message != 25
    .error "loader message length changed"
.endif

.org 0x2000
data:
rela_slot:
    .quad 0
relr_slot:
    .quad message - image, message - image
dynamic:
    .quad 7, rela - image
    .quad 8, 24
    .quad 9, 24
    .quad 35, 16
    .quad 36, relr - image
    .quad 37, 8
    .quad 0, 0
.org 0x3000
end:
