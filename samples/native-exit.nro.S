// SPDX-License-Identifier: MIT
// Standalone homebrew image. NRO bootstrap branches over the NRO0 header.
.section .rodata.hnr_nro,"a",@progbits
image:
    b entry
    .long mod0 - image
    .quad 0
    .ascii "NRO0"
    .long 0
    .long end - image
    .long 0
    .long 0, rodata - image
    .long rodata - image, data - rodata
    .long data - image, end - data
    .long 0, 0
.org 0x80
entry:
    movz x0, #19
    add x0, x0, #23
    svc #7

.p2align 2
mod0:
    .ascii "MOD0"
    .long dynamic - mod0
    .long end - mod0, end - mod0
    .long 0, 0, 0

.org 0x1000
rodata:
.org 0x2000
data:
dynamic:
    .quad 0, 0
.org 0x3000
end:
