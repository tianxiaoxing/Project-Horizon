// SPDX-License-Identifier: MIT
#include "runtime.hpp"
#include "hipc.hpp"
#include <algorithm>
#include <array>
#include <cstring>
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
constexpr size_t kInstructionLimit = 128;
constexpr size_t kDebugCallLimit = 8;
constexpr uint64_t kGuestBase = 0x7100000000;
constexpr uint32_t kNroMagic = 0x304f524e;
constexpr uint32_t kModMagic = 0x30444f4d;

enum class Svc : uint16_t {
    exit_process = 7,
    close_handle = 0x16,
    connect_named_port = 0x1f,
    send_with_user_buffer = 0x22,
    output_debug_string = 0x27
};
struct Layout {
    size_t entry = 0, text_end = 0, ro_begin = 0, ro_end = 0,
        data_begin = 0, memory_end = 0;
};
enum class Boundary { service, load_word };
struct Block {
    std::vector<uint32_t> instructions;
    Boundary boundary;
    uint32_t operand;
};

class GuestMemory {
public:
    GuestMemory(const uint8_t* image, size_t size, const Layout& layout)
        : image_(image), layout_(layout), data_(layout.memory_end - layout.data_begin) {
        std::copy(image + layout.data_begin, image + size, data_.begin());
    }

    const uint8_t* read(uint64_t address, size_t count) const {
        if (covers(address, count, layout_.ro_begin, layout_.ro_end)) return image_ + (address - kGuestBase);
        return covers(address, count, layout_.data_begin, layout_.memory_end)
            ? data_.data() + (address - kGuestBase - layout_.data_begin) : nullptr;
    }

    uint8_t* write(uint64_t address, size_t count) {
        return covers(address, count, layout_.data_begin, layout_.memory_end)
            ? data_.data() + (address - kGuestBase - layout_.data_begin) : nullptr;
    }

private:
    static bool covers(uint64_t addr, size_t count, size_t begin, size_t end) {
        return addr >= kGuestBase + begin && addr < kGuestBase + end && count <= kGuestBase + end - addr;
    }
    const uint8_t* image_;
    Layout layout_;
    std::vector<uint8_t> data_;
};
using Registers = std::array<uint64_t, 8>;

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
bool is_adr(uint32_t code) { return (code & 0x9f000000) == 0x10000000; }
bool is_svc(uint32_t code) { return (code & 0xffe0001f) == 0xd4000001; }
bool is_load_word(uint32_t code) { return (code & 0xffc00000) == 0xb9400000; }

bool supported_service(Svc service) {
    switch (service) {
        case Svc::exit_process:
        case Svc::close_handle:
        case Svc::connect_named_port:
        case Svc::send_with_user_buffer:
        case Svc::output_debug_string: return true;
    }
    return false;
}

bool allowed_alu(uint32_t code) {
    if ((code & 31) > 7) return false;
    if (is_movz(code) || is_movk(code)) return true;
    if (((code >> 5) & 31) > 7) return false;
    if (is_eor(code) || is_orr(code)) return ((code >> 16) & 31) <= 7;
    return is_add(code) || is_sub(code);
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
    size_t mod0 = word(image, 4);
    if (mod0 < kHeaderSize || (mod0 & 3) || mod0 > layout.text_end - 28 ||
        word(image, mod0) != kModMagic) return Fault::mod0;
    uint32_t branch = word(image, 0);
    if ((branch & 0xfe000000) != 0x14000000) return Fault::entry;
    layout.entry = size_t(branch & 0x01ffffff) * 4;
    if (layout.entry < kHeaderSize || layout.entry >= mod0) return Fault::entry;
    layout.text_end = mod0;
    return Fault::none;
}

// The compiled block lives at a host address. Preserve ADR's guest address
// instead of applying the guest PC offset to the host mapping.
bool lower_adr(uint32_t code, size_t pc, size_t image_size, std::vector<uint32_t>& instructions) {
    const uint32_t reg = code & 31;
    if (reg > 7) return false;
    const uint32_t bits = (((code >> 5) & 0x7ffff) << 2) | ((code >> 29) & 3);
    const int64_t relative = int64_t(bits) - ((bits & 0x100000) ? 0x200000 : 0);
    const int64_t target = int64_t(pc) + relative;
    if (target < 0 || uint64_t(target) >= image_size) return false;
    const uint64_t address = kGuestBase + uint64_t(target);
    instructions.push_back(0xd2800000 | (uint32_t(address & 0xffff) << 5) | reg);
    for (uint32_t half = 1; half < 4; ++half) {
        const auto part = uint32_t((address >> (half * 16)) & 0xffff);
        if (part) instructions.push_back(0xf2800000 | (half << 21) | (part << 5) | reg);
    }
    return true;
}

