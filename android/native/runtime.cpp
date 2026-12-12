// SPDX-License-Identifier: MIT
#include "runtime.hpp"
#include "hipc.hpp"
#include "relocate.hpp"
#if defined(HNR_ENABLE_COMPAT_CPU)
#include "compat_cpu.hpp"
#endif
#include <algorithm>
#include <array>
#include <cstring>
#include <new>
#include <random>
#include <stdexcept>
#include <utility>
#include <vector>
#if defined(__aarch64__) && defined(__linux__)
#include <sys/mman.h>
#include <unistd.h>
#endif

namespace hnr {
namespace {
constexpr size_t kHeaderSize = 0x80;
constexpr size_t kGuestPage = 0x1000;
constexpr size_t kMaxImage = 16 * 1024 * 1024;
constexpr size_t kImageInstructionLimit = 1024;
constexpr size_t kExecutionLimit = 4096;
constexpr size_t kNativeBlockLimit = 128;
constexpr unsigned kGuestRegisters = 16;
constexpr size_t kDebugCallLimit = 8;
constexpr size_t kFrameLimit = 16;
constexpr uint64_t kAudioNanosLimit = 2000000000;
constexpr uint64_t kPaceMax = 250000000;
constexpr uint64_t kPaceTotal = 3000000000;
constexpr uint64_t kWaitMax = 1000000000;
constexpr uint64_t kWaitSlice = 5000000;
constexpr uint64_t kGuestBase = 0x7100000000;
constexpr uint64_t kGuestTls = kGuestBase + kMaxImage + kGuestPage;
constexpr size_t kTlsMessageSize = 0x100;
constexpr size_t kTlsSize = 0x200;
constexpr uint64_t kGuestConfig = kGuestTls + kGuestPage;
constexpr uint64_t kGuestLoaderReturn = kGuestConfig + kGuestPage - 16;
constexpr uint64_t kGuestStack = kGuestConfig + kGuestPage;
constexpr size_t kStackSize = 0x40000;
constexpr uint64_t kGuestHeap = kGuestBase + 0x02000000;
constexpr size_t kHeapUnit = 0x200000;
constexpr size_t kHeapMax = 0x1000000;
// Keep the original working heap plus 8 MiB of nvdrv transfer memory,
// two 3.75 MiB surfaces and a linear canvas, rounded up to heap granularity.
constexpr size_t kDisplayHeapMax = kHeapMax + 10 * kHeapUnit;
constexpr uint64_t kAddressSpaceStart = 0x08000000;
constexpr uint64_t kAddressSpaceEnd = 0x8000000000;
constexpr uint64_t kAliasStart = 0x7200000000;
constexpr uint64_t kAliasSize = 0x04000000;
#if defined(HNR_ENABLE_COMPAT_CPU)
constexpr uint64_t kCompatReturn = kGuestHeap + kDisplayHeapMax + kGuestPage;
#endif
constexpr size_t page_align(size_t size) { return (size + kGuestPage - 1) & ~(kGuestPage - 1); }
constexpr uint32_t kCurrentThread = 0xffff8000;
constexpr uint32_t kMainThreadHandle = 0x80;
constexpr uint32_t kCurrentProcess = 0xffff8001;
constexpr char kGuestArgv[] = "hnr:/program.nro";
constexpr char kLoaderInfo[] = "HNR Homebrew loader";

enum class ConfigKey : uint32_t { end = 0, main_thread = 1, argv = 5, syscall_hints = 6, applet = 7, process = 10 };
constexpr uint32_t kNroMagic = 0x304f524e;
constexpr uint32_t kModMagic = 0x30444f4d;

enum class Svc : uint16_t {
    set_heap_size = 1,
    set_memory_permission = 2,
    set_memory_attribute = 3,
    query_memory = 6,
    exit_process = 7,
    sleep_thread = 0x0b,
    thread_priority = 0x0c,
    processor_number = 0x10,
    close_handle = 0x16,
    reset_signal = 0x17,
    wait_synchronization = 0x18,
    connect_named_port = 0x1f,
    send_with_tls = 0x21,
    send_with_user_buffer = 0x22,
    process_id = 0x24,
    thread_id = 0x25,
    break_process = 0x26,
    output_debug_string = 0x27,
    get_info = 0x29,
    hnr_frame = 0x7f02,
    hnr_input = 0x7f03,
    hnr_audio = 0x7f04,
    hnr_wait_button = 0x7f05
};
struct Layout {
    size_t entry = 0, text_end = 0, ro_begin = 0, ro_end = 0,
        data_begin = 0, memory_end = 0, mod0 = 0, file_size = 0;
};
enum class Kind { alu, address, memory, stack, tls, service, branch, call, conditional, branch_register };
struct Instruction {
    Kind kind;
    uint32_t code;
    size_t target = 0;
};
struct Block { std::vector<uint32_t> instructions; };

class GuestMemory {
public:
    GuestMemory(const uint8_t* image, const Layout& layout, bool portable, bool display)
        : image_(image), layout_(layout), portable_(portable),
          data_((portable ? page_align(layout.memory_end) : layout.memory_end) - layout.data_begin),
          heap_(portable ? (display ? kDisplayHeapMax : kHeapMax) : 0) {
        std::copy(image + layout.data_begin, image + layout.file_size, data_.begin());
#if defined(HNR_ENABLE_COMPAT_CPU)
        if (portable_) {
            protections_.resize(page_align(layout.memory_end) / kGuestPage);
            permission_locks_.resize(protections_.size());
            for (size_t i = 0; i < protections_.size(); ++i) protections_[i] = maximum_permission(i);
        }
#endif
    }

    const uint8_t* read(uint64_t address, size_t count) const {
#if defined(HNR_ENABLE_COMPAT_CPU)
        if (!permits(address, count, cpu_read)) return nullptr;
#endif
        const auto ro = kGuestBase + layout_.ro_begin;
        if (covers(address, count, ro, layout_.ro_end - layout_.ro_begin)) {
            return image_ + (address - kGuestBase);
        }
        if (portable_ && covers(address, count, kGuestBase, layout_.ro_begin)) {
            return image_ + (address - kGuestBase);
        }
        if (covers(address, count, kGuestConfig, portable_ ? kGuestPage : kConfigSize)) {
            return config_.data() + (address - kGuestConfig);
        }
        return writable(address, count);
    }

