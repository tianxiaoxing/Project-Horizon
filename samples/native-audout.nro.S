// SPDX-License-Identifier: MIT
// A bounded homebrew using ordinary SVC 0x21 and audout:u CMIF commands.
.section .rodata.hnr_nro,"a",@progbits

.macro request type, words, cmif, cmd
    bl clear_tls
    movz x5, #4
    movk x5, #\type, lsl #16
    str w5, [x4]
    movz x5, #(\words & 0xffff)
    movk x5, #(\words >> 16), lsl #16
    str w5, [x4, #4]
    movz x5, #0x4653
    movk x5, #0x4943, lsl #16
    str w5, [x4, #\cmif]
    movz x5, #\cmd
    str w5, [x4, #(\cmif + 8)]
.endm

.macro buffer at, label, length
    movz x5, #\length
    str w5, [x4, #\at]
    adr x6, \label
    str w6, [x4, #(\at + 4)]
    ubfx x7, x6, #36, #22
    lsl x7, x7, #2
    ubfx x6, x6, #32, #4
    lsl x6, x6, #28
    orr x7, x7, x6
    str w7, [x4, #(\at + 8)]
.endm

.macro send
    add x0, x3, #0
    svc #0x21
    cbnz w0, fail
    ldr w0, [x4, #24]
.endm

.macro close
    add x0, x3, #0
    svc #0x16
    cbnz w0, fail
.endm

.macro next_handle
    ldr w2, [x4, #12]
    cbz w2, fail
    close
    add x3, x2, #0
.endm

.macro append_packet
#ifdef HNR_AUDOUT_AUTO
    request 0x11, 10, 32, 7
    buffer 16, descriptor, 40
#else
    request 0x10, 10, 32, 3
    buffer 8, descriptor, 40
#endif
    adr x5, descriptor
    str x5, [x4, #48]
.endm

.macro release_request
#ifdef HNR_AUDOUT_AUTO
    request 0x100, 0xc09, 32, 8
#else
    request 0x100, 8, 32, 5
#endif
    buffer 8, released, 8
.endm

.macro release_packet
    release_request
    send
    cbnz w0, fail
    ldr w5, [x4, #32]
    adr x6, released
    ldr x6, [x6]
.endm

#ifdef HNR_AUDOUT_AUTO
.macro wait_event nanos
    str x3, [sp]
    adr x1, buffer_event
    movz x2, #1
    movz x3, #(\nanos & 0xffff)
    movk x3, #(\nanos >> 16), lsl #16
    svc #0x18
    ldr x3, [sp]
.endm
#endif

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
#ifdef HNR_AUDOUT_AUTO
    sub sp, sp, #16
#endif
    mrs x4, tpidrro_el0
    adr x1, sm_port
    svc #0x1f
    cbnz w0, fail
    add x3, x1, #0

    request 0, 0x8000000a, 32, 0
    movz x5, #1
    str w5, [x4, #8]
    send
    cbnz w0, fail

    request 0, 10, 16, 1
    adr x6, audio_name
    ldr x5, [x6]
    str x5, [x4, #32]
    send
    cbnz w0, fail
    next_handle

#ifdef HNR_AUDOUT_AUTO
    // Query the pointer capacity and use the returned zero-capacity AutoSelect layout.
    request 0, 8, 16, 3
    movz x5, #5
    str w5, [x4]
    send
    cbnz w0, fail
    ldrh w5, [x4, #32]
    cbnz w5, fail

    request 0x100, 0xc09, 32, 2
    buffer 8, name_out, 256
    send
    cbnz w0, fail
    ldr w5, [x4, #32]
    sub x5, x5, #1
    cbnz x5, fail
    adr x6, name_out
    ldr x5, [x6]
    adr x7, device
    ldr x7, [x7]
    eor x5, x5, x7
    cbnz x5, fail
    str xzr, [x6]

    request 0x111, 0x80000c0d, 64, 3
#else
    request 0x110, 0x8000000c, 48, 1
#endif
    movz x5, #3
    str w5, [x4, #8]
    movz x5, #0x8001
    movk x5, #0xffff, lsl #16
    str w5, [x4, #20]
#ifdef HNR_AUDOUT_AUTO
    buffer 32, name_in, 256
    buffer 44, name_out, 256
    movz x5, #48000
    str w5, [x4, #80]
    movz x5, #2, lsl #16
    str w5, [x4, #84]
#else
    buffer 24, name_in, 256
    buffer 36, name_out, 256
    movz x5, #48000
    str w5, [x4, #64]
    movz x5, #2, lsl #16
    str w5, [x4, #68]
#endif
    send
    cbnz w0, fail
    ldr w5, [x4, #32]
    sub x5, x5, #11, lsl #12
    sub x5, x5, #2944
    cbnz x5, fail
    ldr w5, [x4, #36]
    sub x5, x5, #2
    cbnz x5, fail
    ldr w5, [x4, #40]
    sub x5, x5, #2
    cbnz x5, fail
    ldr w5, [x4, #44]
    sub x5, x5, #1
    cbnz x5, fail
    adr x6, name_out
    ldr x5, [x6]
    adr x6, device
    ldr x7, [x6]
    eor x5, x5, x7
    cbnz x5, fail
    next_handle

    adr x5, tone
    adr x6, descriptor
    str x5, [x6, #8]

#ifdef HNR_AUDOUT_AUTO
    request 0, 8, 16, 4
    send
    cbnz w0, fail
    ldr w5, [x4, #8]
    sub x5, x5, #2 // The event is a copy handle.
    cbnz x5, fail
    ldr w5, [x4, #12]
    cbz w5, fail
    adr x6, buffer_event
    str w5, [x6]

    wait_event 0
    movz x5, #0xea01
    eor x0, x0, x5 // Kernel TimedOut.
    cbnz x0, fail

    // With zero pointer capacity, an AutoSelect output length in the pointer table is invalid.
    release_request
    movz x5, #1
    strh w5, [x4, #52]
    add x0, x3, #0
    svc #0x21
    movz x5, #0xe601
    eor x0, x0, x5 // Kernel InvalidUserBuffer.
    cbnz x0, fail
#endif

    // While the session is stopped, the service must decline submission.
    append_packet
    send
    cbz w0, fail

    request 0, 8, 16, 1
    send
    cbnz w0, fail
    request 0, 8, 16, 0
    send
    cbnz w0, fail
    ldr w5, [x4, #32]
    cbnz w5, fail

    // A malformed data offset must yield an error and leave the release queue empty.
    adr x6, descriptor
    movz x5, #1
    str x5, [x6, #32]
    append_packet
    send
    cbz w0, fail
    release_packet
    cbnz w5, fail
    cbnz x6, fail

    adr x6, descriptor
    str xzr, [x6, #32]
    append_packet
    send
    cbnz w0, fail

    // Submitting the same outstanding tag twice must not play a second packet.
    append_packet
    send
    cbz w0, fail

#ifdef HNR_AUDOUT_AUTO
    wait_event 1000000000
    cbnz w0, fail
    cbnz w1, fail

    adr x6, buffer_event
    ldr w0, [x6]
    svc #0x17
    cbnz w0, fail

    // Reset acknowledges the signal while the released buffer remains readable.
    wait_event 0
    movz x5, #0xea01
    eor x0, x0, x5
    cbnz x0, fail
#endif

    release_packet
    sub x5, x5, #1
    cbnz x5, fail
    adr x7, descriptor
    eor x6, x6, x7
    cbnz x6, fail

    release_packet
    cbnz w5, fail
    cbnz x6, fail

    request 0, 8, 16, 2
    send
    cbnz w0, fail
    request 0, 8, 16, 0
    send
    cbnz w0, fail
    ldr w5, [x4, #32]
    sub x5, x5, #1
    cbnz x5, fail
    close
#ifdef HNR_AUDOUT_AUTO
    adr x6, buffer_event
    ldr w0, [x6]
    svc #0x16
    cbnz w0, fail
    wait_event 0
    movz x5, #0xe401
    eor x0, x0, x5 // Kernel InvalidHandle.
    cbnz x0, fail
    add sp, sp, #16
#endif

    adr x0, message
#ifdef HNR_AUDOUT_AUTO
    movz x1, #28
#else
    movz x1, #23
#endif
    svc #0x27
    movz x0, #42
    svc #7

fail:
    movz x0, #1
    svc #7

clear_tls:
#ifdef HNR_AUDOUT_AUTO
    movz x5, #16
#else
    movz x5, #12
#endif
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
.balign 8
audio_name:
    .ascii "audout:u"
device:
    .asciz "DeviceOut"
message:
#ifdef HNR_AUDOUT_AUTO
    .ascii "HNR audout AutoSelect played"
    .if (. - message) != 28
        .error "Update the guest debug string length"
    .endif
#else
    .ascii "HNR audout PCM released"
    .if (. - message) != 23
        .error "Update the guest debug string length"
    .endif
#endif

.org 0x2000
data:
dynamic:
    .quad 0, 0
name_in:
    .zero 256
name_out:
    .zero 256
released:
    .quad 0
#ifdef HNR_AUDOUT_AUTO
buffer_event:
    .quad 0
#endif
descriptor:
    .quad 0, 0, 0x3000, 9600, 0

.org 0x3000
tone:
    // 50 ms of original interleaved stereo PCM at 48 kHz.
    .rept 50
        .rept 24
            .short 4200, 2100
        .endr
        .rept 24
            .short -4200, -2100
        .endr
    .endr
.org 0x6000
end:
