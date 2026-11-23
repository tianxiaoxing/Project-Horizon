// SPDX-License-Identifier: MIT
#include "hipc.hpp"
#include <algorithm>
#include <chrono>
#include <ctime>
#include <cstddef>
#include <utility>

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
constexpr uint64_t kFsName = 0x7672732d707366; // "fsp-srv"
constexpr uint64_t kSetName = 0x746573; // "set" packed as a little-endian service name.
constexpr uint64_t kTimeUser = 0x753a656d6974; // "time:u"
constexpr uint64_t kTimeMenu = 0x613a656d6974; // "time:a"
constexpr uint64_t kTimeSystem = 0x733a656d6974; // "time:s"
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

bool parse_buffer(const uint8_t* page, size_t offset, Buffer& buffer, bool file_ipc) {
    const uint32_t packed = read32(page, offset + 8);
    const unsigned mode = packed & 3;
    if (mode != 0 && !(file_ipc && mode == 1)) return false;
    buffer.address = read32(page, offset + 4) | (uint64_t(packed >> 28) << 32) |
                     (uint64_t((packed >> 2) & 0x3fffff) << 36);
    buffer.size = read32(page, offset) | (uint64_t((packed >> 24) & 15) << 32);
    if (file_ipc && buffer.size == 0) return true;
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
    bool auto_input = false;
    bool auto_output = false;
    Buffer input;
    Buffer output;
    Buffer path;
    Buffer second_path;
    bool domain_close = false;
    uint32_t object = 0;
    uint32_t command = 0;
    size_t data_offset = 0;
    size_t payload = 0;
    size_t payload_size = 0;
};

bool parse(const uint8_t* page, size_t size, Request& request, bool fs_domain = false) {
    if (!page || size < 0x40) return false;
    const auto type_word = read32(page, 0);
    request.type = type_word & 0xffff;
    if (request.type == kClose) return type_word == kClose && read32(page, 4) == 0;
    if (request.type != kRequest && request.type != kControl) return false;
    const unsigned input_count = (type_word >> 20) & 15;
    const unsigned output_count = (type_word >> 24) & 15;
    const unsigned static_count = (type_word >> 16) & 15;
    if ((type_word & 0xf0000000) != 0 || input_count > 1 || output_count > 1 || static_count > (fs_domain ? 2u : 1u) ||
        (request.type == kControl && type_word != kControl)) return false;
    const uint32_t header = read32(page, 4);
    const unsigned receive_mode = (header >> 10) & 15;
    if ((header & ~(kSpecialHeader | 0x3fffu)) != 0 || (receive_mode != 0 && receive_mode != 3)) return false;
    request.auto_input = static_count == 1 && input_count == 1;
    request.auto_output = receive_mode == 3;
    if ((static_count && !request.auto_input && !fs_domain) ||
        (request.auto_output && output_count != 1)) return false;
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
    // The service advertises zero pointer capacity. AutoSelect uses A/B and zero X/C.
    if (static_count == 2 && (input_count || output_count)) return false;
    for (unsigned i = 0; i < static_count; ++i) {
        if (size - data_offset < 8) return false;
        if (request.auto_input) {
            if (read64(page, data_offset) != 0) return false;
        } else {
            const uint32_t descriptor = read32(page, data_offset);
            if ((descriptor & 63) != i) return false;
            auto& path = i == 0 ? request.path : request.second_path;
            path.address = read32(page, data_offset + 4) | (uint64_t((descriptor >> 12) & 15) << 32) |
                           (uint64_t((descriptor >> 6) & 63) << 36);
            path.size = descriptor >> 16;
            if (path.size == 0) return false;
        }
        data_offset += 8;
    }
    if (input_count) {
        if (!parse_buffer(page, data_offset, request.input, fs_domain)) return false;
        data_offset += 12;
    }
    if (output_count) {
        if (!parse_buffer(page, data_offset, request.output, fs_domain)) return false;
        data_offset += 12;
    }
    const size_t data_end = data_offset + words * 4;
    size_t cmif = (data_offset + 15) & ~size_t(15);
    if (data_end > size || data_end < cmif + 16) return false;
    if (request.auto_output && (size - data_end < 8 || read64(page, data_end) != 0)) return false;
    size_t cmif_end = data_end;
    if (fs_domain && request.type == kRequest) {
        const auto descriptor = read32(page, cmif);
        const unsigned kind = descriptor & 0xff;
        const size_t bytes = descriptor >> 16;
        request.object = read32(page, cmif + 4);
        if ((descriptor & 0xff00) != 0 || read64(page, cmif + 8) != 0) return false;
        cmif += 16;
        if (kind == 2) {
            request.domain_close = true;
            return bytes == 0 && !request.send_pid && !static_count && !input_count && !output_count;
        }
        if (kind != 1 || bytes < 16 || bytes > data_end - cmif) return false;
        cmif_end = cmif + bytes;
    }
    if (read32(page, cmif) != kCmifIn || read32(page, cmif + 4) != 0 ||
        read32(page, cmif + 12) != 0) return false;
    request.data_offset = data_offset;
    request.command = read32(page, cmif + 8);
    request.payload = cmif + 16;
    request.payload_size = cmif_end - request.payload;
    return true;
}

