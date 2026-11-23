// SPDX-License-Identifier: MIT
#include "hipc.hpp"
#include <algorithm>
#include <cstddef>

namespace hnr {
namespace {
constexpr uint32_t kFirstHandle = 0x100;
constexpr uint32_t kClose = 2;
constexpr uint32_t kRequest = 4;
constexpr uint32_t kControl = 5;
constexpr uint32_t kSpecialHeader = 1u << 31;
constexpr uint32_t kCmifIn = 0x49434653;
constexpr uint32_t kCmifOut = 0x4f434653;
constexpr uint64_t kSetName = 0x746573; // "set" packed as a little-endian service name.
constexpr uint64_t kLanguage = 0x53552d6e65; // en-US, deterministic guest default.
constexpr uint32_t kInvalidHandle = kernel_result(114);
constexpr uint32_t kInvalidUserBuffer = kernel_result(115);

uint32_t read32(const uint8_t* data, size_t offset) {
    uint32_t value = 0;
    for (unsigned i = 0; i < 4; ++i) value |= uint32_t(data[offset + i]) << (i * 8);
    return value;
}
uint64_t read64(const uint8_t* data, size_t offset) {
    return uint64_t(read32(data, offset)) | (uint64_t(read32(data, offset + 4)) << 32);
}
void write32(uint8_t* data, size_t offset, uint32_t value) {
    for (unsigned i = 0; i < 4; ++i) data[offset + i] = static_cast<uint8_t>(value >> (i * 8));
}
void write64(uint8_t* data, size_t offset, uint64_t value) {
    write32(data, offset, static_cast<uint32_t>(value));
    write32(data, offset + 4, static_cast<uint32_t>(value >> 32));
}

struct Request {
    uint32_t type = 0;
    bool send_pid = false;
    uint32_t command = 0;
    size_t payload = 0;
    size_t payload_size = 0;
};

bool parse(const uint8_t* page, size_t size, Request& request) {
    if (!page || size < 0x40) return false;
    request.type = read32(page, 0);
    if (request.type == kClose) return read32(page, 4) == 0;
    if (request.type != kRequest && request.type != kControl) return false;
    const uint32_t header = read32(page, 4);
    if ((header & ~(kSpecialHeader | 0x3ffu)) != 0) return false;
    const size_t words = header & 0x3ff;
    size_t data_offset = 8;
    if (header & kSpecialHeader) {
        if (request.type != kRequest || read32(page, data_offset) != 1) return false;
        request.send_pid = true;
        data_offset += 12; // Special header plus process ID, no handle descriptors.
    }
    const size_t data_end = data_offset + words * 4;
    const size_t cmif = (data_offset + 15) & ~size_t(15);
    if (data_end > size || data_end < cmif + 16) return false;
    if (read32(page, cmif) != kCmifIn || read32(page, cmif + 4) != 0 ||
        read32(page, cmif + 12) != 0) return false;
    request.command = read32(page, cmif + 8);
    request.payload = cmif + 16;
    request.payload_size = data_end - request.payload;
    return true;
}

void reply(uint8_t* page, size_t size, uint32_t result, uint64_t handle = 0, uint64_t value = 0,
           unsigned value_size = 0) {
    std::fill_n(page, size, uint8_t{0});
    write32(page, 4, (8u + (value_size + 3) / 4) | (handle ? kSpecialHeader : 0u));
    if (handle) {
        write32(page, 8, 1u << 5); // One move handle.
        write32(page, 12, static_cast<uint32_t>(handle));
    }
    write32(page, 16, kCmifOut);
    write32(page, 24, result);
    if (value_size == 2) {
        page[32] = static_cast<uint8_t>(value);
        page[33] = static_cast<uint8_t>(value >> 8);
    } else if (value_size == 8) {
        write64(page, 32, value);
    }
}
}

IpcSession::Entry* IpcSession::lookup(uint64_t handle) {
    if (handle < kFirstHandle || handle - kFirstHandle >= allocated_) return nullptr;
    auto& entry = handles_[static_cast<size_t>(handle - kFirstHandle)];
    return entry.endpoint == Endpoint::closed ? nullptr : &entry;
}

uint32_t IpcSession::open(Endpoint endpoint, uint64_t& out_handle) {
    out_handle = 0;
    if (allocated_ == handles_.size()) return kernel_result(105);
    handles_[allocated_] = {endpoint, false, false};
    out_handle = kFirstHandle + allocated_++;
    return 0;
}

uint32_t IpcSession::connect(std::string_view port, uint64_t& out_handle) {
    if (port == "sm:") return open(Endpoint::sm, out_handle);
    out_handle = 0;
    return kernel_result(121);
}

uint32_t IpcSession::close(uint64_t handle) {
    auto* entry = lookup(handle);
    if (!entry) return kInvalidHandle;
    *entry = {};
    return 0;
}

uint32_t IpcSession::send(uint64_t handle, uint8_t* page, size_t size) {
    auto* entry = lookup(handle);
    if (!entry) return kInvalidHandle;
    if (entry->disconnected) return kernel_result(123);
    Request request;
    if (!parse(page, size, request)) return kInvalidUserBuffer;
    if (request.type == kClose) {
        entry->disconnected = true;
        std::fill_n(page, size, uint8_t{0});
    } else if (request.type == kControl) {
        if (request.command == 3) {
            reply(page, size, 0, 0, 0, 2); // No pointer-buffer capacity in this pilot.
        } else {
            reply(page, size, kernel_result(33));
        }
    } else if (entry->endpoint == Endpoint::sm && request.command == 0) {
        if (!request.send_pid || request.payload_size < 8) return kInvalidUserBuffer;
        entry->initialized = true;
        reply(page, size, 0);
    } else if (entry->endpoint == Endpoint::sm && request.command == 1) {
        if (request.send_pid || request.payload_size < 8) return kInvalidUserBuffer;
        uint64_t out_handle = 0;
        const uint64_t name = read64(page, request.payload);
        uint32_t result = kernel_result(125);
        if (entry->initialized) result = name == kSetName ? open(Endpoint::set, out_handle) : kernel_result(121);
        reply(page, size, result, out_handle);
    } else if (entry->endpoint == Endpoint::set && request.command == 0 && !request.send_pid) {
        reply(page, size, 0, 0, kLanguage, 8);
    } else {
        reply(page, size, kernel_result(33));
    }
    return 0;
}
}