    void init_config(uint64_t syscall_hints, MenuSession* menu) {
        struct Entry { ConfigKey key; uint64_t first; uint64_t second; };
        constexpr size_t entry_size = 24;
        constexpr size_t argv_offset = 6 * entry_size;
        constexpr size_t info_offset = argv_offset + sizeof(kGuestArgv);
        constexpr uint64_t no_applet = UINT64_MAX - 1;
        const Entry entries[] = {
            {ConfigKey::main_thread, portable_ ? kMainThreadHandle : kCurrentThread, 0},
            {ConfigKey::process, kCurrentProcess, 0},
            {ConfigKey::argv, 0, kGuestConfig + argv_offset},
            {ConfigKey::syscall_hints, syscall_hints, 0},
            {ConfigKey::applet, no_applet, 0},
            {ConfigKey::end, kGuestConfig + info_offset, sizeof(kLoaderInfo)}
        };
        static_assert(sizeof(entries) / sizeof(Entry) * entry_size == argv_offset);
        static_assert(info_offset + sizeof(kLoaderInfo) <= kConfigSize);
        size_t pos = 0;
        for (const auto& entry : entries) {
            store_config(pos, static_cast<uint32_t>(entry.key), 4);
            store_config(pos + 8, entry.first, 8);
            store_config(pos + 16, entry.second, 8);
            pos += entry_size;
        }
        if (menu) {
            store_config(4 * entry_size + 8, 3, 8); // AppletType_OverlayApplet
            store_config(5 * entry_size, 2, 4); // NextLoadPath
            store_config(5 * entry_size + 8, MenuSession::next_load, 8);
            store_config(5 * entry_size + 16, MenuSession::next_load + 1024, 8);
            store_config(6 * entry_size, 0, 4);
            store_config(6 * entry_size + 8, kGuestConfig + 208, 8);
            store_config(6 * entry_size + 16, sizeof(kLoaderInfo), 8);
            store_config(2 * entry_size + 16, kGuestConfig + 176, 8);
            const char* path = menu->loader ? "sdmc:/hbmenu.nro" : "sdmc:/switch/EdiZon/EdiZon.nro";
            std::copy_n(path, strlen(path)+1, config_.begin() + 176);
            std::copy_n(kLoaderInfo, sizeof(kLoaderInfo), config_.begin() + 208);
            return;
        }
        std::copy_n(kGuestArgv, sizeof(kGuestArgv), config_.begin() + argv_offset);
        std::copy_n(kLoaderInfo, sizeof(kLoaderInfo), config_.begin() + info_offset);
    }

    uint8_t* write(uint64_t address, size_t count) {
#if defined(HNR_ENABLE_COMPAT_CPU)
        if (!permits(address, count, cpu_write)) return nullptr;
#endif
        return writable(address, count);
    }

    void apply(const RelativeFixup& fixup) {
        auto* bytes = data_.data() + (fixup.destination - layout_.data_begin);
        const uint64_t value = kGuestBase + fixup.image_offset;
        for (size_t i = 0; i < 8; ++i) bytes[i] = static_cast<uint8_t>(value >> (i * 8));
    }

    uint32_t resize_heap(uint64_t size) {
        if ((size & (kHeapUnit - 1)) != 0) return kernel_result(101);
        if (size > heap_limit()) return kernel_result(104);
        if (portable_) {
            if (size > heap_size_) std::fill(heap_.begin() + heap_size_, heap_.begin() + size, uint8_t{0});
        } else {
            try {
                heap_.resize(static_cast<size_t>(size));
            } catch (const std::bad_alloc&) {
                return kernel_result(104);
            }
        }
        heap_size_ = static_cast<size_t>(size);
        return 0;
    }

    size_t heap_limit() const { return portable_ ? heap_.size() : kHeapMax; }
    size_t heap_size() const { return heap_size_; }

    void query(uint64_t address, uint8_t* out) const {
        struct Region { uint64_t base, size; uint32_t type, access; };
        const Region regions[] = {
            {kGuestBase, layout_.ro_begin, 3, 5},
            {kGuestBase + layout_.ro_begin, layout_.ro_end - layout_.ro_begin, 3, 1},
            {kGuestBase + layout_.data_begin, data_.size(), 4, 3},
            {kGuestTls, kGuestPage, 12, 3},
            {kGuestConfig, kGuestPage, 5, 1},
            {kGuestStack, kStackSize, 11, 3},
            {kGuestHeap, heap_size_, 5, 3}
        };
        Region found{0, kAddressSpaceEnd, 0, 0};
        uint32_t attributes = 0;
        for (const auto& region : regions) {
            if (address >= region.base && address - region.base < region.size) {
                found = region;
#if defined(HNR_ENABLE_COMPAT_CPU)
                if (portable_ && address - kGuestBase < data_.size() + layout_.data_begin) {
                    const size_t page = (address - kGuestBase) / kGuestPage;
                    const size_t first = (region.base - kGuestBase) / kGuestPage;
                    const size_t last = first + region.size / kGuestPage;
                    size_t start = page, end = page + 1;
                    const auto permission = protections_[page];
                    const auto locked = permission_locks_[page];
                    const auto same = [&](size_t i) {
                        return protections_[i] == permission && permission_locks_[i] == locked;
                    };
                    while (start > first && same(start - 1)) --start;
                    while (end < last && same(end)) ++end;
                    if (locked) attributes = 16;
                    found = {kGuestBase + start * kGuestPage, (end - start) * kGuestPage, region.type, permission};
                }
#endif
                break;
            }
            if (region.base > address) {
                found.size = region.base - found.base;
                break;
            }
            found.base = region.base + region.size;
            found.size = kAddressSpaceEnd - found.base;
        }
        if (address >= kAddressSpaceEnd) found = {kAddressSpaceEnd, UINT64_MAX - kAddressSpaceEnd + 1, 0x10, 0};
        std::fill_n(out, 40, uint8_t{0});
        const auto put = [out](size_t offset, uint64_t value, unsigned bytes) {
            for (unsigned i = 0; i < bytes; ++i) out[offset + i] = static_cast<uint8_t>(value >> (i * 8));
        };
        put(0, found.base, 8);
        put(8, found.size, 8);
        put(16, found.type, 4);
        put(20, attributes, 4);
        put(24, found.access, 4);
    }

#if defined(HNR_ENABLE_COMPAT_CPU)
    uint32_t protect(uint64_t address, uint64_t size, uint64_t permission) {
        if (!portable_) return kernel_result(33);
        if (size == 0 || ((address | size) & (kGuestPage - 1))) return kernel_result(101);
        if (address < kGuestBase || address - kGuestBase >= protections_.size() * kGuestPage ||
            size > protections_.size() * kGuestPage - (address - kGuestBase)) return kernel_result(102);
        if (permission != 0 && permission != 1 && permission != 3 && permission != 5) return kernel_result(108);
        const size_t first = (address - kGuestBase) / kGuestPage;
        const size_t end = first + size / kGuestPage;
        for (size_t i = first; i < end; ++i) {
            if ((permission & ~maximum_permission(i)) != 0 ||
                (permission_locks_[i] && permission != protections_[i])) return kernel_result(108);
        }
        std::fill(protections_.begin() + first, protections_.begin() + end, static_cast<uint8_t>(permission));
        pending_protection_ = CpuProtection{address, static_cast<size_t>(size), static_cast<unsigned>(permission)};
        return 0;
    }

