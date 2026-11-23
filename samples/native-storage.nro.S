// SPDX-License-Identifier: MIT
.section .rodata.hnr_nro,"a",@progbits

.macro header type, words
    bl clear_tls
    movz x5, #4
    movk x5, #\type, lsl #16
    str w5, [x4]
    movz x5, #(\words & 0xffff)
    movk x5, #(\words >> 16), lsl #16
    str w5, [x4, #4]
.endm

.macro cmif start, command
    movz x5, #0x4653
    movk x5, #0x4943, lsl #16
    str w5, [x4, #\start]
    movz x5, #\command
    str w5, [x4, #(\start + 8)]
.endm

.macro domain type, high, start, object, cmd, args
    header \type, ((48 + \args) / 4 | \high)
    movz x5, #(16 + \args), lsl #16
    add x5, x5, #1
    str w5, [x4, #\start]
    str \object, [x4, #(\start + 4)]
    cmif (\start + 16), \cmd
.endm

.macro path label
    adr x6, \label
    str w6, [x4, #12]
    ubfx x7, x6, #36, #6
    lsl x7, x7, #6
    ubfx x6, x6, #32, #4
    lsl x6, x6, #12
    orr x7, x7, x6
    movk x7, #0x301, lsl #16
    str w7, [x4, #8]
.endm

.macro buffer label
    movz x5, #8
    str w5, [x4, #8]
    adr x6, \label
    str w6, [x4, #12]
    ubfx x7, x6, #36, #22
    lsl x7, x7, #2
    ubfx x6, x6, #32, #4
    lsl x6, x6, #28
    orr x7, x7, x6
    add x7, x7, #1 // MapAlias with the mode libnx uses for IFile.
    str w7, [x4, #16]
    str x5, [x4, #80]
.endm

.macro send handle, result
    add x0, \handle, #0
    svc #0x21
    cbnz w0, fail
    ldr w0, [x4, #\result]
.endm

.macro close handle
    add x0, \handle, #0
    svc #0x16
    cbnz w0, fail
.endm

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
    movz x12, #2
    mrs x4, tpidrro_el0
    adr x1, sm_name
    svc #0x1f
    cbnz w0, fail
    add x3, x1, #0

    header 0, 0x8000000a
    movz x5, #1
    str w5, [x4, #8]
    cmif 32, 0
    send x3, 24
    cbnz w0, fail
    header 0, 10
    cmif 16, 1
    adr x5, fs_name
    ldr x5, [x5]
    str x5, [x4, #32]
    send x3, 24
    cbnz w0, fail
    ldr w6, [x4, #12]
    cbz w6, fail
    close x3
    add x3, x6, #0

    movz x12, #3
    header 0, 8
    movz x5, #5
    str w5, [x4]
    cmif 16, 0
    send x3, 24
    cbnz w0, fail
    ldr w2, [x4, #32]
    cbz w2, fail

    domain 0, 0x80000000, 32, w2, 1, 8
    movz x5, #1
    str w5, [x4, #8]
    send x3, 40
    cbnz w0, fail
    header 0, 8
    movz x5, #5
    str w5, [x4]
    cmif 16, 2
    send x3, 24
    cbnz w0, fail
    ldr w10, [x4, #12]
    cbz w10, fail

    movz x12, #4
    domain 0, 0, 16, w2, 18, 0
    send x3, 40
    cbnz w0, fail
    ldr w8, [x4, #48]
    cbz w8, fail

    // Paths are in a private virtual volume and cannot traverse its root.
    domain 1, 0, 16, w8, 8, 4
    path bad_path
    movz x5, #1
    str w5, [x4, #48]
    send x10, 40
    movz x5, #0xea02
    movk x5, #0x2e, lsl #16
    eor x0, x0, x5
    cbnz x0, fail

    movz x12, #5
    domain 1, 0, 16, w8, 2, 0
    path directory
    send x10, 40
    cbz w0, create_file
    sub x0, x0, #0x402 // PathAlreadyExists.
    cbnz x0, fail
create_file:
    domain 1, 0, 16, w8, 0, 16
    path filename
    movz x5, #8
    str x5, [x4, #56]
    send x10, 40
    movz x11, #0
    cbz w0, open_file
    sub x0, x0, #0x402
    cbnz x0, fail
    movz x11, #1

open_file:
    movz x12, #6
    domain 1, 0, 16, w8, 7, 0
    path filename
    send x10, 40
    cbnz w0, fail
    ldr w5, [x4, #48]
    sub x5, x5, #1
    cbnz x5, fail

    domain 1, 0, 16, w8, 8, 4
    path filename
    movz x5, #3
    str w5, [x4, #48]
    send x10, 40
    cbnz w0, fail
    ldr w9, [x4, #48]
    cbz w9, fail
    cbnz x11, read_file

    movz x12, #7
    domain 0, 0, 16, w9, 3, 8
    movz x5, #1, lsl #16
    add x5, x5, #1
    str x5, [x4, #48]
    send x10, 40
    movz x5, #0x4e02 // NotEnoughFreeSpaceSdCard.
    eor x0, x0, x5
    cbnz x0, fail
    domain 0x10, 0, 32, w9, 1, 24
    buffer contents
    send x10, 40
    cbnz w0, fail

read_file:
    movz x12, #8
    domain 0, 0, 16, w9, 4, 0
    send x10, 40
    cbnz w0, fail
    ldr x5, [x4, #48]
    sub x5, x5, #8
    cbnz x5, fail
    domain 0x100, 0, 32, w9, 0, 24
    buffer readback
    send x10, 40
    cbnz w0, fail
    ldr x5, [x4, #48]
    sub x5, x5, #8
    cbnz x5, fail
    adr x5, readback
    ldr x5, [x5]
    adr x6, contents
    ldr x6, [x6]
    eor x5, x5, x6
    cbnz x5, fail
    cbnz x11, cleanup

    movz x12, #9
    domain 0, 0, 16, w8, 10, 0
    send x3, 40
    cbnz w0, fail

cleanup:
    movz x12, #10
    header 0, 8
    movz x5, #2
    str w5, [x4, #16]
    str w9, [x4, #20]
    send x10, 40
    cbnz w0, fail
    close x10
    close x3
    cbnz x11, restored
    adr x0, created_message
    movz x1, #18
    b output
restored:
    adr x0, restored_message
    movz x1, #17
output:
    svc #0x27
    movz x0, #42
    svc #7
fail:
    add x0, x12, #0
    svc #7

clear_tls:
    movz x5, #12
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
sm_name:
    .asciz "sm:"
fs_name:
    .asciz "fsp-srv"
created_message:
    .ascii "HNR save committed"
.if (. - created_message) != 18
    .error "Update the committed message length"
.endif
restored_message:
    .ascii "HNR save restored"
.if (. - restored_message) != 17
    .error "Update the restored message length"
.endif
.balign 8
contents:
    .ascii "HNRsave!"
directory:
    .asciz "/save"
    .zero 0x301 - (. - directory)
filename:
    .asciz "/save/progress.bin"
    .zero 0x301 - (. - filename)
bad_path:
    .asciz "/../escape"
    .zero 0x301 - (. - bad_path)

.org 0x2000
data:
dynamic:
    .quad 0, 0
readback:
    .quad 0
.org 0x3000
end:
