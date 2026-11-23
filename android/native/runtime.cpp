// SPDX-License-Identifier: MIT
#include "runtime.hpp"
#include "hipc.hpp"
#include "relocate.hpp"
#include <algorithm>
#include <array>
#include <cstring>
#include <new>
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
constexpr size_t kStackSize = 0x4000;
constexpr uint64_t kGuestHeap = kGuestBase + 0x02000000;
constexpr size_t kHeapUnit = 0x200000;
constexpr size_t kHeapMax = 0x1000000;
constexpr uint32_t kCurrentThread = 0xffff8000;
constexpr uint32_t kCurrentProcess = 0xffff8001;
constexpr char kGuestArgv[] = "hnr:/program.nro";
constexpr char kLoaderInfo[] = "HNR Homebrew loader";

enum class ConfigKey : uint32_t { end = 0, main_thread = 1, argv = 5, syscall_hints = 6, applet = 7, process = 10 };
constexpr uint32_t kNroMagic = 0x304f524e;
constexpr uint32_t kModMagic = 0x30444f4d;

enum class Svc : uint16_t {
    set_heap_size = 1,
    exit_process = 7,
    sleep_thread = 0x0b,
    close_handle = 0x16,
    reset_signal = 0x17,
    wait_synchronization = 0x18,
    connect_named_port = 0x1f,
    send_with_tls = 0x21,
    send_with_user_buffer = 0x22,
    output_debug_string = 0x27,
    get_info = 0x29,
    hnr_frame = 0x7f02,
    hnr_input = 0x7f03,
    hnr_audio = 0x7f04
};
struct Layout {
    size_t entry = 0, text_end = 0, ro_begin = 0, ro_end = 0,
        data_begin = 0, memory_end = 0, mod0 = 0;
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
    GuestMemory(const uint8_t* image, size_t size, const Layout& layout)
        : image_(image), layout_(layout), data_(layout.memory_end - layout.data_begin) {
        std::copy(image + layout.data_begin, image + size, data_.begin());
    }

    const uint8_t* read(uint64_t address, size_t count) const {
        const auto ro = kGuestBase + layout_.ro_begin;
        if (covers(address, count, ro, layout_.ro_end - layout_.ro_begin)) {
            return image_ + (address - kGuestBase);
        }
        if (covers(address, count, kGuestConfig, config_.size())) {
            return config_.data() + (address - kGuestConfig);
        }
        return writable(address, count);
    }

    void init_config(uint64_t syscall_hints) {
        struct Entry { ConfigKey key; uint64_t first; uint64_t second; };
        constexpr size_t entry_size = 24;
        constexpr size_t argv_offset = 6 * entry_size;
        constexpr size_t info_offset = argv_offset + sizeof(kGuestArgv);
        constexpr uint64_t no_applet = UINT64_MAX - 1;
        const Entry entries[] = {
            {ConfigKey::main_thread, kCurrentThread, 0},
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
        std::copy_n(kGuestArgv, sizeof(kGuestArgv), config_.begin() + argv_offset);
        std::copy_n(kLoaderInfo, sizeof(kLoaderInfo), config_.begin() + info_offset);
    }

    uint8_t* write(uint64_t address, size_t count) { return writable(address, count); }

    void apply(const RelativeFixup& fixup) {
        auto* bytes = data_.data() + (fixup.destination - layout_.data_begin);
        const uint64_t value = kGuestBase + fixup.image_offset;
        for (size_t i = 0; i < 8; ++i) bytes[i] = static_cast<uint8_t>(value >> (i * 8));
    }

    uint32_t resize_heap(uint64_t size) {
        if ((size & (kHeapUnit - 1)) != 0) return kernel_result(101);
        if (size > kHeapMax) return kernel_result(104);
        try {
            heap_.resize(static_cast<size_t>(size));
        } catch (const std::bad_alloc&) {
            return kernel_result(104);
        }
        return 0;
    }

    size_t used_memory() const { return layout_.memory_end + kStackSize + kTlsSize + kConfigSize + heap_.size(); }
    size_t total_memory() const { return layout_.memory_end + kStackSize + kTlsSize + kConfigSize + kHeapMax + kHeapUnit; }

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
        if (covers(address, count, kGuestTls, self.tls_.size())) return self.tls_.data() + (address - kGuestTls);
        if (covers(address, count, kGuestStack, self.stack_.size())) return self.stack_.data() + (address - kGuestStack);
        if (covers(address, count, kGuestHeap, self.heap_.size())) return self.heap_.data() + (address - kGuestHeap);
        return nullptr;
    }

