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
constexpr uint64_t kAudoutName = 0x753a74756f647561; // "audout:u"
constexpr uint32_t kCurrentProcess = 0xffff8001;
constexpr size_t kDeviceNameSize = 0x100;
constexpr char kDeviceName[] = "DeviceOut";
constexpr uint32_t kInvalidState = kernel_result(125);
constexpr uint32_t kNotImplemented = kernel_result(33);
constexpr uint64_t kPage = 0x1000;
constexpr uint64_t kPcmInt16 = 2;
constexpr uint64_t kStopped = 1;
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

struct Buffer {
    uint64_t address = 0;
    uint64_t size = 0;
};

bool parse_buffer(const uint8_t* page, size_t offset, Buffer& buffer) {
    const uint32_t packed = read32(page, offset + 8);
    if ((packed & 3) != 0) return false; // Normal MapAlias.
    buffer.address = read32(page, offset + 4) | (uint64_t(packed >> 28) << 32) |
                     (uint64_t((packed >> 2) & 0x3fffff) << 36);
    buffer.size = read32(page, offset) | (uint64_t((packed >> 24) & 15) << 32);
    return buffer.address != 0 && buffer.size != 0 && buffer.address <= UINT64_MAX - buffer.size;
}

uint8_t* output_buffer(IpcPort& port, const Buffer& out, size_t expected, uint8_t* page, size_t size) {
    if (out.size != expected) return nullptr;
    auto* data = port.write(out.address, expected);
    if (!data) return nullptr;
    const auto address = reinterpret_cast<uintptr_t>(data);
    const auto ipc = reinterpret_cast<uintptr_t>(page);
    if (address < ipc + size && ipc < address + expected) return nullptr;
    return data;
}

struct Request {
    uint32_t type = 0;
    bool send_pid = false;
    bool copy_process = false;
    Buffer input;
    Buffer output;
    uint32_t command = 0;
    size_t payload = 0;
    size_t payload_size = 0;
};

bool parse(const uint8_t* page, size_t size, Request& request) {
    if (!page || size < 0x40) return false;
    const auto type_word = read32(page, 0);
    request.type = type_word & 0xffff;
    if (request.type == kClose) return type_word == kClose && read32(page, 4) == 0;
    if (request.type != kRequest && request.type != kControl) return false;
    const unsigned input_count = (type_word >> 20) & 15;
    const unsigned output_count = (type_word >> 24) & 15;
    if ((type_word & 0xf00f0000) != 0 || input_count > 1 || output_count > 1 ||
        (request.type == kControl && type_word != kControl)) return false;
    const uint32_t header = read32(page, 4);
    if ((header & ~(kSpecialHeader | 0x3ffu)) != 0) return false;
    const size_t words = header & 0x3ff;
    size_t data_offset = 8;
    if (header & kSpecialHeader) {
        const uint32_t special = read32(page, data_offset);
        if (request.type != kRequest || (special != 1 && special != 3)) return false;
        request.send_pid = true;
        request.copy_process = special == 3;
        data_offset += 12;
        if (request.copy_process) {
            if (read32(page, data_offset) != kCurrentProcess) return false;
            data_offset += 4;
        }
    }
    if (input_count) {
        if (!parse_buffer(page, data_offset, request.input)) return false;
        data_offset += 12;
    }
    if (output_count) {
        if (!parse_buffer(page, data_offset, request.output)) return false;
        data_offset += 12;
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
           unsigned value_size = 0, uint64_t extra = 0) {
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
    } else if (value_size == 4) {
        write32(page, 32, static_cast<uint32_t>(value));
    } else if (value_size >= 8) {
        write64(page, 32, value);
        if (value_size == 16) write64(page, 40, extra);
    }
}

