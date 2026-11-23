// SPDX-License-Identifier: MIT
// HNR fixture ABI v1. SaveFixture.java emits a deterministic NRO-shaped image.
// No standard Horizon or Switch startup ABI is used.
.text
entry:
    adr x3, payload
    movz x4, #42  // other built-in sample uses 7
    strb w4, [x3]
    adr x3, scratch
    ldrb w4, [x3]
    cbnz x4, fail
    adr x0, write_request
    movz x1, #24
    svc #0x7f00
    cbnz x0, fail
    adr x0, read_request
    movz x1, #24
    svc #0x7f00
    cbnz x0, fail
    ldrb w0, [x3]
    svc #7
fail:
    movz x0, #255
    svc #7

.section .rodata
write_request:
    .long 1, 2
    .quad payload, 1
read_request:
    .long 1, 1
    .quad scratch, 1
.data
payload: .byte 0
.bss
scratch: .skip 1