Fault compile(const uint8_t* image, const Layout& layout, std::vector<Block>& blocks) {
    std::vector<uint32_t> instructions;
    size_t debug_calls = 0;
    size_t pc = layout.entry;
    for (size_t step = 0; step < kInstructionLimit; ++step, pc += 4) {
        if (pc >= layout.text_end) return Fault::entry;
        const uint32_t code = word(image, pc);
        if (is_svc(code)) {
            const auto service = static_cast<Svc>((code >> 5) & 0xffff);
            if (!supported_service(service)) return Fault::syscall;
            blocks.push_back({std::move(instructions), Boundary::service, static_cast<uint32_t>(service)});
            if (service == Svc::exit_process) return Fault::none;
            if (service == Svc::output_debug_string && ++debug_calls > kDebugCallLimit) return Fault::debug_quota;
            instructions.clear();
        } else if (is_load_word(code)) {
            if ((code & 31) > 7 || ((code >> 5) & 31) > 7) return Fault::instruction;
            blocks.push_back({std::move(instructions), Boundary::load_word, code});
            instructions.clear();
        } else if (is_adr(code)) {
            if (!lower_adr(code, pc, layout.memory_end, instructions)) return Fault::instruction;
        } else {
            if (!allowed_alu(code)) return Fault::instruction;
            instructions.push_back(code);
        }
    }
    return Fault::budget;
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
        } else {
            const uint64_t base = regs[(code >> 5) & 31];
            const uint64_t immediate = uint64_t((code >> 10) & 0xfff) << ((code & (1U << 22)) ? 12 : 0);
            regs[rd] = is_add(code) ? base + immediate : base - immediate;
        }
    }
}

#if defined(__aarch64__) && defined(__linux__)
void transfer_registers(std::vector<uint32_t>& words, uint32_t opcode) {
    // X9 holds the host register-bank pointer. It is unreachable by guest ALU.
    for (uint32_t first = 0; first < 8; first += 2) {
        words.push_back(opcode | (first << 15) | ((first + 1) << 10) | (9 << 5) | first);
    }
}
#endif

Fault execute_arm64(const Block& block, Registers& regs) {
#if defined(__aarch64__) && defined(__linux__)
    if (block.instructions.empty()) return Fault::none;
    std::vector<uint32_t> words;
    words.reserve(block.instructions.size() + 10);
    words.push_back(0xaa0003e9); // MOV X9, X0: save the host pointer argument.
    transfer_registers(words, 0xa9400000); // LDP: restore guest X0 through X7.
    words.insert(words.end(), block.instructions.begin(), block.instructions.end());
    transfer_registers(words, 0xa9000000); // STP: save guest X0 through X7.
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

Fault load_word(GuestMemory& memory, uint32_t code, Registers& regs) {
    const uint64_t base = regs[(code >> 5) & 31];
    const uint64_t offset = ((code >> 10) & 0xfff) * 4;
    if (base > UINT64_MAX - offset) return Fault::guest_memory;
    const auto* bytes = memory.read(base + offset, 4);
    if (!bytes) return Fault::guest_memory;
    regs[code & 31] = uint32_t(bytes[0]) | (uint32_t(bytes[1]) << 8)
        | (uint32_t(bytes[2]) << 16) | (uint32_t(bytes[3]) << 24);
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

void send_request(GuestMemory& memory, IpcSession& ipc, Registers& regs) {
    if (regs[1] != IpcSession::page_size) {
        regs[0] = kernel_result(101);
        return;
    }
    const uint64_t address = regs[0];
    auto* page = (address & (IpcSession::page_size - 1)) == 0
        ? memory.write(address, IpcSession::page_size) : nullptr;
    regs[0] = page ? ipc.send(regs[2], page) : kernel_result(115);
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
    }
    return "NATIVE_FAULT";
}

Fault run_nro(const uint8_t* image, size_t size, Engine engine, SessionResult& result) {
    result = {};
    Layout layout;
    auto fault = read_layout(image, size, layout);
    if (fault != Fault::none) return fault;
    std::vector<Block> blocks;
    fault = compile(image, layout, blocks);
    if (fault != Fault::none) return fault;

    GuestMemory memory(image, size, layout);
    IpcSession ipc;
    Registers registers{};
    std::string output;
    for (const auto& block : blocks) {
        if (engine == Engine::arm64) {
            fault = execute_arm64(block, registers);
            if (fault != Fault::none) return fault;
        } else {
            interpret(block, registers);
        }
        if (block.boundary == Boundary::load_word) {
            fault = load_word(memory, block.operand, registers);
            if (fault != Fault::none) return fault;
            continue;
        }
        switch (static_cast<Svc>(block.operand)) {
            case Svc::exit_process:
                result.exit_value = static_cast<uint32_t>(registers[0]);
                result.debug_output = std::move(output);
                return Fault::none;
            case Svc::output_debug_string:
                fault = output_debug(memory, registers, output);
                if (fault != Fault::none) return fault;
                break;
            case Svc::connect_named_port:
                connect_named_port(memory, ipc, registers);
                break;
            case Svc::send_with_user_buffer:
                send_request(memory, ipc, registers);
                break;
            case Svc::close_handle:
                registers[0] = ipc.close(registers[0]);
                break;
        }
    }
    return Fault::budget;
}
}