    uint32_t lock_permissions(uint64_t address, uint64_t size, uint64_t mask, uint64_t value) {
        if (!portable_) return kernel_result(33);
        if (mask != 16 || value != 16) return kernel_result(116);
        if (size == 0 || ((address | size) & (kGuestPage - 1))) return kernel_result(101);
        if (address < kGuestBase || address - kGuestBase >= protections_.size() * kGuestPage ||
            size > protections_.size() * kGuestPage - (address - kGuestBase)) return kernel_result(102);
        const size_t first = (address - kGuestBase) / kGuestPage;
        std::fill_n(permission_locks_.begin() + first, size / kGuestPage, uint8_t{1});
        return 0;
    }

    std::optional<CpuProtection> take_protection() {
        return std::exchange(pending_protection_, std::nullopt);
    }

    std::vector<CpuRegion> cpu_regions() {
        return {
            {kGuestBase, layout_.ro_begin, cpu_read | cpu_execute, image_},
            {kGuestBase + layout_.ro_begin, layout_.ro_end - layout_.ro_begin, cpu_read, image_ + layout_.ro_begin},
            {kGuestBase + layout_.data_begin, data_.size(), cpu_read | cpu_write, nullptr, data_.data()},
            {kGuestTls, kGuestPage, cpu_read | cpu_write, nullptr, tls_.data()},
            {kGuestConfig, kGuestPage, cpu_read, nullptr, config_.data()},
            {kGuestStack, kStackSize, cpu_read | cpu_write, nullptr, stack_.data()},
            {kGuestHeap, heap_.size(), 0, nullptr, heap_.data()},
            {kCompatReturn, kGuestPage, cpu_read | cpu_execute}
        };
    }
#endif

    size_t used_memory() const { return layout_.memory_end + kStackSize + kTlsSize + kConfigSize + heap_size_; }
    size_t total_memory() const { return layout_.memory_end + kStackSize + kTlsSize + kConfigSize + heap_limit() + kHeapUnit; }

private:
    static constexpr size_t kConfigSize = 0x100;

    void store_config(size_t position, uint64_t value, size_t width) {
        for (size_t i = 0; i < width; ++i) config_[position + i] = static_cast<uint8_t>(value >> (i * 8));
    }

    static bool covers(uint64_t addr, size_t count, uint64_t start, size_t size) {
        return addr >= start && addr - start < size && count <= size - (addr - start);
    }

    template<typename Self>
    static auto locate(Self& self, uint64_t address, size_t count) -> decltype(self.data_.data()) {
        const auto data_start = kGuestBase + self.layout_.data_begin;
        if (covers(address, count, data_start, self.data_.size())) return self.data_.data() + (address - data_start);
        if (covers(address, count, kGuestTls, self.portable_ ? kGuestPage : kTlsSize)) return self.tls_.data() + (address - kGuestTls);
        if (covers(address, count, kGuestStack, self.stack_.size())) return self.stack_.data() + (address - kGuestStack);
        if (covers(address, count, kGuestHeap, self.heap_size_)) return self.heap_.data() + (address - kGuestHeap);
        return nullptr;
    }

    const uint8_t* writable(uint64_t address, size_t count) const { return locate(*this, address, count); }
    uint8_t* writable(uint64_t address, size_t count) { return locate(*this, address, count); }
    const uint8_t* image_;
    Layout layout_;
    bool portable_;
    size_t heap_size_ = 0;
    std::vector<uint8_t> data_, heap_;
#if defined(HNR_ENABLE_COMPAT_CPU)
    std::vector<uint8_t> protections_, permission_locks_;
    std::optional<CpuProtection> pending_protection_;

    unsigned maximum_permission(size_t page) const {
        const size_t offset = page * kGuestPage;
        if (offset < layout_.ro_begin) return cpu_read | cpu_execute;
        if (offset < layout_.data_begin) return cpu_read;
        return cpu_read | cpu_write;
    }

    bool permits(uint64_t address, size_t count, unsigned permission) const {
        if (!portable_ || address - kGuestBase >= protections_.size() * kGuestPage) return true;
        const size_t offset = address - kGuestBase;
        if (count > protections_.size() * kGuestPage - offset) return false;
        const size_t first = offset / kGuestPage;
        const size_t last = (offset + (count ? count - 1 : 0)) / kGuestPage;
        for (size_t i = first; i <= last; ++i) {
            if ((protections_[i] & permission) == 0) return false;
        }
        return true;
    }
#endif
    alignas(kGuestPage) std::array<uint8_t, kGuestPage> tls_{};
    alignas(kGuestPage) std::array<uint8_t, kGuestPage> config_{};
    std::vector<uint8_t> stack_ = std::vector<uint8_t>(kStackSize);
};
class RuntimeIpcPort final : public IpcPort {
public:
    RuntimeIpcPort(GuestMemory& memory, SessionPort* session) : memory_(memory), session_(session) {}

    const uint8_t* read(uint64_t address, size_t size) const override { return memory_.read(address, size); }
    uint8_t* write(uint64_t address, size_t size) override { return memory_.write(address, size); }
    bool audio(const PcmBlock& samples, unsigned rate, unsigned channels, uint64_t& end_frame) override {
        const uint64_t frames = samples.size() / channels;
        const auto nanos = (frames * 1000000000 + rate - 1) / rate;
        if (!session_ || session_->stopped() || nanos > kAudioNanosLimit - audio_nanos_ ||
            (audio_frames_ && (audio_rate_ != rate || audio_channels_ != channels)) ||
            !session_->audio(samples, rate, channels)) return false;
        audio_rate_ = rate;
        audio_channels_ = channels;
        audio_nanos_ += nanos;
        audio_frames_ += frames;
        end_frame = audio_frames_;
        return true;
    }

    bool read_volume(uint64_t key, std::vector<uint8_t>& image) override { return session_ && session_->read_volume(key, image); }
    bool commit_volume(uint64_t key, const std::vector<uint8_t>& image) override { return session_ && session_->commit_volume(key, image); }

