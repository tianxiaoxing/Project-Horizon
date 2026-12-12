/* SPDX-License-Identifier: MIT */
ENTRY(main)
SECTIONS {
    . = 0;
    .header : {
        LONG(0x14000020) LONG(mod0) QUAD(0)
        LONG(0x304f524e) LONG(0) LONG(image_end) LONG(0)
        LONG(0) LONG(ro_start) LONG(ro_start) LONG(data_start - ro_start)
        LONG(data_start) LONG(image_end - data_start) LONG(bss_end - image_end)
        . = 0x80;
    }
    .text : { KEEP(*(.text.main)) *(.text*) . = ALIGN(0x1000); }
    ro_start = .;
    .rodata : {
        mod0 = .;
        LONG(0x30444f4d) LONG(dynamic - mod0) LONG(image_end - mod0) LONG(bss_end - mod0)
        LONG(0) LONG(0) LONG(0)
        *(.rodata*) . = ALIGN(0x1000);
    }
    data_start = .;
    .data : { dynamic = .; QUAD(0) QUAD(0) *(.data*) . = ALIGN(0x1000); }
    .got : { *(.got*) }
    ASSERT(SIZEOF(.got) == 0, "Guest address must be PC-relative")
    image_end = .;
    .bss : { *(.bss*) . = ALIGN(0x1000); }
    bss_end = .;
    /DISCARD/ : { *(.eh_frame*) *(.note*) *(.comment*) }
}