uint32_t append_audio(const Request& request, const uint8_t* page, IpcPort& port, uint64_t& tag) {
    if (request.payload_size < 8 || request.input.size != 40 || request.output.size != 0) return kInvalidUserBuffer;
    tag = read64(page, request.payload);
    const auto* descriptor = port.read(request.input.address, 40);
    if (!descriptor || tag != request.input.address || read64(descriptor, 0) != 0) return kInvalidUserBuffer;
    const uint64_t address = read64(descriptor, 8);
    const uint64_t capacity = read64(descriptor, 16);
    const uint64_t length = read64(descriptor, 24);
    const uint64_t offset = read64(descriptor, 32);
    if (((address | capacity) & (kPage - 1)) || capacity == 0 || capacity > 64 * kPage ||
        offset > capacity || length > capacity - offset || length > 2 * kAudoutSampleMax ||
        length == 0 || ((offset | length) & 3)) return kInvalidUserBuffer;
    const auto* buffer = port.read(address, static_cast<size_t>(capacity));
    PcmBlock samples;
    if (!buffer || !decode_pcm16(buffer + offset, static_cast<size_t>(length), samples)) {
        return kInvalidUserBuffer;
    }
    return port.audio(samples, kAudoutRate, kAudoutChannels) ? 0 : kInvalidState;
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
    handles_[allocated_].endpoint = endpoint;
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

uint32_t IpcSession::send(uint64_t handle, uint8_t* page, size_t size, IpcPort& port) {
    auto* entry = lookup(handle);
    if (!entry) return kInvalidHandle;
    if (entry->disconnected) return kernel_result(123);
    Request request;
    if (!parse(page, size, request)) return kInvalidUserBuffer;
    const bool audio_endpoint = entry->endpoint == Endpoint::audio_manager || entry->endpoint == Endpoint::audio_out;
    if (!audio_endpoint && (request.copy_process || request.input.size || request.output.size)) return kInvalidUserBuffer;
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
        if (entry->initialized) {
            if (name == kSetName) result = open(Endpoint::set, out_handle);
            else if (name == kAudoutName) result = open(Endpoint::audio_manager, out_handle);
            else result = kernel_result(121);
        }
        reply(page, size, result, out_handle);
    } else if (entry->endpoint == Endpoint::set && request.command == 0 && !request.send_pid) {
        reply(page, size, 0, 0, kLanguage, 8);
    } else if (entry->endpoint == Endpoint::audio_manager && request.command == 1) {
        if (!request.copy_process || request.payload_size < 16 || request.input.size != kDeviceNameSize) {
            return kInvalidUserBuffer;
        }
        const auto* input = port.read(request.input.address, kDeviceNameSize);
        auto* output = output_buffer(port, request.output, kDeviceNameSize, page, size);
        if (!input || !output) return kInvalidUserBuffer;
        const auto rate = read32(page, request.payload);
        const auto channels = read32(page, request.payload + 4);
        if ((rate != 0 && rate != kAudoutRate) || (channels != 0 && channels != kAudoutChannels && channels != (kAudoutChannels << 16)) ||
            (*input != 0 && !std::equal(kDeviceName, kDeviceName + sizeof(kDeviceName), input))) {
            reply(page, size, kNotImplemented);
        } else {
            uint64_t out_handle = 0;
            const auto result = open(Endpoint::audio_out, out_handle);
            if (result == 0) {
                std::fill_n(output, kDeviceNameSize, uint8_t{0});
                std::copy_n(kDeviceName, sizeof(kDeviceName), output);
            }
            reply(page, size, result, out_handle, kAudoutRate | (uint64_t(kAudoutChannels) << 32),
                  result == 0 ? 16 : 0, kPcmInt16 | (kStopped << 32));
        }
    } else if (entry->endpoint == Endpoint::audio_out && !request.send_pid) {
        switch (request.command) {
            case 0:
            case 1:
            case 2:
                if (request.input.size || request.output.size) return kInvalidUserBuffer;
                if (request.command == 0) reply(page, size, 0, 0, entry->started ? 0 : kStopped, 4);
                else {
                    entry->started = request.command == 1;
                    reply(page, size, 0);
                }
                break;
            case 3: {
                // Retain tags only after the host has copied the samples out of guest memory.
                uint64_t tag = 0;
                uint32_t result = kInvalidState;
                const auto end = entry->released.begin() + entry->release_count;
                if (entry->started && end != entry->released.end() && request.payload_size >= 8 &&
                    std::find(entry->released.begin(), end, read64(page, request.payload)) == end) {
                    result = append_audio(request, page, port, tag);
                    if (result == 0) entry->released[entry->release_count++] = tag;
                }
                reply(page, size, result);
                break;
            }
            case 5: {
                if (request.input.size) return kInvalidUserBuffer;
                auto* released = output_buffer(port, request.output, 8, page, size);
                if (!released) return kInvalidUserBuffer;
                const bool ready = entry->release_count != 0;
                write64(released, 0, ready ? entry->released.front() : 0);
                if (ready) {
                    --entry->release_count;
                    std::move(entry->released.begin() + 1, entry->released.begin() + 1 + entry->release_count,
                              entry->released.begin());
                }
                reply(page, size, 0, 0, ready ? 1 : 0, 4);
                break;
            }
            default:
                reply(page, size, kNotImplemented);
                break;
        }
    } else {
        reply(page, size, kernel_result(33));
    }
    return 0;
}
}
