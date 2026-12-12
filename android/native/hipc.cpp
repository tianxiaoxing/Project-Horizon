// SPDX-License-Identifier: MIT
#include "hipc.hpp"
#include <algorithm>
#include <chrono>
#include <ctime>
#include <cstring>
#include <cstddef>
#include <utility>

namespace hnr {
namespace {
constexpr size_t kSessionCapacity = 32;
constexpr uint64_t kLocalApplication = 0x0100d85ecaec9000ull;
constexpr uint64_t kLocalUser = 1;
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
    uint32_t transfer = 0;
    bool auto_input = false;
    bool auto_output = false;
    Buffer input;
    Buffer output;
    Buffer path;
    Buffer second_path;
    Buffer additional[2];
    bool domain_close = false;
    uint32_t object = 0;
    uint32_t command = 0;
    size_t data_offset = 0;
    size_t payload = 0;
    size_t payload_size = 0;
};

bool parse(const uint8_t* page, size_t size, Request& request, bool fs_domain = false, bool system = false, bool nv = false) {
    if (!page || size < 0x40) return false;
    const auto type_word = read32(page, 0);
    request.type = type_word & 0xffff;
    if (request.type == kClose) return type_word == kClose && read32(page, 4) == 0;
    if (request.type != kRequest && request.type != kControl) return false;
    const unsigned input_count = (type_word >> 20) & 15;
    const unsigned output_count = (type_word >> 24) & 15;
    const unsigned static_count = (type_word >> 16) & 15;
    if ((type_word & 0xf0000000) != 0 || input_count > 1 || output_count > (system ? 3u : 1u) || static_count > (fs_domain ? 2u : 1u) ||
        (request.type == kControl && type_word != kControl)) return false;
    const uint32_t header = read32(page, 4);
    const unsigned receive_mode = (header >> 10) & 15;
    if ((header & ~(kSpecialHeader | 0x3fffu)) != 0 || (receive_mode != 0 && receive_mode != 3)) return false;
    request.auto_input = static_count == 1 && input_count == 1;
    request.auto_output = receive_mode == 3;
    if (!system && ((static_count && !request.auto_input && !fs_domain) ||
        (request.auto_output && output_count != 1))) return false;
    const size_t words = header & 0x3ff;
    size_t data_offset = 8;
    if (header & kSpecialHeader) {
        const uint32_t special = read32(page, data_offset);
        if (request.type != kRequest) return false;
        if (nv && special == 4) {
            if (read32(page, 12) != kCurrentProcess || !read32(page, 16)) return false;
            request.transfer = read32(page, 16);
            data_offset += 12;
        } else {
            if (special != 1 && special != 3) return false;
            request.send_pid = true;
            request.copy_process = special == 3;
            data_offset += 12;
            if (request.copy_process) {
                if (read32(page, data_offset) != kCurrentProcess) return false;
                data_offset += 4;
            }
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
    for (unsigned i = 0; i < output_count; ++i) {
        auto& buffer = i == 0 ? request.output : request.additional[i-1];
        if (data_offset + 12 > size || !parse_buffer(page, data_offset, buffer, fs_domain)) return false;
        data_offset += 12;
    }
    const size_t data_end = data_offset + words * 4;
    size_t cmif = (data_offset + 15) & ~size_t(15);
    if (data_end > size || data_end < cmif + 16) return false;
    if (request.auto_output) {
        if (size - data_end < 8) return false;
        const auto descriptor = read64(page, data_end);
        if (system && !output_count) {
            request.output = {descriptor & 0xffffffffffffull, descriptor >> 48};
        } else if (descriptor) return false;
    }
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
    if (handle > UINT32_MAX) return nullptr;
    auto item = handles_.find(static_cast<uint32_t>(handle));
    return item == handles_.end() ? nullptr : &item->second;
}

uint32_t IpcSession::open(Endpoint endpoint, uint64_t& out_handle) {
    out_handle = 0;
    if (handles_.size() == kSessionCapacity || next_handle_ == 0xffff0000) return kernel_result(105);
    handles_[next_handle_].endpoint = endpoint;
    out_handle = next_handle_++;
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
    handles_.erase(static_cast<uint32_t>(handle));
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
        if (entry && entry->endpoint == Endpoint::applet_event && count == 1) return kWaitTimedOut;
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
    for (const auto& [id, entry] : handles_) {
        if (!entry.fs) continue;
        if (std::any_of(entry.fs->objects.begin(), entry.fs->objects.end(),
                        [node](const auto& item) { return item.second.node == node; })) return true;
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
            entry.fs->objects[1].kind = FsKind::proxy;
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
    if (!entry.fs || request.object == 0 ||
        request.copy_process || request.auto_input || request.auto_output) return kInvalidUserBuffer;
    auto& domain = *entry.fs;
    const auto found = domain.objects.find(request.object);
    if (found == domain.objects.end()) return kInvalidHandle;
    auto& object = found->second;
    if (request.domain_close) {
        if (object.kind == FsKind::proxy) {
            domain.objects.clear();
            domain.initialized = false;
        } else {
            domain.objects.erase(found);
        }
        domain_reply(page, size, 0);
        return 0;
    }

    const auto send = [&](uint32_t result, uint64_t value = 0, unsigned value_size = 0, uint32_t child = 0) {
        domain_reply(page, size, result, value, value_size, child);
        return 0u;
    };
    const auto add_object = [&](FsObject child) {
        if (domain.objects.size() == kSessionCapacity || !domain.next_object) return send(kernel_result(105));
        if (!child.volume) child.volume = object.volume;
        const auto id = domain.next_object++;
        domain.objects.emplace(id, std::move(child));
        return send(0, 0, 0, id);
    };
    const auto* arguments = page + request.payload;
    if (object.kind==FsKind::save_reader && request.command==0) {
        if(object.cursor || !volume_.find("/switch/EdiZon/seconfig.dat")) return send(0,0,8);
        auto* out=port.write(request.output.address,0x60);
        if(!out || request.output.size<0x60) return kInvalidUserBuffer;
        std::fill_n(out,0x60,0);
        write64(out,0,1);
        out[8]=1; out[9]=1;
        write64(out,16,kLocalUser);
        write64(out,40,kLocalApplication);
        write64(out,48,volume_.find("/switch/EdiZon/seconfig.dat")->data.size());
        ++object.cursor;
        return send(0,1,8);
    }
    if (object.kind == FsKind::proxy) {
        if(menu_ && !menu_->loader && (request.command==60 || request.command==61))
            return add_object(FsObject(FsKind::save_reader));
        if (request.input.size || request.output.size || request.path.size || request.second_path.size) return kInvalidUserBuffer;
        if (request.command == 1 && request.send_pid && request.payload_size == 8) {
            domain.initialized = true;
            return send(0);
        }
        if (request.command == 18 && domain.initialized && !request.send_pid && request.payload_size == 0) {
            const auto result = volume_.mount(port);
            FsObject mount(FsKind::filesystem);
            mount.volume = &volume_;
            return result ? send(result) : add_object(std::move(mount));
        }
        if ((request.command == 23 || request.command == 52) && domain.initialized && !request.send_pid) {
            const bool create = request.command == 23;
            if (request.payload_size != (create ? 128u : 72u)) return kInvalidUserBuffer;
            const auto* attr = arguments + (create ? 0 : 8);
            const auto id = read64(attr, 24);
            // Only the common system namespace of this NRO; account IDs, ranks and foreign owners are unsupported.
            if (!id || !std::all_of(attr, attr + 24, [](uint8_t b) { return b == 0; }) ||
                !std::all_of(attr + 32, attr + 64, [](uint8_t b) { return b == 0; })) return send(kNotImplemented);
            if (create) {
                const auto* info = arguments + 64;
                if (info[36] != 0 || read64(info, 24) || read32(info, 32) || read64(info, 16) != 0x4000)
                    return send(kNotImplemented);
                if (read64(info, 8) > kFsDataLimit) return send(fs_result(39));
            } else if (arguments[0] != 0) return send(kNotImplemented);
            auto [it, inserted] = system_saves_.try_emplace(id, id);
            auto& volume = it->second;
            const auto result = create ? volume.create_system(port, read64(arguments, 64)) : volume.mount(port);
            if (result && inserted) system_saves_.erase(it);
            if (result || create) return send(result);
            FsObject mount(FsKind::filesystem);
            mount.volume = &volume;
            return add_object(std::move(mount));
        }
        return send(kNotImplemented);
    }
    if (request.send_pid) return kInvalidUserBuffer;
    auto& volume = *object.volume;
    if (object.kind == FsKind::filesystem) {
        if (request.input.size || request.output.size ||
            (request.second_path.size && request.command != 5)) return kInvalidUserBuffer;
        if (request.command == 10) {
            if (request.path.size || request.payload_size) return kInvalidUserBuffer;
            return send(volume.commit(port));
        }
        if (request.command > 14 || request.command == 4 || request.command == 6 || request.command == 13) {
            return send(kNotImplemented);
        }
        std::string_view path;
        const auto path_result = read_fs_path(port, request.path, path);
        if (path_result) return path_result == kInvalidUserBuffer ? path_result : send(path_result);
        auto* node = volume.find(path);
        switch (request.command) {
            case 0:
                if (request.payload_size != 16 || read32(arguments, 0) != 0) return send(fs_result(6001));
                return send(volume.create(path, false, read64(arguments, 8)));
            case 1:
            case 3:
                if (request.payload_size) return kInvalidUserBuffer;
                if (node && fs_node_open(node)) return send(fs_result(7));
                return send(volume.remove(path, request.command == 3));
            case 2:
                if (request.payload_size) return kInvalidUserBuffer;
                return send(volume.create(path, true, 0));
            case 5: {
                if (request.payload_size) return kInvalidUserBuffer;
                std::string_view dest;
                const auto dest_result = read_fs_path(port, request.second_path, dest);
                if (dest_result) return dest_result == kInvalidUserBuffer ? dest_result : send(dest_result);
                if (node && fs_node_open(node)) return send(fs_result(7));
                return send(volume.rename_file(path, dest));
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
                    child.children = volume.list(path, mode);
                    return add_object(std::move(child));
                }
                if (volume.is_executable(node) && mode!=1) return send(fs_result(6005));
                if ((mode & ~7u) || (mode & 3u) == 0 || ((mode & 4u) && !(mode & 2u))) {
                    return send(fs_result(6072));
                }
                return add_object({FsKind::file, node, mode});
            }
            case 11:
            case 12:
                if (request.payload_size) return kInvalidUserBuffer;
                return node ? send(0, request.command == 11 ? volume.free_space() : volume.capacity(), 8) :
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
            const size_t limit = menu_ && reading ? 16 * 1024 * 1024 : kFsFileLimit;
            if (offset > limit || length > limit || (!reading && length > kFsFileLimit - offset) ||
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
                    volume.accessed(node);
                }
                return send(0, bytes, 8);
            }
            if ((object.mode & 2u) == 0) return send(fs_result(6203));
            if (request.output.size || request.input.size != length) return kInvalidUserBuffer;
            if (length == 0) return send(option ? volume.commit(port) : 0);
            const auto* input = port.read(request.input.address, static_cast<size_t>(length));
            if (!input) return kInvalidUserBuffer;
            if (offset + length > node.data.size()) {
                if ((object.mode & 4u) == 0) return send(fs_result(6201));
                const auto result = volume.resize(node, offset + length);
                if (result) return send(result);
            }
            std::copy_n(input, static_cast<size_t>(length), node.data.begin() + static_cast<size_t>(offset));
            volume.modified(node);
            return send(option ? volume.commit(port) : 0);
        }
        case 2:
            if (request.input.size || request.output.size || request.payload_size != 0) return kInvalidUserBuffer;
            return send(volume.commit(port));
        case 3:
            if (request.input.size || request.output.size || request.payload_size != 8) return kInvalidUserBuffer;
            return send((object.mode & 2u) ? volume.resize(node, read64(arguments, 0)) : fs_result(6203));
        case 4:
            if (request.input.size || request.output.size || request.payload_size != 0) return kInvalidUserBuffer;
            return send(0, node.data.size(), 8);
        default:
            return send(kNotImplemented);
    }
}

// Read the libnx CPU producer's Parcel. No guest Binder request reaches Android Binder.
// Only guest handles and guest addresses cross this interface. No ioctl is sent
// to the host driver. A synchronous display producer needs no transfer scratch.
uint32_t IpcSession::transfer(uint32_t length, uint64_t& handle) {
    const auto result = open(Endpoint::nv_transfer, handle);
    if (!result) lookup(handle)->transfer_size = length;
    return result;
}

uint32_t IpcSession::send_nv(Entry& entry, uint8_t* page, size_t size, IpcPort& port) {
    Request r;
    if (trace_) last_request_ = "nvdrv";
    if (!parse(page, size, r, false, false, true)) return kInvalidUserBuffer;
    if (r.type == kClose) {
        entry.disconnected = true;
        std::fill_n(page, size, uint8_t{0});
        return 0;
    }
    if (trace_) last_request_ += " command " + std::to_string(r.command);
    const auto send = [&](uint32_t result, uint64_t value = 0, unsigned bytes = 0) {
        reply(page, size, result, 0, value, bytes);
        return 0u;
    };
    if (r.type == kControl) {
        if (r.command == 3) return send(0, 0, 2);
        if ((r.command != 4 && r.command != 2) || !entry.initialized) return send(kNotImplemented);
        uint64_t handle = 0;
        const auto rc = open(Endpoint::nv, handle);
        if (!rc) lookup(handle)->initialized = true;
        reply(page, size, rc, handle);
        return 0;
    }
    const size_t padding = r.data_offset + 32 - r.payload;
    if (r.payload_size < padding || r.copy_process || (r.transfer && r.command != 3) ||
        (r.send_pid && r.command != 8)) return kInvalidUserBuffer;
    const size_t bytes = r.payload_size - padding;
    const auto* args = page + r.payload;
    if (r.command == 3) {
        auto* transfer_mem = lookup(r.transfer);
        if (entry.initialized || bytes < 4 || !transfer_mem || transfer_mem->endpoint != Endpoint::nv_transfer ||
            !transfer_mem->transfer_size || transfer_mem->transfer_size != read32(args, 0)) return send(kInvalidHandle);
        transfer_mem->transfer_size = 0;
        entry.initialized = true;
        return send(0);
    }
    if (!entry.initialized) return send(kInvalidState);
    if (r.command == 8 && bytes >= 8 && r.send_pid) return send(0);
    constexpr uint32_t map_fd = 1, ctrl_fd = 2;
    if (r.command == 0) {
        if (!r.input.size || r.input.size > 64 || r.output.size) return kInvalidUserBuffer;
        const auto* raw = port.read(r.input.address, r.input.size);
        if (!raw) return kInvalidUserBuffer;
        const std::string_view name(reinterpret_cast<const char*>(raw), r.input.size);
        if (name == "/dev/nvmap" && !nvmap_open_) {
            nvmap_open_ = true;
            return send(0, map_fd, 8);
        }
        if (name == "/dev/nvhost-ctrl" && !nvctrl_open_) {
            nvctrl_open_ = true;
            return send(0, ctrl_fd, 8);
        }
        return send(kNotImplemented);
    }
    if (bytes < 4) return kInvalidUserBuffer;
    const auto fd = read32(args, 0);
    if (r.command == 2) {
        if (fd == map_fd && nvmap_open_) {
            nvmap_open_ = false;
            maps_.clear();
        } else if (fd == ctrl_fd && nvctrl_open_) nvctrl_open_ = false;
        else return send(kInvalidHandle);
        return send(0, 0, 4);
    }
    if (r.command != 1 || fd != map_fd || !nvmap_open_) return send(kNotImplemented);
    if (bytes < 8 || !valid_auto(r, page, true, true, 8)) return kInvalidUserBuffer;
    const auto op = read32(args, 4);
    if (trace_) last_request_ += " nvmap " + std::to_string(op & 255);
    const size_t length = (op >> 16) & 0x3fff;
    if (length < 8 || length > 32 || r.input.size != length || r.output.size != length) return kInvalidUserBuffer;
    const auto* in = port.read(r.input.address, length);
    auto* out = output_buffer(port, r.output, length, page, size);
    if (!in || !out) return kInvalidUserBuffer;
    const auto first = read32(in, 0);
    if (op == 0xc0080101) { // Create
        if (!first || first > 0x2000000 || maps_.size() >= 8 || !next_map_) return send(kInvalidState);
        const auto id = next_map_++;
        maps_.emplace(id, Allocation{first, 0});
        write32(out, 0, first);
        write32(out, 4, id);
    } else {
        const auto id = op == 0xc008010e ? read32(in, 4) : first;
        const auto it = maps_.find(id);
        if (it == maps_.end()) return send(kInvalidHandle);
        auto& map = it->second;
        if (op == 0xc0200104) { // Alloc
            const auto base = read64(in, 24);
            const auto alignment = read32(in, 12);
            if (map.address || !base || (base & 4095) || !alignment || (alignment & (alignment - 1)) ||
                !port.write(base, map.size)) return kInvalidUserBuffer;
            map.address = base;
            std::memmove(out, in, length);
        } else if (op == 0xc008010e) { // GetId
            write32(out, 0, id);
            write32(out, 4, id);
        } else if (op == 0xc0180105) { // Free
            std::fill_n(out, length, uint8_t{0});
            write32(out, 0, id);
            write32(out, 16, map.size);
            maps_.erase(it);
        } else return send(kNotImplemented);
    }
    return send(0, 0, 4);
}

static const uint8_t* producer_arguments(const uint8_t* parcel, size_t length, size_t& argument_size) {
    constexpr char name[] = "android.gui.IGraphicBufferProducer";
    constexpr size_t prefix = (8 + sizeof(name) * 2 + 3) & ~size_t(3);
    if (!parcel || length < 16) return nullptr;
    const size_t offset = read32(parcel, 4), bytes = read32(parcel, 0);
    if (offset < 16 || offset > length || bytes > length - offset || bytes < prefix ||
        read32(parcel, 8) != 0 || read32(parcel, 12) != offset + bytes) return nullptr;
    const auto* data = parcel + offset;
    if (read32(data, 0) != 0x100 || read32(data, 4) != sizeof(name) - 1) return nullptr;
    for (size_t i = 0; i < sizeof(name); ++i) {
        if (data[8 + i * 2] != name[i] || data[9 + i * 2] != 0) return nullptr;
    }
    argument_size = bytes - prefix;
    return data + prefix;
}

// libnx NWindow uses one producer and up to three preallocated surfaces.
// A synchronous queue has no pending GPU fences once a frame has been consumed.
uint32_t IpcSession::produce(Display& display, uint32_t code, const uint8_t* fields, size_t bytes,
                             uint8_t* output, size_t capacity, IpcPort& port) {
    if (!display.connected || bytes < 4) return kInvalidState;
    if (capacity < 16 + 56) return kInvalidUserBuffer;
    const auto count = display.slots.size();
    const auto slot = read32(fields, 0);
    const auto width = MenuSession::width, height = MenuSession::height;
    // Build replies separately because input and output parcels can alias.
    std::array<uint8_t, 16 + 56> parcel{};
    auto* result = parcel.data() + 16;
    unsigned length = 0;
    switch (code) {
        case 14: // SetPreallocatedBuffer
            if (slot >= count || slot == display.dequeued || bytes < 8) return kInvalidState;
            if (bytes == 8 && !read32(fields, 4)) {
                display.slots[slot] = {};
                break;
            }
            if (bytes != 380 || read32(fields, 4) != 1 || read32(fields, 8) != 364 ||
                read32(fields, 12) != 0) return kInvalidUserBuffer;
            {
                const auto* gb = fields + 16;
                const auto* plane = gb + 92;
                const auto id = read32(gb, 44), offset = read32(plane, 28);
                const auto it = maps_.find(id);
                if (it == maps_.end() || !it->second.address || offset > it->second.size ||
                    MenuSession::tiled_size > it->second.size - offset) return kInvalidHandle;
                if (read32(gb, 0) != 0x47424652 || read32(gb, 4) != width || read32(gb, 8) != height ||
                    read32(gb, 12) != width || read32(gb, 16) != 1 || read32(gb, 32) || read32(gb, 36) != 81 ||
                    read32(gb, 52) != 0xdaffcaff || read32(gb, 84) != 1 || read32(plane, 0) != width ||
                    read32(plane, 4) != height || read64(plane, 8) != 0x100532120ull ||
                    read32(plane, 16) != 3 || read32(plane, 20) != MenuSession::pitch ||
                    read32(plane, 32) != 0xfe || read32(plane, 36) != 4 ||
                    read64(plane, 56) != MenuSession::tiled_size) return kNotImplemented;
                display.slots[slot] = {id, offset};
            }
            break;
        case 3: { // DequeueBuffer
            if (bytes != 20 || display.dequeued != count || read32(fields, 4) != width ||
                read32(fields, 8) != height || read32(fields, 12) != 1) return kInvalidState;
            unsigned i = display.next;
            while (!display.slots[i].map) {
                i = (i + 1) % count;
                if (i == display.next) return kInvalidState;
            }
            display.dequeued = i;
            display.next = (i + 1) % count;
            write32(result, 0, i);
            write32(result, 4, 1);
            write32(result, 8, 36); // flattened, empty NvMultiFence
            length = 56;
            break;
        }
        case 1: // RequestBuffer, producer already owns the storage
            if (bytes != 4 || slot >= count || display.dequeued != slot) return kInvalidState;
            length = 8;
            break;
        case 4: // DetachBuffer
            if (bytes != 4 || slot >= count || !display.slots[slot].map) return kInvalidState;
            if (display.dequeued == slot) display.dequeued = count;
            display.slots[slot] = {};
            length = 4;
            break;
        case 8: // CancelBuffer
            if (bytes != 48 || slot >= count || display.dequeued != slot || read32(fields, 4) != 36 ||
                read32(fields, 8) || read32(fields, 12)) return kInvalidState;
            display.dequeued = count;
            break;
        case 7: { // QueueBuffer
            if (slot >= count || display.dequeued != slot || bytes != 96 || read32(fields, 4) != 84 ||
                read32(fields, 8)) return kInvalidState;
            // No scaling crop, transform or outstanding acquire fence.
            const auto right = read32(fields, 32), bottom = read32(fields, 36);
            if (read32(fields, 24) || read32(fields, 28) ||
                ((right || bottom) && (right != width || bottom != height)) ||
                read32(fields, 44) || read32(fields, 48) || read32(fields, 60)) return kNotImplemented;
            const auto& surface = display.slots[slot];
            const auto it = maps_.find(surface.map);
            if (it == maps_.end()) return kInvalidHandle;
            const auto* data = port.read(it->second.address + surface.offset, MenuSession::tiled_size);
            if (!data || menu_->frame_pending) return kInvalidUserBuffer;
            menu_->decode_surface(data);
            menu_->frame_pending = true;
            display.dequeued = count;
            write32(result, 0, width);
            write32(result, 4, height);
            length = 20;
            break;
        }
        default: return kNotImplemented;
    }
    write32(parcel.data(), 0, length);
    write32(parcel.data(), 4, 16);
    write32(parcel.data(), 12, 16 + length);
    std::memcpy(output, parcel.data(), 16 + length);
    return 0;
}

uint32_t IpcSession::send_vi(Entry& entry, uint8_t* page, size_t size, IpcPort& port) {
    Request r;
    if (!parse(page, size, r)) return kInvalidUserBuffer;
    if (r.type == kClose) {
        entry.display.reset();
        entry.disconnected = true;
        std::fill_n(page, size, uint8_t{0});
        return 0;
    }
    if (r.type == kControl) {
        reply(page, size, r.command == 3 ? 0 : kNotImplemented, 0, 0, 2);
        return 0;
    }
    const auto endpoint = entry.endpoint;
    const char* name = endpoint == Endpoint::vi_root ? "vi:u" :
                       endpoint == Endpoint::vi_app ? "IApplicationDisplayService" : "IHOSBinderDriver";
    if (trace_) last_request_ = std::string(name) + " command " + std::to_string(r.command);
    const auto send = [&](uint32_t result, uint64_t value = 0, unsigned bytes = 0, uint64_t extra = 0) {
        reply(page, size, result, 0, value, bytes, extra);
        return 0u;
    };
    // Non-domain CMIF reserves 16 bytes for alignment in its raw data words.
    const size_t padding = r.data_offset + 32 - r.payload;
    if (r.payload_size < padding) return kInvalidUserBuffer;
    const size_t arguments = r.payload_size - padding;
    const auto* arg = page + r.payload;
    if (r.send_pid || r.copy_process) return kInvalidUserBuffer;
    const uint32_t width = menu_ && !menu_->loader ? MenuSession::width : kFrameWidthMax;
    const uint32_t height = menu_ && !menu_->loader ? MenuSession::height : kFrameHeightMax;
    const bool transaction = endpoint == Endpoint::vi_relay && (r.command == 0 || r.command == 3);
    const bool create_layer = endpoint == Endpoint::vi_app && r.command == 2030;
    if ((!transaction && (r.input.size || r.auto_input || r.auto_output)) ||
        (!transaction && !create_layer && r.output.size)) return kInvalidUserBuffer;

    if (endpoint == Endpoint::vi_root || (endpoint == Endpoint::vi_app && r.command == 100)) {
        const bool root = endpoint == Endpoint::vi_root;
        if (root && r.command != 0) return send(kNotImplemented);
        if (arguments != (root ? 4u : 0u)) return kInvalidUserBuffer;
        if (root && read32(arg, 0) != 0) return send(0xa72);
        uint64_t child = 0;
        const auto result = open(root ? Endpoint::vi_app : Endpoint::vi_relay, child);
        if (!result) lookup(child)->display = root ? std::make_shared<Display>() : entry.display;
        reply(page, size, result, child);
        return 0;
    }
    auto& display = *entry.display;
    constexpr uint32_t invalid_object = 0x272;
    if (endpoint == Endpoint::vi_app) {
        switch (r.command) {
            case 1010:
            case 1011:
                if (arguments != (r.command == 1010 ? 64u : 0u)) return kInvalidUserBuffer;
                if (r.command == 1010 && read64(arg, 0) != 0x00746c7561666544ull) return send(invalid_object);
                if (display.id) return send(kInvalidState);
                if (!next_display_id_) return send(kernel_result(105));
                display.id = next_display_id_++;
                return send(0, display.id, 8);
            case 1020:
            case 1102:
                if (arguments != 8) return kInvalidUserBuffer;
                if (!display.id || display.id != read64(arg, 0)) return send(invalid_object);
                if (r.command == 1102) return send(0, width, 16, height);
                if (display.producer) return send(kInvalidState);
                display.id = 0;
                return send(0);
            case 2030: {
                if (arguments != 16 || r.output.size < 48 || r.output.size > 256) return kInvalidUserBuffer;
                if (!display.id || read64(arg, 8) != display.id || read32(arg, 0) != 1) return send(invalid_object);
                if (display.producer || !next_display_id_) return send(kInvalidState);
                auto* parcel = output_buffer(port, r.output, r.output.size, page, size);
                if (!parcel) return kInvalidUserBuffer;
                display.producer = next_display_id_++;
                std::fill_n(parcel, 48, uint8_t{0});
                write32(parcel, 0, 32);
                write32(parcel, 4, 16);
                write32(parcel, 12, 48);
                write32(parcel, 16, 2);
                write32(parcel, 24, display.producer);
                std::copy_n("dispdrv", 8, parcel + 40);
                return send(0, display.producer, 16, 48);
            }
            case 2021: // CloseLayer
            case 2031:
                if (arguments != 8) return kInvalidUserBuffer;
                if (!display.producer || read64(arg, 0) != display.producer) return send(invalid_object);
                display.producer = 0;
                display.connected = false;
                display.references[0] = display.references[1] = 0;
                return send(0);
            case 2101:
                if (arguments != 16) return kInvalidUserBuffer;
                if (!display.producer || read64(arg, 8) != display.producer) return send(invalid_object);
                // GuestSurface always scales content to fit while preserving its aspect ratio.
                return send(read32(arg, 0) == 2 ? 0 : kNotImplemented);
            default: return send(kNotImplemented);
        }
    }
    if (arguments < 4) return kInvalidUserBuffer;
    if (!display.producer || read32(arg, 0) != display.producer) return send(invalid_object);
    if (r.command == 1) {
        if (arguments != 12) return kInvalidUserBuffer;
        const auto type = read32(arg, 8), delta = read32(arg, 4);
        if (type > 1 || (delta != 1 && delta != UINT32_MAX)) return send(invalid_object);
        auto& count = display.references[type];
        if ((delta == 1 && count == UINT32_MAX) || (delta != 1 && !count)) return send(kInvalidState);
        count += delta;
        return send(0);
    }
    if (!transaction) return send(kNotImplemented);
    if (arguments < 12 || !valid_auto(r, page, r.command == 3, r.command == 3, 12) ||
        !r.input.size || r.input.size > 0x1000 || r.output.size > 0x1000) return kInvalidUserBuffer;
    const auto code = read32(arg, 4);
    if (trace_) last_request_ += " transaction " + std::to_string(code);
    const bool connect = code == 10;
    if (!display.references[1] || read32(arg, 8) != 0) return send(kInvalidState);
    size_t field_size = 0;
    const auto* fields = producer_arguments(port.read(r.input.address, r.input.size), r.input.size, field_size);
    if (!fields) return kInvalidUserBuffer;
    if (!connect && code != 11) {
        if (!menu_ || menu_->loader) return send(kNotImplemented);
        auto* output = output_buffer(port, r.output, r.output.size, page, size);
        if (!output) return kInvalidUserBuffer;
        return send(produce(display, code, fields, field_size, output, r.output.size, port));
    }
    if (field_size != (connect ? 12u : 4u)) return kInvalidUserBuffer;
    const size_t reply_bytes = connect ? 20 : 4;
    if (r.output.size < 16 + reply_bytes) return kInvalidUserBuffer;
    const bool valid = connect ? !display.connected && read32(fields, 0) == 0 &&
        read32(fields, 4) == 2 && read32(fields, 8) <= 1 : display.connected && read32(fields, 0) == 2;
    auto* output = output_buffer(port, r.output, r.output.size, page, size);
    if (!output) return kInvalidUserBuffer;
    std::fill_n(output, 16 + reply_bytes, uint8_t{0});
    write32(output, 0, reply_bytes);
    write32(output, 4, 16);
    write32(output, 12, 16 + reply_bytes);
    if (valid) {
        display.connected = connect;
        display.slots = {};
        display.next = 0;
        display.dequeued = display.slots.size();
        if (connect) {
            connected_vi_producer_ = true;
            write32(output, 16, width);
            write32(output, 20, height);
        }
    } else {
        write32(output, 16 + reply_bytes - 4, static_cast<uint32_t>(-22));
    }
    return send(0);
}

uint8_t* IpcSession::shared_region(uint64_t handle, uint64_t size) {
    auto* entry = lookup(handle);
    if (!menu_ || !entry) return nullptr;
    if (entry->endpoint == Endpoint::hid_memory && size == menu_->hid.size()) return menu_->hid.data();
    if (entry->endpoint == Endpoint::font_memory && size == menu_->fonts.size()) return menu_->fonts.data();
    return nullptr;
}

void MenuSession::input(uint64_t buttons) {
    // libnx HidSharedMemory.npad.entries[0], FullKey, 17-slot atomic LIFO.
    auto* npad = hid.data() + 0x9a00;
    write32(npad, 0, 1);
    auto* lifo = npad + 0x28;
    const auto tail = ++sample % 17;
    auto* slot = lifo + 32 + tail * 48;
    write64(slot, 0, sample);
    write64(slot, 8, sample);
    write64(slot, 16, buttons);
    write32(slot, 40, 1);
    write64(lifo, 8, 17);
    write64(lifo, 16, tail);
    write64(lifo, 24, std::min<uint64_t>(sample, 17));
}

uint32_t IpcSession::send_menu(Entry& entry, uint8_t* page, size_t size, IpcPort& port) {
    Request r;
    const auto ep = entry.endpoint;
    const bool domain = (ep == Endpoint::applet || ep==Endpoint::offline_ssl) && entry.initialized;
    last_request_ = "service " + std::to_string(static_cast<int>(ep));
    if (!parse(page, size, r, domain, true)) return kInvalidUserBuffer;
    last_request_ += " object " + std::to_string(r.object) + " command " + std::to_string(r.command);
    const auto cmd = r.command;
    if (r.type == kClose) {
        entry.disconnected = true;
        std::fill_n(page, size, uint8_t{0});
        return 0;
    }
    if (r.type == kControl) {
        if (cmd == 0 && (ep == Endpoint::applet || ep==Endpoint::offline_ssl) && !domain) {
            entry.initialized = true;
            reply(page, size, 0, 0, 1, 4);
        } else if (ep==Endpoint::offline_ssl && (cmd==2 || cmd==4)) {
            uint64_t clone=0;
            auto result=open(ep,clone);
            if (!result) lookup(clone)->initialized=domain;
            reply(page,size,result,clone);
        } else if (cmd == 3) reply(page, size, 0, 0, 0x400, 2);
        else reply(page, size, kNotImplemented);
        return 0;
    }
    auto send = [&](uint32_t result, uint64_t value=0, unsigned bytes=0, uint32_t child=0) {
        if (domain) domain_reply(page, size, result, value, bytes, child);
        else reply(page, size, result, 0, value, bytes);
        return 0u;
    };
    auto handle = [&](Endpoint endpoint, ReplyHandle kind) {
        uint64_t h = 0;
        auto result = open(endpoint, h);
        if (domain) {
            domain_reply(page, size, result);
            if (!result) {
                write32(page, 4, kSpecialHeader | 12);
                write32(page, 8, 2);
                write32(page, 12, h);
            }
        } else reply(page, size, result, h, 0, 0, 0, kind);
        return 0u;
    };
    // A valid, closable session lets offline clients clean up. No network operations.
    if (ep==Endpoint::offline_ssl) return send(r.domain_close ? 0 : kNotImplemented);
    if (domain) {
        if (r.domain_close) return send(0);
        if (r.object == 1 && (cmd == 300 || (menu_->game() && cmd == 0)) && r.copy_process && r.send_pid) return send(0,0,0,2);
        if (r.object == 2 && (cmd <= 4 || cmd == 11 || cmd == 20 || cmd == 1000))
            return send(0,0,0,10+cmd);
        if (r.object == 10) {
            if (cmd == 0) return handle(Endpoint::applet_event, ReplyHandle::copy);
            if (cmd == 1) return send(0x680);
            if (cmd == 5 || cmd == 6 || cmd == 9) return send(0, cmd == 9, 4);
        }
        if (r.object == 11 && (cmd == 1 || cmd == 2 || (cmd >= 10 && cmd <= 12))) return send(0);
        if (menu_->game()) {
            // One visible application owns the only foreground window.
            if (r.object==12 && cmd==10) return send(0);
            if (r.object==11 && cmd==0) { // ISelfController::Exit ends the process.
                menu_->self_exit=true;
                return send(0);
            }
            if (r.object==11 && (cmd==13 || cmd==16)) return send(0);
            if (r.object==30 && cmd==40) return send(0,1,1);
        }
        if (r.object == 12 && cmd == 1) return send(0,0,8);
    }
    if (ep==Endpoint::apm && cmd==0) return handle(Endpoint::apm_session,ReplyHandle::move);
    if (ep==Endpoint::apm && cmd==1) return send(0,0,4); // Handheld mode
    if (ep==Endpoint::power && cmd==0 && menu_->battery>=0 && menu_->battery<=100)
        return send(0,menu_->battery,4);
    if(ep==Endpoint::account || ep==Endpoint::profile || ep==Endpoint::applications) {
        if(ep==Endpoint::account && cmd==5) return handle(Endpoint::profile,ReplyHandle::move);
        if(ep==Endpoint::profile && (cmd==1 || cmd==0)) {
            reply(page,size,0,0,kLocalUser,56);
            std::copy_n("HNR",4,page+56);
            return 0;
        }
        if(ep==Endpoint::account && cmd==0) return send(0,1,4);
        auto* image=volume_.find("/switch/EdiZon/EdiZon.nro");
        if (!image) return send(kNotImplemented);
        auto& data=image->data;
        if(data.size()!=14826066) return send(kNotImplemented);
        auto* aset=data.data()+0x687000;
        auto* icon=aset+56;
        constexpr size_t length=12514;
        if(ep==Endpoint::profile && cmd==10) return send(0,length,4);
        auto* out=port.write(r.output.address,r.output.size);
        if(!out || !r.output.size) return send(kNotImplemented);
        std::fill_n(out,r.output.size,0);
        if(ep==Endpoint::account && cmd==2 && r.output.size>=16) {
            write64(out,0,kLocalUser);return send(0);
        }
        if(ep==Endpoint::profile && cmd==11 && r.output.size>=length) {
            std::copy_n(icon,length,out);return send(0,length,4);
        }
        if(ep==Endpoint::applications && cmd==400 && r.output.size>=0x4000+length) {
            std::copy_n(aset+12570,0x4000,out);std::copy_n(icon,length,out+0x4000);
            return send(0,0x4000+length,4);
        }
        if(ep==Endpoint::applications && cmd==0 && r.output.size>=0x18) {
            if(read32(page,r.payload))return send(0,0,4);
            write64(out,0,kLocalApplication);return send(0,1,4);
        }
        return send(kNotImplemented);
    }
    if (ep == Endpoint::hid && r.send_pid) {
        if (cmd == 0) return handle(Endpoint::hid_resource, ReplyHandle::move);
        if (cmd == 103) {
            menu_->activated = true;
            menu_->input(0);
            return send(0);
        }
        if (cmd == 102 && r.path.size && r.path.size <= 40 && port.read(r.path.address,r.path.size)) return send(0);
        if (cmd == 11 || cmd == 100 || cmd == 128) return send(0);
    }
    if (ep == Endpoint::hid_resource && cmd == 0) return handle(Endpoint::hid_memory, ReplyHandle::copy);
    if (ep == Endpoint::settings && cmd == 23) return send(0,0,4);
    if (ep == Endpoint::set) {
        if (cmd == 0) return send(0,kLanguage,8);
        if (cmd == 3 || cmd == 6) return send(0,2,4);
        if ((cmd == 1 || cmd == 5) && r.output.size >= 16) {
            auto* out = port.write(r.output.address,16);
            if (!out) return kInvalidUserBuffer;
            write64(out,0,0x616a);
            write64(out,8,kLanguage);
            return send(0,2,4);
        }
    }
    if (ep == Endpoint::pl) {
        if (cmd == 4) return handle(Endpoint::font_memory, ReplyHandle::copy);
        if (cmd == 1) return send(0,1,4);
        if (cmd == 5 && menu_->font_size) {
            for (unsigned i=0;i<3;++i) {
                const auto& b = i == 0 ? r.output : r.additional[i-1];
                if (b.size < 8) return kInvalidUserBuffer;
                auto* p = port.write(b.address,8);
                if (!p) return kInvalidUserBuffer;
                if (menu_->keys_size) {
                    write32(p,0,i == 0 ? 5 : i == 1 ? MenuSession::keys_offset : menu_->keys_size);
                    p += 4;
                }
                write32(p,0,i == 2 ? menu_->font_size : 0);
            }
            return send(0,menu_->keys_size ? 0x200000001ull : 0x100000001ull,8);
        }
    }
    return send(kNotImplemented);
}

uint32_t IpcSession::send(uint64_t handle, uint8_t* page, size_t size, IpcPort& port) {
    auto* entry = lookup(handle);
    if (!entry) {
        if (trace_ && page && size >= 8) {
            Request rejected;
            last_request_ += " / invalid session " + std::to_string(handle);
            if (parse(page, size, rejected)) last_request_ += " command " + std::to_string(rejected.command);
            if (last_request_.size() > 250) last_request_.erase(0, last_request_.size() - 250);
        }
        return kInvalidHandle;
    }
    if (menu_ && (entry->endpoint >= Endpoint::applet || entry->endpoint == Endpoint::set))
        return send_menu(*entry, page, size, port);
    if (entry->endpoint == Endpoint::audio_event) return kInvalidHandle;
    if (entry->disconnected) return kernel_result(123);
    if (entry->endpoint == Endpoint::vi_root || entry->endpoint == Endpoint::vi_app ||
        entry->endpoint == Endpoint::vi_relay) return send_vi(*entry, page, size, port);
    if (entry->endpoint == Endpoint::nv) return send_nv(*entry, page, size, port);
    if (entry->endpoint == Endpoint::nv_transfer) return kInvalidHandle;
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
            if (menu_ && (name == 0x454174656c707061 || (menu_->game() && name==0x454f74656c707061))) result = open(Endpoint::applet, out_handle);
            else if (menu_ && menu_->game() && name==0x6d7061) result = open(Endpoint::apm, out_handle);
            else if (menu_ && name == 0x646968) result = open(Endpoint::hid, out_handle);
            else if (menu_ && name == 0x7379733a746573) result = open(Endpoint::settings, out_handle);
            else if (menu_ && name == 0x753a6c70) result = open(Endpoint::pl, out_handle);
            else if (menu_ && !menu_->loader && name == 0x6d613a736e) result = open(Endpoint::applications, out_handle);
            else if (menu_ && !menu_->loader && name == 0x75733a636361) result = open(Endpoint::account, out_handle);
            else if (menu_ && !menu_->loader && name==0x6c7373) result=open(Endpoint::offline_ssl,out_handle);
            else if (menu_ && !menu_->loader && name==0x6d7370) result=open(Endpoint::power,out_handle);
            else if (menu_ && !menu_->loader && (name == 0x767264766e || name == 0x613a767264766e))
                result = open(Endpoint::nv, out_handle); // nvdrv, nvdrv:a
            else if (name == kSetName) result = open(Endpoint::set, out_handle);
            else if (name == kAudoutName) result = open(Endpoint::audio_manager, out_handle);
            else if (name == 0x753a6976) result = open(Endpoint::vi_root, out_handle); // vi:u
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
                !(menu_ ? localtime_r(&when, &calendar) : gmtime_r(&when, &calendar))) {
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
#ifdef __ANDROID__
                if (menu_) {
                    std::fill_n(page+48,8,0);
                    if(calendar.tm_zone) std::copy_n(calendar.tm_zone,std::min<size_t>(7,std::char_traits<char>::length(calendar.tm_zone)),page+48);
                    write32(page,56,calendar.tm_isdst>0);
                    write32(page,60,static_cast<uint32_t>(calendar.tm_gmtoff));
                }
#endif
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