    const uint8_t* writable(uint64_t address, size_t count) const { return locate(*this, address, count); }
    uint8_t* writable(uint64_t address, size_t count) { return locate(*this, address, count); }
    const uint8_t* image_;
    Layout layout_;
    std::vector<uint8_t> data_, heap_;
    std::array<uint8_t, kTlsSize> tls_{};
    std::array<uint8_t, kConfigSize> config_{};
    std::array<uint8_t, kStackSize> stack_{};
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

    bool read_volume(std::vector<uint8_t>& image) override { return session_ && session_->read_volume(image); }
    bool commit_volume(const std::vector<uint8_t>& image) override { return session_ && session_->commit_volume(image); }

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
        case Svc::exit_process:
        case Svc::sleep_thread:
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

Fault read_layout(const uint8_t* image, size_t size, Layout& layout) {
    if (!image || size < kHeaderSize || size > kMaxImage ||
        word(image, 0x10) != kNroMagic || word(image, 0x14) != 0 ||
        word(image, 0x18) != size || word(image, 0x1c) != 0) return Fault::image;
    size_t end = 0;
    for (size_t field = 0x20; field < 0x38; field += 8) {
        size_t begin = word(image, field);
        size_t length = word(image, field + 4);
        if (begin != end || length == 0 || ((begin | length) & (kGuestPage - 1)) ||
            length > size - begin) return Fault::segment;
        end = begin + length;
        if (field == 0x20) layout.text_end = end;
        if (field == 0x28) {
            layout.ro_begin = begin;
            layout.ro_end = end;
        }
        if (field == 0x30) layout.data_begin = begin;
    }
    const size_t bss = word(image, 0x38);
    if (end != size || bss > kMaxImage - end) return Fault::segment;
    layout.memory_end = end + bss;
    const size_t mod0 = word(image, 4);
    if (mod0 < kHeaderSize || (mod0 & 3) || mod0 >= layout.ro_end) return Fault::mod0;
    const size_t mod0_region_end = mod0 < layout.text_end ? layout.text_end : layout.ro_end;
    if (mod0_region_end - mod0 < 28 || word(image, mod0) != kModMagic) return Fault::mod0;
    layout.mod0 = mod0;

    const uint32_t branch = word(image, 0);
    if ((branch & 0xfe000000) != 0x14000000) return Fault::entry;
    layout.entry = size_t(branch & 0x01ffffff) * 4;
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
    if (regs[2] != kCurrentProcess) {
        regs[0] = kernel_result(114);
        return;
    }
    if (regs[3] != 0) {
        regs[0] = kernel_result(120);
        return;
    }
    regs[0] = 0;
    switch (type) {
        case 4: regs[1] = kGuestHeap; break;
        case 5: regs[1] = kHeapMax; break;
        case 6: regs[1] = memory.total_memory(); break;
        case 7: regs[1] = memory.used_memory(); break;
        case 14: regs[1] = kGuestStack; break;
        case 15: regs[1] = kStackSize; break;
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

Fault run_nro(const uint8_t* image, size_t size, Engine engine, SessionResult& result,
              uint32_t buttons, SessionPort* port) {
    result = {};
    Layout layout;
    std::vector<Instruction> program;
    std::vector<RelativeFixup> fixups;
    auto fault = prepare_nro(image, size, layout, program, fixups);
    if (fault != Fault::none) return fault;
    GuestMemory memory(image, size, layout);
    memory.init_config(syscall_hints());
    for (const auto& fixup : fixups) memory.apply(fixup);
    IpcSession ipc;
    RuntimeIpcPort ipc_port(memory, port);
    Cpu cpu;
    auto& registers = cpu.regs;
    registers[0] = kGuestConfig;
    registers[1] = UINT64_MAX;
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

        switch (static_cast<Svc>((op.code >> 5) & 0xffff)) {
            case Svc::set_heap_size:
                registers[0] = memory.resize_heap(registers[1]);
                registers[1] = registers[0] == 0 ? kGuestHeap : 0;
                break;
            case Svc::get_info:
                get_info(memory, registers);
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
                return finish();
            case Svc::output_debug_string:
                if (++debug_calls > kDebugCallLimit) return Fault::debug_quota;
                fault = output_debug(memory, registers, output);
                if (fault != Fault::none) return fault;
                break;
            case Svc::connect_named_port:
                connect_named_port(memory, ipc, registers);
                break;
            case Svc::send_with_tls:
                registers[0] = ipc.send(registers[0], memory.write(kGuestTls, kTlsMessageSize), kTlsMessageSize, ipc_port);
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
    }
    return Fault::budget;
}
}