    uint64_t audio_played_frames() override {
        return session_ ? std::min(audio_frames_, session_->audio_played_frames()) : 0;
    }

private:
    GuestMemory& memory_;
    SessionPort* session_;
    uint64_t audio_nanos_ = 0;
    uint64_t audio_frames_ = 0;
    unsigned audio_rate_ = 0;
    unsigned audio_channels_ = 0;
};

using Registers = std::array<uint64_t, kGuestRegisters>;
struct Cpu {
    Registers regs{};
    uint64_t link = kGuestLoaderReturn;
    uint64_t sp = kGuestStack + kStackSize;
};

uint32_t word(const uint8_t* bytes, size_t offset) {
    const auto* p = bytes + offset;
    return uint32_t(p[0]) | uint32_t(p[1]) << 8 | uint32_t(p[2]) << 16 | uint32_t(p[3]) << 24;
}

bool is_movz(uint32_t code) { return (code & 0xff800000) == 0xd2800000; }
bool is_movk(uint32_t code) { return (code & 0xff800000) == 0xf2800000; }
bool is_add(uint32_t code) { return (code & 0xff800000) == 0x91000000; }
bool is_sub(uint32_t code) { return (code & 0xff800000) == 0xd1000000; }
bool is_eor(uint32_t code) { return (code & 0xffe0fc00) == 0xca000000; }
bool is_orr(uint32_t code) { return (code & 0xffe0fc00) == 0xaa000000; }
bool is_ubfm(uint32_t code) { return (code & 0xffc00000) == 0xd3400000; }
bool is_adr(uint32_t code) { return (code & 0x9f000000) == 0x10000000; }
bool is_svc(uint32_t code) { return (code & 0xffe0001f) == 0xd4000001; }
bool supported_service(Svc service) {
    switch (service) {
        case Svc::set_heap_size:
        case Svc::set_memory_permission:
        case Svc::set_memory_attribute:
        case Svc::query_memory:
        case Svc::exit_process:
        case Svc::sleep_thread:
        case Svc::thread_priority:
        case Svc::processor_number:
        case Svc::process_id:
        case Svc::thread_id:
        case Svc::break_process:
        case Svc::close_handle:
        case Svc::reset_signal:
        case Svc::wait_synchronization:
        case Svc::connect_named_port:
        case Svc::send_with_tls:
        case Svc::send_with_user_buffer:
        case Svc::output_debug_string:
        case Svc::get_info:
        case Svc::hnr_frame:
        case Svc::hnr_input:
        case Svc::hnr_wait_button:
        case Svc::hnr_audio: return true;
    }
    return false;
}

uint64_t syscall_hints() {
    uint64_t mask = 0;
    for (unsigned i = 0; i < 64; ++i) {
        if (supported_service(static_cast<Svc>(i))) mask |= uint64_t(1) << i;
    }
    return mask;
}

bool allowed_alu(uint32_t code) {
    if ((code & 31) >= kGuestRegisters) return false;
    if (is_movz(code) || is_movk(code)) return true;
    if (((code >> 5) & 31) >= kGuestRegisters) return false;
    if (is_eor(code) || is_orr(code)) return ((code >> 16) & 31) < kGuestRegisters;
    return is_add(code) || is_sub(code) || is_ubfm(code);
}

bool valid_assets(const uint8_t* base, size_t size) {
    constexpr size_t header_size = 56;
    if (size < header_size || word(base, 0) != 0x54455341 || word(base, 4) != 0) return false;
    for (size_t i = 8; i < header_size; i += 16) {
        const uint64_t offset = word(base, i) | (uint64_t(word(base, i + 4)) << 32);
        const uint64_t length = word(base, i + 8) | (uint64_t(word(base, i + 12)) << 32);
        if (length && (offset < header_size || offset > size || length > size - offset)) return false;
    }
    return true;
}

Fault read_layout(const uint8_t* image, size_t size, Layout& layout, bool portable = false) {
    if (!image || size < kHeaderSize || size > kMaxImage ||
        word(image, 0x10) != kNroMagic || word(image, 0x14) != 0 || word(image, 0x1c) != 0) return Fault::image;
    const size_t file_size = word(image, 0x18);
    if (file_size < kHeaderSize || file_size > size ||
        (file_size != size && (!portable || !valid_assets(image + file_size, size - file_size)))) return Fault::image;
    layout.file_size = file_size;
    size_t end = 0;
    for (size_t field = 0x20; field < 0x38; field += 8) {
        size_t begin = word(image, field);
        size_t length = word(image, field + 4);
        if (begin != end || length == 0 || ((begin | length) & (kGuestPage - 1)) ||
            length > file_size - begin) return Fault::segment;
        end = begin + length;
        if (field == 0x20) layout.text_end = end;
        if (field == 0x28) {
            layout.ro_begin = begin;
            layout.ro_end = end;
        }
        if (field == 0x30) layout.data_begin = begin;
    }
    const size_t bss = word(image, 0x38);
    if (end != file_size || bss > kMaxImage - end) return Fault::segment;
    layout.memory_end = end + bss;
    const size_t mod0 = word(image, 4);
    if (mod0 < kHeaderSize || (mod0 & 3) || mod0 >= layout.ro_end) return Fault::mod0;
    const size_t mod0_region_end = mod0 < layout.text_end ? layout.text_end : layout.ro_end;
    if (mod0_region_end - mod0 < 28 || word(image, mod0) != kModMagic) return Fault::mod0;
    layout.mod0 = mod0;

    const uint32_t branch = word(image, 0);
    if ((branch & 0xfe000000) != 0x14000000) return Fault::entry;
    layout.entry = size_t(branch & 0x01ffffff) * 4;
    if (portable) {
        return layout.entry >= kHeaderSize && layout.entry < layout.text_end ? Fault::none : Fault::entry;
    }
    if (mod0 < layout.text_end) {
        layout.text_end = mod0;
    } else {
        // The read-only section may contain MOD0 while the text segment is page-padded.
        while (layout.text_end > layout.entry && word(image, layout.text_end - 4) == 0) {
            layout.text_end -= 4;
        }
    }
    return layout.entry >= kHeaderSize && layout.entry < layout.text_end ? Fault::none : Fault::entry;
}

int64_t sign_extend(uint32_t bits, unsigned width) {
    return int64_t(bits) - ((bits & (1u << (width - 1))) ? int64_t(1) << width : 0);
}

bool valid_pc(int64_t pc, const Layout& layout) {
    return pc >= static_cast<int64_t>(layout.entry) &&
        pc < static_cast<int64_t>(layout.text_end) && (pc & 3) == 0;
}

Fault decode(const uint8_t* image, const Layout& layout, std::vector<Instruction>& program) {
    const size_t count = (layout.text_end - layout.entry) / 4;
    if (count > kImageInstructionLimit) return Fault::budget;
    for (size_t pc = layout.entry; pc < layout.text_end; pc += 4) {
        const uint32_t code = word(image, pc);
        const unsigned rd = code & 31;
        const unsigned rn = (code >> 5) & 31;
        Instruction op{Kind::alu, code};
        if (is_svc(code)) {
            const auto service = static_cast<Svc>((code >> 5) & 0xffff);
            if (!supported_service(service)) return Fault::syscall;
            op.kind = Kind::service;
        } else if (is_adr(code)) {
            const uint32_t bits = (((code >> 5) & 0x7ffff) << 2) | ((code >> 29) & 3);
            const int64_t target = int64_t(pc) + sign_extend(bits, 21);
            if (rd >= kGuestRegisters || target < 0 || uint64_t(target) >= layout.memory_end) return Fault::instruction;
            op = {Kind::address, code, static_cast<size_t>(target)};
        } else if ((code & 0x3f800000) == 0x39000000) {
            if ((rd >= kGuestRegisters && rd != 30 && rd != 31) || (rn >= kGuestRegisters && rn != 31)) return Fault::instruction;
            op.kind = Kind::memory;
        } else if ((code & 0xffffffe0) == 0xd53bd060) {
            if (rd >= kGuestRegisters) return Fault::instruction;
            op.kind = Kind::tls;
        } else if ((is_add(code) || is_sub(code)) && (rd == 31 || rn == 31)) {
            if ((rd >= kGuestRegisters && rd != 31) || (rn >= kGuestRegisters && rn != 31)) return Fault::instruction;
            op.kind = Kind::stack;
        } else if ((code & 0x7c000000) == 0x14000000) {
            const int64_t target = int64_t(pc) + sign_extend(code & 0x03ffffff, 26) * 4;
            if (!valid_pc(target, layout)) return Fault::entry;
            op = {code >> 31 ? Kind::call : Kind::branch, code, static_cast<size_t>(target)};
        } else if ((code & 0x7e000000) == 0x34000000) {
            const int64_t target = int64_t(pc) + sign_extend((code >> 5) & 0x7ffff, 19) * 4;
            if (rd >= kGuestRegisters) return Fault::instruction;
            if (!valid_pc(target, layout)) return Fault::entry;
            op = {Kind::conditional, code, static_cast<size_t>(target)};
        } else if ((code & 0xfffffc1f) == 0xd61f0000 || (code & 0xfffffc1f) == 0xd65f0000) {
            if (rn >= kGuestRegisters && rn != 30) return Fault::instruction;
            op.kind = Kind::branch_register;
        } else if (!allowed_alu(code)) {
            return Fault::instruction;
        }
        program.push_back(op);
    }
    return Fault::none;
}

void interpret(const Block& block, Registers& regs) {
    for (uint32_t code : block.instructions) {
        const uint32_t rd = code & 31;
        if (is_movz(code) || is_movk(code)) {
            const uint32_t shift = ((code >> 21) & 3) * 16;
            const uint64_t value = uint64_t((code >> 5) & 0xffff) << shift;
            regs[rd] = is_movz(code) ? value : (regs[rd] & ~(uint64_t(0xffff) << shift)) | value;
        } else if (is_eor(code) || is_orr(code)) {
            const uint64_t left = regs[(code >> 5) & 31];
            const uint64_t right = regs[(code >> 16) & 31];
            regs[rd] = is_eor(code) ? left ^ right : left | right;
        } else if (is_ubfm(code)) {
            const uint64_t source = regs[(code >> 5) & 31];
            const unsigned rotate = (code >> 16) & 63;
            const unsigned end = (code >> 10) & 63;
            if (rotate <= end) {
                regs[rd] = (source >> rotate) & (UINT64_MAX >> (63 - end + rotate));
            } else {
                regs[rd] = (source & (UINT64_MAX >> (63 - end))) << (64 - rotate);
            }
        } else {
            const uint64_t base = regs[(code >> 5) & 31];
            const uint64_t immediate = uint64_t((code >> 10) & 0xfff) << ((code & (1U << 22)) ? 12 : 0);
            regs[rd] = is_add(code) ? base + immediate : base - immediate;
        }
    }
}

#if defined(__aarch64__) && defined(__linux__)
void transfer_registers(std::vector<uint32_t>& words, uint32_t opcode) {
    // X16 holds the host register-bank pointer and is excluded from guest instructions.
    for (uint32_t first = 0; first < kGuestRegisters; first += 2) {
        words.push_back(opcode | (first << 15) | ((first + 1) << 10) | (16 << 5) | first);
    }
}
#endif

Fault execute_arm64(const Block& block, Registers& regs) {
#if defined(__aarch64__) && defined(__linux__)
    if (block.instructions.empty()) return Fault::none;
    std::vector<uint32_t> words;
    words.reserve(block.instructions.size() + kGuestRegisters + 2);
    words.push_back(0xaa0003f0); // MOV X16, X0: save the host pointer argument.
    transfer_registers(words, 0xa9400000); // LDP: restore guest registers.
    words.insert(words.end(), block.instructions.begin(), block.instructions.end());
    transfer_registers(words, 0xa9000000); // STP: save guest registers.
    words.push_back(0xd65f03c0); // RET to HNR. The original SVC is never emitted.

    const long page_size = sysconf(_SC_PAGESIZE);
    const size_t code_bytes = words.size() * sizeof(uint32_t);
    if (page_size <= 0 || code_bytes > static_cast<size_t>(page_size)) return Fault::map;
    const size_t page = static_cast<size_t>(page_size);
    void* code = mmap(nullptr, page, PROT_READ | PROT_WRITE, MAP_PRIVATE | MAP_ANONYMOUS, -1, 0);
    if (code == MAP_FAILED) return Fault::map;
    std::memcpy(code, words.data(), code_bytes);
    auto* begin = static_cast<char*>(code);
    __builtin___clear_cache(begin, begin + code_bytes);
    if (mprotect(code, page, PROT_READ | PROT_EXEC) != 0) {
        munmap(code, page);
        return Fault::protect;
    }
    reinterpret_cast<void (*)(uint64_t*)>(code)(regs.data());
    munmap(code, page);
    return Fault::none;
#else
    (void)block;
    (void)regs;
    return Fault::protect;
#endif
}

Fault access_memory(GuestMemory& memory, uint32_t code, Cpu& cpu) {
    const unsigned rt = code & 31;
    const unsigned rn = (code >> 5) & 31;
    const size_t width = size_t(1) << (code >> 30);
    const uint64_t base = rn == 31 ? cpu.sp : cpu.regs[rn];
    const uint64_t offset = ((code >> 10) & 0xfff) * width;
    if (base > UINT64_MAX - offset) return Fault::guest_memory;
    const uint64_t address = base + offset;

    if ((code & (1u << 22)) != 0) {
        const auto* bytes = memory.read(address, width);
        if (!bytes) return Fault::guest_memory;
        uint64_t value = 0;
        for (size_t i = 0; i < width; ++i) value |= uint64_t(bytes[i]) << (i * 8);
        if (rt == 30) cpu.link = value;
        else if (rt != 31) cpu.regs[rt] = value;
    } else {
        auto* bytes = memory.write(address, width);
        if (!bytes) return Fault::guest_memory;
        const uint64_t value = rt == 31 ? 0 : rt == 30 ? cpu.link : cpu.regs[rt];
        for (size_t i = 0; i < width; ++i) bytes[i] = static_cast<uint8_t>(value >> (i * 8));
    }
    return Fault::none;
}

Fault move_stack(uint32_t code, Cpu& cpu) {
    const unsigned rd = code & 31;
    const unsigned rn = (code >> 5) & 31;
    const uint64_t base = rn == 31 ? cpu.sp : cpu.regs[rn];
    const uint64_t amount = uint64_t((code >> 10) & 0xfff) << ((code & (1u << 22)) ? 12 : 0);
    const uint64_t value = is_add(code) ? base + amount : base - amount;
    if (rd == 31) {
        if (value < kGuestStack || value > kGuestStack + kStackSize || (value & 15)) return Fault::guest_memory;
        cpu.sp = value;
    } else {
        cpu.regs[rd] = value;
    }
    return Fault::none;
}

Fault output_debug(GuestMemory& memory, Registers& regs, std::string& output) {
    const uint64_t count = regs[1];
    if (count > kDebugLimit - output.size()) return Fault::debug_quota;
    if (count != 0) {
        const auto* start = memory.read(regs[0], static_cast<size_t>(count));
        if (!start) return Fault::debug_range;
        output.append(reinterpret_cast<const char*>(start), static_cast<size_t>(count));
    }
    regs[0] = 0;
    return Fault::none;
}

void connect_named_port(GuestMemory& memory, IpcSession& ipc, Registers& regs) {
    const auto* name = memory.read(regs[1], 4);
    if (!name) {
        regs[0] = kernel_result(102);
        regs[1] = 0;
        return;
    }
    regs[0] = ipc.connect(std::string_view(reinterpret_cast<const char*>(name), name[3] == 0 ? 3 : 4), regs[1]);
}

void send_request(GuestMemory& memory, IpcSession& ipc, IpcPort& port, Registers& regs) {
    if (regs[1] != IpcSession::page_size) {
        regs[0] = kernel_result(101);
        return;
    }
    const uint64_t address = regs[0];
    auto* page = (address & (IpcSession::page_size - 1)) == 0
        ? memory.write(address, IpcSession::page_size) : nullptr;
    regs[0] = page ? ipc.send(regs[2], page, IpcSession::page_size, port) : kernel_result(115);
}

Fault wait_synchronization(const GuestMemory& memory, IpcSession& ipc, RuntimeIpcPort& ipc_port,
                           SessionPort* session, uint64_t& paced, Registers& regs) {
    const uint64_t address = regs[1];
    const uint64_t count = regs[2];
    regs[1] = UINT64_MAX;
    std::array<uint64_t, 8> handles{};
    if (count == 0 || count > handles.size()) {
        regs[0] = kernel_result(119);
        return Fault::none;
    }
    const auto* data = memory.read(address, static_cast<size_t>(count) * 4);
    if (!data || (address & 3)) {
        regs[0] = kernel_result(115);
        return Fault::none;
    }
    for (size_t i = 0; i < count; ++i) handles[i] = word(data, i * 4);
    uint64_t delay = std::min({regs[3], kWaitMax, kPaceTotal - paced});
    regs[0] = ipc.poll_events(handles.data(), static_cast<size_t>(count), ipc_port, regs[1]);
    while (regs[0] == kWaitTimedOut && delay && session) {
        if (session->stopped()) return Fault::stopped;
        const uint64_t slice = std::min(delay, kWaitSlice);
        session->pace(slice);
        if (session->stopped()) return Fault::stopped;
        delay -= slice;
        paced += slice;
        regs[0] = ipc.poll_events(handles.data(), static_cast<size_t>(count), ipc_port, regs[1]);
    }
    return Fault::none;
}

void get_info(const GuestMemory& memory, Registers& regs) {
    const auto type = regs[1];
    regs[1] = 0;
    if (regs[2] != kCurrentProcess && !(type == 11 && regs[2] == 0)) {
        regs[0] = kernel_result(114);
        return;
    }
    if (type == 11 && regs[3] < 4) {
        try {
            std::random_device source;
            regs[1] = (uint64_t(source()) << 32) | source();
            regs[0] = 0;
        } catch (const std::runtime_error&) {
            regs[0] = kernel_result(125);
        }
        return;
    }
    if (regs[3] != 0) {
        regs[0] = kernel_result(120);
        return;
    }
    regs[0] = 0;
    switch (type) {
        case 0: regs[1] = 1; break;
        case 1: regs[1] = uint64_t{1} << 44; break;
        case 2: regs[1] = kAliasStart; break;
        case 3: regs[1] = kAliasSize; break;
        case 4: regs[1] = kGuestHeap; break;
        case 5: regs[1] = memory.heap_limit(); break;
        case 6: regs[1] = memory.total_memory(); break;
        case 7: regs[1] = memory.used_memory(); break;
        case 8: break; // The guest is not being debugged.
        case 12: regs[1] = kAddressSpaceStart; break;
        case 13: regs[1] = kAddressSpaceEnd - kAddressSpaceStart; break;
        case 14: regs[1] = kGuestStack; break;
        case 15: regs[1] = kStackSize; break;
        case 21: regs[1] = memory.total_memory(); break;
        case 22: regs[1] = memory.used_memory(); break;
        case 23: // This runtime enters homebrew without an applet.
        case 24: // No additional guest threads are available.
        case 28: break;
        default: regs[0] = kernel_result(120); break;
    }
}
}

const char* fault_name(Fault fault) {
    switch (fault) {
        case Fault::none: return "OK";
        case Fault::image: return "NATIVE_NRO_FORMAT";
        case Fault::segment: return "NATIVE_NRO_SEGMENT";
        case Fault::mod0: return "NATIVE_NRO_MOD0";
        case Fault::entry: return "NATIVE_NRO_ENTRY";
        case Fault::instruction: return "NATIVE_INSTRUCTION_UNSUPPORTED";
        case Fault::syscall: return "NATIVE_SVC_UNSUPPORTED";
        case Fault::budget: return "NATIVE_BUDGET_EXHAUSTED";
        case Fault::map: return "NATIVE_MAP";
        case Fault::protect: return "NATIVE_RX_UNAVAILABLE";
        case Fault::debug_range: return "NATIVE_DEBUG_RANGE";
        case Fault::debug_quota: return "NATIVE_DEBUG_QUOTA";
        case Fault::guest_memory: return "NATIVE_MEMORY_RANGE";
        case Fault::relocation: return "NATIVE_NRO_RELOCATION";
        case Fault::stopped: return "STOPPED";
        case Fault::pacing: return "NATIVE_PACING_LIMIT";
        case Fault::guest_break: return "NATIVE_GUEST_BREAK";
    }
    return "NATIVE_FAULT";
}

namespace {
Fault prepare_nro(const uint8_t* image, size_t size, Layout& layout,
                  std::vector<Instruction>& program, std::vector<RelativeFixup>& fixups) {
    auto fault = read_layout(image, size, layout);
    if (fault != Fault::none) return fault;
    fault = decode(image, layout, program);
    if (fault != Fault::none) return fault;
    const RelocationLayout relocations{layout.mod0, layout.ro_begin, layout.data_begin, size, layout.memory_end};
    return read_relative_fixups(image, relocations, fixups) ? Fault::none : Fault::relocation;
}
}

Fault inspect_nro(const uint8_t* image, size_t size) {
    Layout layout;
    std::vector<Instruction> program;
    std::vector<RelativeFixup> fixups;
    return prepare_nro(image, size, layout, program, fixups);
}

Fault inspect_compat_nro(const uint8_t* image, size_t size) {
#if defined(HNR_ENABLE_COMPAT_CPU)
    Layout layout;
    return read_layout(image, size, layout, true);
#else
    (void)image;
    (void)size;
    return Fault::instruction;
#endif
}

Fault run_nro(const uint8_t* image, size_t size, Engine engine, SessionResult& result,
              uint32_t buttons, SessionPort* port, MenuSession* menu) {
    result = {};
    Layout layout;
    std::vector<Instruction> program;
    std::vector<RelativeFixup> fixups;
    const bool portable = engine == Engine::compatibility;
#if !defined(HNR_ENABLE_COMPAT_CPU)
    if (portable) return Fault::instruction;
#endif
    Fault fault = Fault::none;
    if (menu && menu->game()) {
        const size_t ro=menu->ro_start, data=menu->data_start;
        if (!portable || !image || menu->loader || menu->system_entry || size>kMaxImage ||
            ((ro | data) & (kGuestPage-1)) || ro>=data || data>=size ||
            menu->bss_size>kMaxImage-size) return Fault::image;
        // NSO is entered at the beginning of text, with a process thread handle.
        layout={0,ro,ro,data,data,size+menu->bss_size,0,size};
    } else if (menu && menu->system_entry) {
        // ExeFS NSO entry uses the process ABI. HorizonPackage verifies the three
        // LZ4 sections and the exact nx-hbloader build before this call.
        if (!portable || size!=0x12000 || word(image,0)!=0x14000020 ||
            word(image,4)!=0xf0 || word(image,0xf0)!=kModMagic) return Fault::image;
        layout={0x80,0xb000,0xb000,0xe000,0xe000,0x1b000,0xf0,size};
    } else {
        fault = portable ? read_layout(image, size, layout, true) : prepare_nro(image, size, layout, program, fixups);
    }
    if (fault != Fault::none) return fault;
    GuestMemory memory(image, layout, portable, menu && !menu->loader);
    memory.init_config(syscall_hints(), menu);
    for (const auto& fixup : fixups) memory.apply(fixup);
    IpcSession ipc(portable, menu);
    RuntimeIpcPort ipc_port(memory, port);
    if (menu && !ipc.mount_menu(image, size, ipc_port)) return Fault::map;
    Cpu cpu;
    auto& registers = cpu.regs;
    registers[0] = kGuestConfig;
    registers[1] = UINT64_MAX;
    if (menu && (menu->system_entry || menu->game())) {
        registers[0]=0;
        registers[1]=kMainThreadHandle;
    }
    std::string output;
    std::optional<GraphicsFrame> frame;
    const auto finish = [&]() {
        if (port && port->stopped()) return Fault::stopped;
        result.exit_value = static_cast<uint32_t>(registers[0]);
        result.debug_output = std::move(output);
        result.frame = std::move(frame);
        return Fault::none;
    };
    size_t debug_calls = 0;
    size_t frames = 0;
    uint64_t paced = 0;
    bool exited = false;
    [[maybe_unused]] bool waiting_for_button = false;
    const auto dispatch = [&](unsigned number) -> Fault {
        const auto svc = static_cast<Svc>(number);
        if (number == 0x15 && menu && !menu->loader) { // CreateTransferMemory for nvdrv
            const auto base = registers[1], length = registers[2];
            if (!length || length > 0x800000 || ((base | length) & 4095) || registers[3] ||
                base - kGuestHeap > memory.heap_size() || length > memory.heap_size() - (base - kGuestHeap)) {
                registers[0] = kernel_result(102);
            } else {
                registers[0] = ipc.transfer(static_cast<uint32_t>(length), registers[1]);
            }
            return Fault::none;
        }
        if (!supported_service(svc)) return Fault::syscall;
        switch (svc) {
            case Svc::set_memory_permission:
#if defined(HNR_ENABLE_COMPAT_CPU)
                registers[0] = memory.protect(registers[0], registers[1], registers[2]);
#else
                registers[0] = kernel_result(33);
#endif
                break;
            case Svc::set_memory_attribute:
#if defined(HNR_ENABLE_COMPAT_CPU)
                registers[0] = memory.lock_permissions(registers[0], registers[1], registers[2], registers[3]);
#else
                registers[0] = kernel_result(33);
#endif
                break;
            case Svc::query_memory: {
                auto* memory_info = memory.write(registers[0], 40);
                if (!memory_info) {
                    registers[0] = kernel_result(115);
                } else {
                    memory.query(registers[2], memory_info);
                    registers[0] = 0;
                    registers[1] = 0;
                }
                break;
            }
            case Svc::thread_priority:
                registers[0] = (registers[1] == kCurrentThread || registers[1] == kMainThreadHandle) ? 0 : kernel_result(114);
                registers[1] = registers[0] == 0 ? 44 : 0;
                break;
            case Svc::processor_number:
                registers[0] = 0;
                break;
            case Svc::process_id:
            case Svc::thread_id: {
                const uint64_t handle = svc == Svc::process_id ? kCurrentProcess : kCurrentThread;
                registers[0] = (registers[1] == handle || (svc == Svc::thread_id && registers[1] == kMainThreadHandle)) ? 0 : kernel_result(114);
                registers[1] = registers[0] == 0 ? 1 : 0;
                break;
            }
            case Svc::break_process:
                if ((registers[0] & 0x80000000) == 0) {
                    result.diagnostic = "Guest Break reason " + std::to_string(registers[0]);
                    const auto* details = registers[2] == 4 ? memory.read(registers[1], 4) : nullptr;
                    if (details) result.diagnostic += " / Horizon result " + std::to_string(word(details, 0));
                    if (!ipc.last_request().empty()) result.diagnostic += " / last " + ipc.last_request();
                    return Fault::guest_break;
                }
                break;

            case Svc::set_heap_size:
                registers[0] = memory.resize_heap(registers[1]);
                registers[1] = registers[0] == 0 ? kGuestHeap : 0;
                break;
            case Svc::get_info:
                if (menu && (!menu->loader || menu->system_entry) && registers[1] == 15 && registers[2] == kCurrentProcess) {
                    registers[0]=0;
                    registers[1]=0xe00000;
                } else get_info(memory, registers);
                break;
            case Svc::sleep_thread: {
                const auto delay = registers[0];
                if (delay > kPaceMax || delay > kPaceTotal - paced) return Fault::pacing;
                paced += delay;
                if (port) {
                    if (port->stopped()) return Fault::stopped;
                    port->pace(delay);
                    if (port->stopped()) return Fault::stopped;
                }
                break;
            }
            case Svc::hnr_wait_button:
                if (!portable || !port) return Fault::syscall;
                waiting_for_button = true;
                break;
            case Svc::hnr_input:
                registers[0] = (port ? port->input() : buttons) & kInputMask;
                break;
            case Svc::hnr_frame: {
                constexpr size_t max_frame_bytes = 20 + 16 * 20;
                const uint64_t count = registers[1];
                if (frames == kFrameLimit) {
                    registers[0] = kernel_result(125);
                    break;
                }
                GraphicsFrame candidate;
                if (count > max_frame_bytes || !parse_graphics_frame(
                        memory.read(registers[0], static_cast<size_t>(count)),
                        static_cast<size_t>(count), candidate)) {
                    registers[0] = kernel_result(115);
                    break;
                }
                if (port && port->stopped()) return Fault::stopped;
                if (port && !port->present(candidate)) {
                    registers[0] = kernel_result(125);
                    break;
                }
                ++frames;
                frame = std::move(candidate);
                registers[0] = 0;
                break;
            }
            case Svc::hnr_audio: {
                const uint64_t count = registers[1];
                PcmBlock pcm;
                if (count > kAudioPacketMax || !parse_pcm(
                        memory.read(registers[0], static_cast<size_t>(count)), static_cast<size_t>(count), pcm)) {
                    registers[0] = kernel_result(115);
                    break;
                }
                if (port && port->stopped()) return Fault::stopped;
                uint64_t end_frame = 0;
                registers[0] = ipc_port.audio(pcm, kPcmRate, 1, end_frame) ? 0 : kernel_result(125);
                break;
            }
            case Svc::exit_process:
                exited = true;
                return finish();
            case Svc::output_debug_string:
                if (menu && menu->game() && (debug_calls>=kDebugCallLimit ||
                        registers[1]>kDebugLimit-output.size())) {
                    // Diagnostic capacity must not end a long-running game.
                    registers[0]=kernel_result(125);
                    break;
                }
                if (++debug_calls > kDebugCallLimit) return Fault::debug_quota;
                fault = output_debug(memory, registers, output);
                if (fault != Fault::none) return fault;
                break;
            case Svc::connect_named_port:
                connect_named_port(memory, ipc, registers);
                break;
            case Svc::send_with_tls:
                registers[0] = ipc.send(registers[0], memory.write(kGuestTls, kTlsMessageSize), kTlsMessageSize, ipc_port);
                if (menu && menu->self_exit) {
                    exited=true;
                    return finish();
                }
                break;
            case Svc::send_with_user_buffer:
                send_request(memory, ipc, ipc_port, registers);
                break;
            case Svc::reset_signal:
                registers[0] = ipc.reset_signal(registers[0], ipc_port);
                break;
            case Svc::wait_synchronization:
                fault = wait_synchronization(memory, ipc, ipc_port, port, paced, registers);
                if (fault != Fault::none) return fault;
                break;
            case Svc::close_handle:
                registers[0] = ipc.close(registers[0]);
                break;
        }
        return Fault::none;
    };
#if defined(HNR_ENABLE_COMPAT_CPU)
    if (portable) {
        CpuExecution execution{kGuestBase + layout.entry, kGuestStack + kStackSize, kGuestTls, kCompatReturn,
                               kGuestHeap, registers, dispatch,
                               [&] { return memory.heap_size(); },
                               [&] { return memory.take_protection(); },
                               [&] { return port && port->stopped(); },
                               [&] { return exited; }, result.diagnostic, waiting_for_button,
                               [&] {
                                   const int key = port->wait_button();
                                   if (port->stopped()) return Fault::stopped;
                                   if (key <= 0 || (static_cast<unsigned>(key) & ~kInputMask)) return Fault::syscall;
                                   registers[0] = static_cast<unsigned>(key);
                                   waiting_for_button = false;
                                   frames = 0;
                                   return Fault::none;
                               }, menu, [&](uint64_t h, uint64_t n) { return ipc.shared_region(h, n); }};
        auto regions = memory.cpu_regions();
        if (menu && menu->loader) {
            regions.push_back({MenuSession::surface, menu->framebuffer.size(), cpu_read | cpu_write,
                               nullptr, menu->framebuffer.data()});
            regions.push_back({MenuSession::next_load, menu->launch.size(), cpu_read | cpu_write,
                               nullptr, menu->launch.data()});
        }
        fault = run_compat_cpu(regions, execution);
        if (fault==Fault::none && menu && !menu->loader && !ipc.commit_application(ipc_port)) return Fault::guest_memory;
        if (fault != Fault::none && menu) result.diagnostic += " / " + ipc.last_request();
        if (fault != Fault::none && ipc.connected_vi_producer()) result.diagnostic += " / VI producer connected";
        if (fault != Fault::none || exited) return fault;
        return finish();
    }
#endif

    size_t steps = 0;
    size_t next_poll = 0;
    size_t pc = layout.entry;
    Block block;
    while (steps < kExecutionLimit) {
        if (port && steps >= next_poll) {
            if (port->stopped()) return Fault::stopped;
            next_poll = steps + 64;
        }
        if (!valid_pc(static_cast<int64_t>(pc), layout)) return Fault::entry;
        auto index = (pc - layout.entry) / 4;
        const auto& op = program[index];
        if (op.kind == Kind::alu) {
            block.instructions.clear();
            while (index < program.size() && program[index].kind == Kind::alu &&
                   steps < kExecutionLimit && block.instructions.size() < kNativeBlockLimit) {
                block.instructions.push_back(program[index++].code);
                pc += 4;
                ++steps;
            }
            if (engine == Engine::arm64) {
                fault = execute_arm64(block, registers);
                if (fault != Fault::none) return fault;
            } else {
                interpret(block, registers);
            }
            continue;
        }

        ++steps;
        pc += 4;
        const auto rd = op.code & 31;
        switch (op.kind) {
            case Kind::alu: return Fault::instruction;
            case Kind::address:
                registers[rd] = kGuestBase + op.target;
                continue;
            case Kind::memory:
                fault = access_memory(memory, op.code, cpu);
                if (fault != Fault::none) return fault;
                continue;
            case Kind::tls:
                registers[rd] = kGuestTls;
                continue;
            case Kind::stack:
                fault = move_stack(op.code, cpu);
                if (fault != Fault::none) return fault;
                continue;
            case Kind::call:
                cpu.link = kGuestBase + pc;
                [[fallthrough]];
            case Kind::branch:
                pc = op.target;
                continue;
            case Kind::conditional: {
                const uint64_t value = (op.code >> 31) ? registers[rd] : static_cast<uint32_t>(registers[rd]);
                const bool nonzero = (op.code & (1u << 24)) != 0;
                if ((value != 0) == nonzero) pc = op.target;
                continue;
            }
            case Kind::branch_register: {
                const unsigned rn = (op.code >> 5) & 31;
                const uint64_t target = rn == 30 ? cpu.link : registers[rn];
                if (target == kGuestLoaderReturn) return finish();
                if (target < kGuestBase || target - kGuestBase >= layout.text_end ||
                    !valid_pc(static_cast<int64_t>(target - kGuestBase), layout)) return Fault::entry;
                pc = static_cast<size_t>(target - kGuestBase);
                continue;
            }
            case Kind::service:
                break;
        }

        fault = dispatch((op.code >> 5) & 0xffff);
        if (fault != Fault::none || exited) return fault;
    }
    return Fault::budget;
}
}
