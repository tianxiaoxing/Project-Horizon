// SPDX-License-Identifier: MIT
// Freestanding Homebrew using the upstream libnx CMIF client and SVC stubs.
#include <string.h>
#include <switch/sf/service.h>

static Result lookup(Service* sm, const char name[8], Service* out) {
    u64 packed;
    __builtin_memcpy(&packed, name, sizeof(packed));
    Handle handle;
    Result rc = serviceDispatchIn(sm, 1, packed,
        .out_handle_attrs = { SfOutHandleAttr_HipcMove }, .out_handles = &handle);
    if (R_SUCCEEDED(rc)) serviceCreate(out, handle);
    return rc;
}

static Result display_size(Service* sm, u64 size[2]) {
    Service root = {}, app = {};
    u64 id = 0;
    Result rc = lookup(sm, "vi:u\0\0\0", &root);
    u32 mode = 0;
    if (!rc) rc = serviceDispatchIn(&root, 0, mode, .out_num_objects = 1, .out_objects = &app);
    char name[64] = "Default";
    if (!rc) rc = serviceDispatchInOut(&app, 1010, name, id);
    struct { u64 width, height; } geometry = {};
    if (!rc) rc = serviceDispatchInOut(&app, 1102, id, geometry);
    if (id) {
        Result closed = serviceDispatchIn(&app, 1020, id);
        if (!rc) rc = closed;
    }
    serviceClose(&app);
    serviceClose(&root);
    size[0] = geometry.width;
    size[1] = geometry.height;
    return rc;
}

static Result visit(Service* sm, u64* count) {
    Service fs = {}, mount = {}, file = {};
    Result rc = lookup(sm, "fsp-srv", &fs);
    if (!rc) rc = serviceConvertToDomain(&fs);
    u64 pid = 0;
    if (!rc) rc = serviceDispatchIn(&fs, 1, pid, .in_send_pid = true);
    // Common system save for this application. No guest pathname identifies its host file.
    struct SaveAttribute { u64 program, user[2], system_id, reserved[4]; };
    const struct SaveAttribute attr = { .system_id = 0x80000000484e5201ULL };
    const struct {
        struct SaveAttribute attr;
        u64 size, journal_size, block_size, owner;
        u32 flags;
        u8 space, reserved[27];
    } create_save = { .attr = attr, .size = 0x4000, .journal_size = 0x4000, .block_size = 0x4000 };
    const struct { u64 space; struct SaveAttribute attr; } open_save = { 0, attr };
    if (!rc) {
        rc = serviceDispatchIn(&fs, 23, create_save);
        if (rc == 0x402) rc = 0;
    }
    if (!rc) rc = serviceDispatchIn(&fs, 52, open_save, .out_num_objects = 1, .out_objects = &mount);
    static const char path[0x301] = "/display-visits.bin";
    const struct { u32 options, pad; u64 size; } create = {0, 0, sizeof(*count)};
    if (!rc) {
        rc = serviceDispatchIn(&mount, 0, create,
            .buffer_attrs = { SfBufferAttr_In | SfBufferAttr_HipcPointer }, .buffers = {{path, sizeof(path)}});
        if (rc == 0x402) rc = 0; // Already exists.
    }
    u32 mode = 3;
    if (!rc) rc = serviceDispatchIn(&mount, 8, mode,
        .buffer_attrs = { SfBufferAttr_In | SfBufferAttr_HipcPointer }, .buffers = {{path, sizeof(path)}},
        .out_num_objects = 1, .out_objects = &file);
    const struct { u32 option, pad; u64 offset, size; } io = {0, 0, 0, sizeof(*count)};
    u64 bytes = 0;
    if (!rc) rc = serviceDispatchInOut(&file, 0, io, bytes,
        .buffer_attrs = { SfBufferAttr_Out | SfBufferAttr_HipcMapAlias },
        .buffers = {{count, sizeof(*count)}});
    if (!rc && (bytes != sizeof(*count) || *count == UINT64_MAX)) rc = 1;
    if (!rc) {
        ++*count;
        rc = serviceDispatchIn(&file, 1, io,
            .buffer_attrs = { SfBufferAttr_In | SfBufferAttr_HipcMapAlias },
            .buffers = {{count, sizeof(*count)}});
    }
    serviceClose(&file);
    if (!rc) rc = serviceDispatch(&mount, 10);
    serviceClose(&mount);
    serviceClose(&fs);
    return rc;
}

static char* number(char* dest, u64 value) {
    char digits[20];
    unsigned n = 0;
    do { digits[n++] = '0' + value % 10; value /= 10; } while (value);
    while (n) *dest++ = digits[--n];
    return dest;
}

int main(void) {
    Handle h;
    Result rc = svcConnectToNamedPort(&h, "sm:");
    if (rc) return rc;
    Service sm;
    serviceCreate(&sm, h);
    u64 pid = 0, size[2], visits = 0;
    rc = serviceDispatchIn(&sm, 0, pid, .in_send_pid = true);
    if (!rc) rc = display_size(&sm, size);
    if (!rc) rc = visit(&sm, &visits);
    serviceClose(&sm);
    if (rc) return rc;
    char message[96] = "Display ";
    char* next = number(message + 8, size[0]);
    *next++ = 'x';
    next = number(next, size[1]);
    const char label[] = " / visit ";
    __builtin_memcpy(next, label, sizeof(label) - 1);
    next = number(next + sizeof(label) - 1, visits);
    return svcOutputDebugString(message, next - message);
}
