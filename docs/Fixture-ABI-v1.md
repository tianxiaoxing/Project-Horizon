# HNR fixture ABI v1

HNR currently accepts a restricted NRO-shaped format with entry at image offset 0x80. Programs use 64-bit registers X0–X30 and the zero register. The interpreter implements MOVZ with shift zero, ADR, B, 64-bit CBZ/CBNZ, and unsigned immediate LDRB/STRB and 64-bit LDR/STR. Stack-pointer transfers have an explicit unsupported fault. Branch targets must stay aligned within text.

Addresses are image offsets. The header and segment gaps are inaccessible. Text and rodata are read-only. Each session receives a private data copy followed by zero-filled BSS. Every access must stay within a single region, where data and BSS form one writable region. None of the regions are backed by host executable pages.

SVC #7 ends the fixture session and reports the low 32 bits of X0. The following two services are private to HNR. Each consumes a 24-byte little-endian packet at X0, whose size is supplied in X1. They return a status in X0 and a count in X1 on success. X1 is zero on error. Other SVCs fault in the interpreter.

| SVC | Packet fields | Behavior |
|---|---|---|
| 0x7f00 | u32 version, u32 operation, u64 address, u64 length | Version 1. Operation 1 reads the current program's slot into writable guest memory. Operation 2 writes readable guest bytes to that slot. At most 4 KiB and 32 calls per session. |
| 0x7f01 | u32 version, u32 width, u32 height, u32 stride in pixels, u64 address | Version 1. Present a contiguous buffer of little-endian ARGB8888 words. Maximum dimensions are 256×144. Stride equals width. At most eight calls per session. |

Status values are 0 success, 1 invalid request, 2 unsupported, 3 unmapped or forbidden address, 4 quota exceeded, 5 missing save, 6 destination buffer too small, 7 host I/O failure. A successful save commits immediately. A later guest failure does not roll it back. Android binds the slot by the imported image digest, retains the previous file naming convention and stores it under app-private files.

The video port copies guest pixels into an Android Bitmap and displays the latest frame. This path has no GPU command, shader, NVN or Vulkan ABI. The original examples are described in `samples/save-roundtrip.S` and `samples/horizon-frame.S`; the pinned build generates and packages their binary fixtures.
