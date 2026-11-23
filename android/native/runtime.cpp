// SPDX-License-Identifier: MIT
#include "runtime.hpp"
#include <cstring>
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
constexpr uint32_t kNroMagic = 0x304f524e;
constexpr uint32_t kModMagic = 0x30444f4d;
constexpr uint32_t kHorizonExitProcess = 0xd40000e1;
constexpr uint32_t kRet = 0xd65f03c0;

uint32_t word(const uint8_t* bytes, size_t offset) {
    const auto* p = bytes + offset;
    return uint32_t(p[0]) | uint32_t(p[1]) << 8 | uint32_t(p[2]) << 16 | uint32_t(p[3]) << 24;
}

bool is_movz(uint32_t code) { return (code & 0xff800000) == 0xd2800000; }
bool is_movk(uint32_t code) { return (code & 0xff800000) == 0xf2800000; }
bool is_add(uint32_t code) { return (code & 0xff800000) == 0x91000000; }
bool is_sub(uint32_t code) { return (code & 0xff800000) == 0xd1000000; }

bool allowed_alu(uint32_t code) {
    if ((code & 31) > 7) return false;
    if (is_movz(code) || is_movk(code)) return true;
    return (is_add(code) || is_sub(code)) && ((code >> 5) & 31) <= 7;
}

Fault read_entry(const uint8_t* image, size_t size, size_t& text_end, size_t& entry) {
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
        if (field == 0x20) text_end = end;
    }
    if (end != size || word(image, 0x38) > kMaxImage - end) return Fault::segment;
    size_t mod0 = word(image, 4);
    if (mod0 < kHeaderSize || (mod0 & 3) || mod0 > text_end - 28 ||
        word(image, mod0) != kModMagic) return Fault::mod0;
    // This pilot accepts the homebrew format's initial forward branch over its header.
    uint32_t branch = word(image, 0);
    if ((branch & 0xfe000000) != 0x14000000) return Fault::entry;
    entry = size_t(branch & 0x01ffffff) * 4;
    if (entry < kHeaderSize || entry >= mod0) return Fault::entry;
    text_end = mod0;
    return Fault::none;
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
    }
    return "NATIVE_FAULT";
}

Fault compile_exit_plan(const uint8_t* image, size_t size, ExitPlan& plan) {
    plan.code.clear();
    size_t text_end = 0;
    size_t pc = 0;
    Fault fault = read_entry(image, size, text_end, pc);
    if (fault != Fault::none) return fault;
    ExitPlan candidate;
    // Initialize all guest registers visible to this subset. Every following
    // instruction is statically register-only and has no implicit memory operands.
    for (uint32_t reg = 0; reg < 8; ++reg) candidate.code.push_back(0xd2800000 | reg);
    for (size_t step = 0; step < kInstructionLimit; ++step, pc += 4) {
        if (pc >= text_end) return Fault::entry;
        uint32_t code = word(image, pc);
        if (code == kHorizonExitProcess) {
            candidate.code.push_back(kRet);
            plan.code.swap(candidate.code);
            return Fault::none;
        }
        if ((code & 0xffe0001f) == 0xd4000001) return Fault::syscall;
        if (!allowed_alu(code)) return Fault::instruction;
        candidate.code.push_back(code);
    }
    return Fault::budget;
}

uint32_t interpret_exit_plan(const ExitPlan& plan) {
    uint64_t registers[8]{};
    for (uint32_t code : plan.code) {
        if (code == kRet) break;
        uint32_t rd = code & 31;
        if (is_movz(code) || is_movk(code)) {
            uint32_t shift = ((code >> 21) & 3) * 16;
            uint64_t value = uint64_t((code >> 5) & 0xffff) << shift;
            registers[rd] = is_movz(code) ? value : (registers[rd] & ~(uint64_t(0xffff) << shift)) | value;
        } else {
            uint64_t base = registers[(code >> 5) & 31];
            uint64_t immediate = uint64_t((code >> 10) & 0xfff) << ((code & (1U << 22)) ? 12 : 0);
            registers[rd] = is_add(code) ? base + immediate : base - immediate;
        }
    }
    return static_cast<uint32_t>(registers[0]);
}

Fault execute_exit_plan_arm64(const ExitPlan& plan, uint32_t& result) {
#if defined(__aarch64__) && defined(__linux__)
    const long page_size = sysconf(_SC_PAGESIZE);
    const size_t code_bytes = plan.code.size() * sizeof(uint32_t);
    if (page_size <= 0 || code_bytes > static_cast<size_t>(page_size)) return Fault::map;
    const size_t page = static_cast<size_t>(page_size);
    void* code = mmap(nullptr, page, PROT_READ | PROT_WRITE, MAP_PRIVATE | MAP_ANONYMOUS, -1, 0);
    if (code == MAP_FAILED) return Fault::map;
    std::memcpy(code, plan.code.data(), code_bytes);
    auto* begin = static_cast<char*>(code);
    __builtin___clear_cache(begin, begin + code_bytes);
    if (mprotect(code, page, PROT_READ | PROT_EXEC) != 0) {
        munmap(code, page);
        return Fault::protect;
    }
    result = reinterpret_cast<uint32_t (*)()>(code)();
    munmap(code, page);
    return Fault::none;
#else
    (void)plan;
    (void)result;
    return Fault::protect;
#endif
}
}