enum class ReplyHandle { move, copy };

void reply(uint8_t* page, size_t size, uint32_t result, uint64_t handle = 0, uint64_t value = 0,
           unsigned value_size = 0, uint64_t extra = 0, ReplyHandle kind = ReplyHandle::move) {
    std::fill_n(page, size, uint8_t{0});
    write32(page, 4, (8u + (value_size + 3) / 4) | (handle ? kSpecialHeader : 0u));
    if (handle) {
        write32(page, 8, kind == ReplyHandle::copy ? 1u << 1 : 1u << 5);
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

template<class Clock>
uint64_t clock_seconds() {
    using namespace std::chrono;
    const auto value = duration_cast<seconds>(Clock::now().time_since_epoch()).count();
    return value < 0 ? 0 : static_cast<uint64_t>(value);
}

void clock_reply(uint8_t* page, size_t size, unsigned bytes) {
    reply(page, size, 0);
    write32(page, 4, 8 + (bytes + 3) / 4);
}

void domain_reply(uint8_t* page, size_t size, uint32_t result, uint64_t value = 0,
                  unsigned value_size = 0, uint32_t object = 0) {
    std::fill_n(page, size, uint8_t{0});
    write32(page, 4, (48u + value_size + (object ? 4u : 0u) + 3u) / 4u);
    write32(page, 16, object ? 1 : 0);
    write32(page, 32, kCmifOut);
    write32(page, 40, result);
    if (value_size == 4) write32(page, 48, static_cast<uint32_t>(value));
    if (value_size == 8) write64(page, 48, value);
    if (object) write32(page, 48 + value_size, object);
}

uint32_t read_fs_path(IpcPort& port, const Buffer& buffer, std::string_view& path) {
    if (buffer.size != kFsPathBuffer) return kInvalidUserBuffer;
    const auto* bytes = port.read(buffer.address, kFsPathBuffer);
    if (!bytes) return kInvalidUserBuffer;
    const auto* end = std::find(bytes, bytes + kFsPathBuffer, uint8_t{0});
    if (end == bytes + kFsPathBuffer) return fs_result(6005);
    path = std::string_view(reinterpret_cast<const char*>(bytes), static_cast<size_t>(end - bytes));
    return Volume::valid_path(path) ? 0 : fs_result(6005);
}

bool valid_auto(const Request& request, const uint8_t* page, bool in, bool out, size_t argument_size) {
    if (request.auto_input != in || request.auto_output != out) return false;
    if (!out) return true;
    // A u16 output pointer size follows the arguments in the raw table.
    const size_t table = request.data_offset + 32 + argument_size;
    return table + 2 <= request.payload + request.payload_size && page[table] == 0 && page[table + 1] == 0;
}

uint32_t append_audio(const Request& request, IpcPort& port, uint64_t tag, uint64_t& end_frame) {
    if (request.input.size != 40 || request.output.size != 0) return kInvalidUserBuffer;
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
    return port.audio(samples, kAudoutRate, kAudoutChannels, end_frame) ? 0 : kInvalidState;
}
}

void IpcSession::AudioStream::update(uint64_t played) {
    while (ready < count && buffers[ready].end_frame <= played) {
        ++ready;
        signaled = true;
    }
}

void IpcSession::AudioStream::detach() {
    started = false;
    ready = 0;
    count = 0;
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
    if (entry->endpoint == Endpoint::audio_out) entry->audio->detach();
    *entry = {};
    return 0;
}

uint32_t IpcSession::reset_signal(uint64_t handle, IpcPort& port) {
    auto* entry = lookup(handle);
    if (!entry || entry->endpoint != Endpoint::audio_event) return kInvalidHandle;
    entry->audio->update(port.audio_played_frames());
    if (!entry->audio->signaled) return kInvalidState;
    entry->audio->signaled = false;
    return 0;
}

uint32_t IpcSession::poll_events(const uint64_t* handles, size_t count, IpcPort& port, uint64_t& index) {
    index = UINT64_MAX;
    for (size_t i = 0; i < count; ++i) {
        const auto* entry = lookup(handles[i]);
        if (!entry || entry->endpoint != Endpoint::audio_event) return kInvalidHandle;
    }
    const uint64_t played = port.audio_played_frames();
    for (size_t i = 0; i < count; ++i) {
        auto& audio = *lookup(handles[i])->audio;
        audio.update(played);
        if (audio.signaled) {
            index = i;
            return 0;
        }
    }
    return kWaitTimedOut;
}

bool IpcSession::fs_node_open(const Volume::Node* node) const {
    for (const auto& entry : handles_) {
        if (!entry.fs) continue;
        if (std::any_of(entry.fs->objects.begin(), entry.fs->objects.end(),
                        [node](const auto& item) { return item.node == node; })) return true;
    }
    return false;
}

uint32_t IpcSession::send_fs(Entry& entry, uint8_t* page, size_t size, IpcPort& port) {
    Request request;
    if (trace_) last_request_ = "fsp-srv request";
    if (!parse(page, size, request, entry.fs != nullptr)) return kInvalidUserBuffer;
    if (trace_) last_request_ += " " + std::to_string(request.command);
    if (request.type == kClose) {
        entry.fs.reset();
        entry.disconnected = true;
        std::fill_n(page, size, uint8_t{0});
        return 0;
    }
    if (request.type == kControl) {
        if (request.command == 0 && !entry.fs) {
            entry.fs = std::make_shared<FsDomain>();
            entry.fs->objects[0].kind = FsKind::proxy;
            reply(page, size, 0, 0, 1, 4);
        } else if (request.command == 3) {
            reply(page, size, 0, 0, kFsPathBuffer, 2);
        } else if ((request.command == 2 || request.command == 4) && entry.fs) {
            uint64_t clone = 0;
            const uint32_t result = open(Endpoint::fs, clone);
            if (result == 0) lookup(clone)->fs = entry.fs;
            reply(page, size, result, clone);
        } else {
            reply(page, size, kNotImplemented);
        }
        return 0;
    }
    if (!entry.fs || request.object == 0 || request.object > entry.fs->allocated ||
        request.copy_process || request.auto_input || request.auto_output) return kInvalidUserBuffer;
    auto& domain = *entry.fs;
    auto& object = domain.objects[request.object - 1];
    if (object.kind == FsKind::closed) return kInvalidHandle;
    if (request.domain_close) {
        if (object.kind == FsKind::proxy) {
            domain.objects.fill({});
            domain.initialized = false;
        } else {
            object = {};
        }
        domain_reply(page, size, 0);
        return 0;
    }

    const auto send = [&](uint32_t result, uint64_t value = 0, unsigned value_size = 0, uint32_t child = 0) {
        domain_reply(page, size, result, value, value_size, child);
        return 0u;
    };
    const auto add_object = [&](FsObject child) {
        if (domain.allocated == domain.objects.size()) return send(kernel_result(105));
        domain.objects[domain.allocated++] = std::move(child);
        return send(0, 0, 0, static_cast<uint32_t>(domain.allocated));
    };
    const auto* arguments = page + request.payload;
    if (object.kind == FsKind::proxy) {
        if (request.input.size || request.output.size || request.path.size || request.second_path.size) return kInvalidUserBuffer;
        if (request.command == 1 && request.send_pid && request.payload_size == 8) {
            domain.initialized = true;
            return send(0);
        }
        if (request.command == 18 && domain.initialized && !request.send_pid && request.payload_size == 0) {
            const auto result = volume_.mount(port);
            return result ? send(result) : add_object({FsKind::filesystem});
        }
        return send(kNotImplemented);
    }
    if (request.send_pid) return kInvalidUserBuffer;
    if (object.kind == FsKind::filesystem) {
        if (request.input.size || request.output.size ||
            (request.second_path.size && request.command != 5)) return kInvalidUserBuffer;
        if (request.command == 10) {
            if (request.path.size || request.payload_size) return kInvalidUserBuffer;
            return send(volume_.commit(port));
        }
        if (request.command > 14 || request.command == 4 || request.command == 6 || request.command == 13) {
            return send(kNotImplemented);
        }
        std::string_view path;
        const auto path_result = read_fs_path(port, request.path, path);
        if (path_result) return path_result == kInvalidUserBuffer ? path_result : send(path_result);
        auto* node = volume_.find(path);
        switch (request.command) {
            case 0:
                if (request.payload_size != 16 || read32(arguments, 0) != 0) return send(fs_result(6001));
                return send(volume_.create(path, false, read64(arguments, 8)));
            case 1:
            case 3:
                if (request.payload_size) return kInvalidUserBuffer;
                if (node && fs_node_open(node)) return send(fs_result(7));
                return send(volume_.remove(path, request.command == 3));
            case 2:
                if (request.payload_size) return kInvalidUserBuffer;
                return send(volume_.create(path, true, 0));
            case 5: {
                if (request.payload_size) return kInvalidUserBuffer;
                std::string_view dest;
                const auto dest_result = read_fs_path(port, request.second_path, dest);
                if (dest_result) return dest_result == kInvalidUserBuffer ? dest_result : send(dest_result);
                if (node && fs_node_open(node)) return send(fs_result(7));
                return send(volume_.rename_file(path, dest));
            }
            case 7:
                if (request.payload_size) return kInvalidUserBuffer;
                return node ? send(0, node->directory ? 0 : 1, 4) : send(fs_result(1));
            case 8:
            case 9: {
                if (request.payload_size != 4) return kInvalidUserBuffer;
                const bool directory = request.command == 9;
                if (!node || node->directory != directory) return send(fs_result(1));
                const auto mode = read32(arguments, 0);
                if (directory) {
                    if ((mode & ~0x80000003u) || (mode & 3u) == 0) return send(fs_result(6072));
                    FsObject child(FsKind::directory, node, mode);
                    child.children = volume_.list(path, mode);
                    return add_object(std::move(child));
                }
                if ((mode & ~7u) || (mode & 3u) == 0 || ((mode & 4u) && !(mode & 2u))) {
                    return send(fs_result(6072));
                }
                return add_object({FsKind::file, node, mode});
            }
            case 11:
            case 12:
                if (request.payload_size) return kInvalidUserBuffer;
                return node ? send(0, request.command == 11 ? volume_.free_space() : kFsDataLimit, 8) :
                              send(fs_result(1));
            case 14:
                if (request.payload_size || size < 88) return kInvalidUserBuffer;
                if (!node) return send(fs_result(1));
                domain_reply(page, size, 0);
                write32(page, 4, 20); // CMIF/domain headers, padding and 32-byte FsTimeStampRaw.
                write64(page, 48, node->created);
                write64(page, 56, node->modified);
                write64(page, 64, node->accessed);
                page[72] = node->created != 0;
                return 0;
            default:
                return send(kNotImplemented);
        }
    }

    if (request.path.size || request.second_path.size) return kInvalidUserBuffer;
    if (object.kind == FsKind::directory) {
        if (request.payload_size || request.input.size) return kInvalidUserBuffer;
        if (request.command == 1) {
            if (request.output.size) return kInvalidUserBuffer;
            return send(0, object.children.size(), 8);
        }
        if (request.command != 0) return send(kNotImplemented);
        constexpr size_t entry_size = 0x310;
        if (request.output.size > entry_size * kFsEntryLimit || request.output.size % entry_size) {
            return kInvalidUserBuffer;
        }
        if (!request.output.size) return send(0, 0, 8);
        const auto capacity = static_cast<size_t>(request.output.size);
        auto* output = output_buffer(port, request.output, capacity, page, size);
        if (!output) return kInvalidUserBuffer;
        const size_t count = std::min(capacity / entry_size, object.children.size() - object.cursor);
        for (size_t i = 0; i < count; ++i) {
            auto* row = output + i * entry_size;
            const auto& child = object.children[object.cursor++];
            std::fill_n(row, entry_size, uint8_t{0});
            std::copy(child.name.begin(), child.name.end(), row);
            row[0x304] = child.directory ? 0 : 1;
            write64(row, 0x308, child.size);
        }
        return send(0, count, 8);
    }
    auto& node = *object.node;
    switch (request.command) {
        case 0:
        case 1: {
            if (request.payload_size != 24) return kInvalidUserBuffer;
            const bool reading = request.command == 0;
            const uint32_t option = read32(arguments, 0);
            const auto offset = read64(arguments, 8);
            const auto length = read64(arguments, 16);
            if (offset > kFsFileLimit || length > kFsFileLimit || (!reading && length > kFsFileLimit - offset) ||
                option > (reading ? 0u : 1u)) return send(fs_result(6001));
            if (reading) {
                if ((object.mode & 1u) == 0) return send(fs_result(6202));
                if (request.input.size || request.output.size != length) return kInvalidUserBuffer;
                if (length == 0) return send(0, 0, 8);
                auto* output = output_buffer(port, request.output, static_cast<size_t>(length), page, size);
                if (!output) return kInvalidUserBuffer;
                const size_t start = std::min(static_cast<size_t>(offset), node.data.size());
                const auto bytes = std::min(static_cast<size_t>(length), node.data.size() - start);
                if (bytes) {
                    std::copy_n(node.data.begin() + start, bytes, output);
                    volume_.accessed(node);
                }
                return send(0, bytes, 8);
            }
            if ((object.mode & 2u) == 0) return send(fs_result(6203));
            if (request.output.size || request.input.size != length) return kInvalidUserBuffer;
            if (length == 0) return send(option ? volume_.commit(port) : 0);
            const auto* input = port.read(request.input.address, static_cast<size_t>(length));
            if (!input) return kInvalidUserBuffer;
            if (offset + length > node.data.size()) {
                if ((object.mode & 4u) == 0) return send(fs_result(6201));
                const auto result = volume_.resize(node, offset + length);
                if (result) return send(result);
            }
            std::copy_n(input, static_cast<size_t>(length), node.data.begin() + static_cast<size_t>(offset));
            volume_.modified(node);
            return send(option ? volume_.commit(port) : 0);
        }
        case 2:
            if (request.input.size || request.output.size || request.payload_size != 0) return kInvalidUserBuffer;
            return send(volume_.commit(port));
        case 3:
            if (request.input.size || request.output.size || request.payload_size != 8) return kInvalidUserBuffer;
            return send((object.mode & 2u) ? volume_.resize(node, read64(arguments, 0)) : fs_result(6203));
        case 4:
            if (request.input.size || request.output.size || request.payload_size != 0) return kInvalidUserBuffer;
            return send(0, node.data.size(), 8);
        default:
            return send(kNotImplemented);
    }
}

uint32_t IpcSession::send(uint64_t handle, uint8_t* page, size_t size, IpcPort& port) {
    auto* entry = lookup(handle);
    if (!entry) return kInvalidHandle;
    if (entry->endpoint == Endpoint::audio_event) return kInvalidHandle;
    if (entry->disconnected) return kernel_result(123);
    if (entry->endpoint == Endpoint::fs) return send_fs(*entry, page, size, port);
    Request request;
    if (trace_) last_request_ = "HIPC endpoint " + std::to_string(static_cast<int>(entry->endpoint));
    if (!parse(page, size, request)) return kInvalidUserBuffer;
    if (trace_) last_request_ += " command " + std::to_string(request.command);
    const bool audio_endpoint = entry->endpoint == Endpoint::audio_manager || entry->endpoint == Endpoint::audio_out;
    if (!audio_endpoint && (request.copy_process || request.input.size || request.output.size)) return kInvalidUserBuffer;
    if (request.type == kClose) {
        if (entry->endpoint == Endpoint::audio_out) entry->audio->detach();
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
        if (trace_) {
            const auto* raw = page + request.payload;
            const auto* end = std::find(raw, raw + 8, uint8_t{0});
            last_request_ += " service " + std::string(reinterpret_cast<const char*>(raw), end - raw);
            for (char& c : last_request_) {
                if (static_cast<unsigned char>(c) < 32 || static_cast<unsigned char>(c) >= 127) c = '?';
            }
        }
        uint32_t result = kernel_result(125);
        if (entry->initialized) {
            if (name == kSetName) result = open(Endpoint::set, out_handle);
            else if (name == kAudoutName) result = open(Endpoint::audio_manager, out_handle);
            else if (name == kFsName) result = open(Endpoint::fs, out_handle);
            else if (name == kTimeUser || name == kTimeMenu || name == kTimeSystem) {
                result = open(Endpoint::time, out_handle);
            }
            else result = kernel_result(121);
        }
        reply(page, size, result, out_handle);
    } else if (entry->endpoint == Endpoint::time && request.command <= 4 && !request.send_pid) {
        uint64_t out_handle = 0;
        const Endpoint kind = request.command == 2 ? Endpoint::steady_clock :
            request.command == 3 ? Endpoint::timezone : Endpoint::system_clock;
        const auto result = open(kind, out_handle);
        reply(page, size, result, out_handle);
    } else if (entry->endpoint == Endpoint::system_clock && request.command == 0 && !request.send_pid) {
        reply(page, size, 0, 0, clock_seconds<std::chrono::system_clock>(), 8);
    } else if (entry->endpoint == Endpoint::steady_clock && request.command == 0 && !request.send_pid) {
        clock_reply(page, size, 24);
        write64(page, 32, clock_seconds<std::chrono::steady_clock>());
        write64(page, 40, 0x796461657473726e); // An HNR clock-source identifier.
        write64(page, 48, 0x016e7268);
    } else if (entry->endpoint == Endpoint::timezone && !request.send_pid) {
        if (request.command == 0 && size >= 68) {
            clock_reply(page, size, 36);
            page[32] = 'U';
            page[33] = 'T';
            page[34] = 'C';
        } else if (request.command == 101 && request.payload_size >= 8) {
            constexpr uint64_t last_supported_second = 253402300799;
            const uint64_t timestamp = read64(page, request.payload);
            const auto when = static_cast<time_t>(timestamp);
            std::tm calendar{};
            if (timestamp > last_supported_second || static_cast<uint64_t>(when) != timestamp ||
                !gmtime_r(&when, &calendar)) {
                reply(page, size, (102u << 9) | 116u);
            } else {
                clock_reply(page, size, 32);
                const unsigned year = calendar.tm_year + 1900;
                page[32] = static_cast<uint8_t>(year);
                page[33] = static_cast<uint8_t>(year >> 8);
                page[34] = static_cast<uint8_t>(calendar.tm_mon + 1);
                page[35] = static_cast<uint8_t>(calendar.tm_mday);
                page[36] = static_cast<uint8_t>(calendar.tm_hour);
                page[37] = static_cast<uint8_t>(calendar.tm_min);
                page[38] = static_cast<uint8_t>(calendar.tm_sec);
                write32(page, 40, static_cast<uint32_t>(calendar.tm_wday));
                write32(page, 44, static_cast<uint32_t>(calendar.tm_yday));
                page[48] = 'U';
                page[49] = 'T';
                page[50] = 'C';
            }
        } else {
            reply(page, size, kNotImplemented);
        }
    } else if (entry->endpoint == Endpoint::set && request.command == 0 && !request.send_pid) {
        reply(page, size, 0, 0, kLanguage, 8);
    } else if (entry->endpoint == Endpoint::audio_manager && (request.command == 0 || request.command == 2)) {
        if (request.send_pid || request.input.size || request.output.size < kDeviceNameSize ||
            request.output.size > 8 * kDeviceNameSize || request.output.size % kDeviceNameSize ||
            !valid_auto(request, page, false, request.command == 2, 0)) return kInvalidUserBuffer;
        auto* output = output_buffer(port, request.output, static_cast<size_t>(request.output.size), page, size);
        if (!output) return kInvalidUserBuffer;
        std::fill_n(output, static_cast<size_t>(request.output.size), uint8_t{0});
        std::copy_n(kDeviceName, sizeof(kDeviceName), output);
        reply(page, size, 0, 0, 1, 4);
    } else if (entry->endpoint == Endpoint::audio_manager && (request.command == 1 || request.command == 3)) {
        const bool automatic = request.command == 3;
        if (!request.copy_process || request.payload_size < 16 || request.input.size != kDeviceNameSize ||
            !valid_auto(request, page, automatic, automatic, 16)) {
            return kInvalidUserBuffer;
        }
        const auto* input = port.read(request.input.address, kDeviceNameSize);
        auto* output = output_buffer(port, request.output, kDeviceNameSize, page, size);
        if (!input || !output) return kInvalidUserBuffer;
        const auto rate = read32(page, request.payload);
        const auto channels = read32(page, request.payload + 4);
        const bool rate_ok = rate == 0 || rate == kAudoutRate;
        const bool channels_ok = channels == 0 || channels == kAudoutChannels || channels == (kAudoutChannels << 16);
        if (!rate_ok || !channels_ok ||
            (*input != 0 && !std::equal(kDeviceName, kDeviceName + sizeof(kDeviceName), input))) {
            reply(page, size, kNotImplemented);
        } else {
            uint64_t out_handle = 0;
            const auto result = open(Endpoint::audio_out, out_handle);
            if (result == 0) {
                lookup(out_handle)->audio = std::make_shared<AudioStream>();
                std::fill_n(output, kDeviceNameSize, uint8_t{0});
                std::copy_n(kDeviceName, sizeof(kDeviceName), output);
            }
            reply(page, size, result, out_handle, kAudoutRate | (uint64_t(kAudoutChannels) << 32),
                  result == 0 ? 16 : 0, kPcmInt16 | (kStopped << 32));
        }
    } else if (entry->endpoint == Endpoint::audio_out && !request.send_pid) {
        auto& audio = *entry->audio;
        switch (request.command) {
            case 0:
            case 1:
            case 2:
                if (request.input.size || request.output.size) return kInvalidUserBuffer;
                if (request.command == 0) reply(page, size, 0, 0, audio.started ? 0 : kStopped, 4);
                else {
                    audio.started = request.command == 1;
                    reply(page, size, 0);
                }
                break;
            case 3:
            case 7: {
                const bool automatic = request.command == 7;
                if (request.payload_size < 8 || !valid_auto(request, page, automatic, false, 8)) {
                    return kInvalidUserBuffer;
                }
                const uint64_t tag = read64(page, request.payload);
                const auto end = audio.buffers.begin() + audio.count;
                uint32_t result = kInvalidState;
                if (audio.started && end != audio.buffers.end() &&
                    std::none_of(audio.buffers.begin(), end, [tag](const auto& item) { return item.tag == tag; })) {
                    uint64_t end_frame = 0;
                    result = append_audio(request, port, tag, end_frame);
                    if (result == 0) {
                        // Preserve the copy-completion contract of the earlier legacy slice.
                        audio.buffers[audio.count++] = {tag, automatic ? end_frame : 0};
                    }
                }
                reply(page, size, result);
                break;
            }
            case 4: {
                if (request.input.size || request.output.size) return kInvalidUserBuffer;
                uint64_t event = 0;
                const uint32_t result = open(Endpoint::audio_event, event);
                if (result == 0) lookup(event)->audio = entry->audio;
                reply(page, size, result, event, 0, 0, 0, ReplyHandle::copy);
                break;
            }
            case 5:
            case 8: {
                if (request.input.size || !valid_auto(request, page, false, request.command == 8, 0)) {
                    return kInvalidUserBuffer;
                }
                auto* released = output_buffer(port, request.output, 8, page, size);
                if (!released) return kInvalidUserBuffer;
                audio.update(port.audio_played_frames());
                const bool ready = audio.ready != 0;
                write64(released, 0, ready ? audio.buffers.front().tag : 0);
                if (ready) {
                    --audio.ready;
                    --audio.count;
                    std::move(audio.buffers.begin() + 1, audio.buffers.begin() + 1 + audio.count, audio.buffers.begin());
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
