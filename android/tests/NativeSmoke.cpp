// SPDX-License-Identifier: MIT
#include "runtime.hpp"
#include <cstdint>
#include <fstream>
#include <iostream>
#include <iterator>
#include <vector>

void replace_word(std::vector<uint8_t>& image, size_t offset, uint32_t word) {
    for (unsigned byte = 0; byte < 4; ++byte) {
        image.at(offset + byte) = static_cast<uint8_t>(word >> (byte * 8));
    }
}

std::vector<uint8_t> read_image(const char* path) {
    std::ifstream file(path, std::ios::binary);
    return {std::istreambuf_iterator<char>(file), std::istreambuf_iterator<char>()};
}

int main(int argc, char** argv) {
    if (argc != 6) return 2;
    const auto image = read_image(argv[1]);
    const auto ipc_image = read_image(argv[2]);
    const auto tls_image = read_image(argv[3]);
    const auto loader_image = read_image(argv[4]);
    const auto graphics_image = read_image(argv[5]);
    if (image.empty() || ipc_image.empty() || tls_image.empty() || loader_image.empty() || graphics_image.empty()) return 3;
    for (const auto engine : {hnr::Engine::interpreter, hnr::Engine::arm64}) {
        hnr::SessionResult result;
        const auto fault = hnr::run_nro(image.data(), image.size(), engine, result);
        if (fault != hnr::Fault::none) {
            std::cerr << hnr::fault_name(fault) << '\n';
            return 4;
        }
        if (result.exit_value != 42 || result.debug_output != "Horizon SVC reached HNR") return 5;

        auto changed = image;
        replace_word(changed, 0x98, 0xd4000001); // Unknown SVC in place of the final exit.
        if (hnr::run_nro(changed.data(), changed.size(), engine, result) != hnr::Fault::syscall ||
            !result.debug_output.empty()) return 6;

        changed = image;
        replace_word(changed, 0x84, 0xd2800000); // MOVZ X0, #0 (invalid guest address).
        if (hnr::run_nro(changed.data(), changed.size(), engine, result) != hnr::Fault::debug_range ||
            !result.debug_output.empty()) return 7;

        changed = image;
        replace_word(changed, 0x88, 0xd2808021); // MOVZ X1, #1025 (over the cap).
        if (hnr::run_nro(changed.data(), changed.size(), engine, result) != hnr::Fault::debug_quota ||
            !result.debug_output.empty()) return 8;
    }
    std::cout << "PASS: native and interpreted NRO output guest bytes, resume with X2 intact, and return 42.\n";
    std::cout << "PASS: unknown SVC, invalid debug address and oversized output rejected.\n";
    for (const auto engine : {hnr::Engine::interpreter, hnr::Engine::arm64}) {
        hnr::SessionResult result;
        for (int attempt = 0; attempt < 2; ++attempt) {
            const auto fault = hnr::run_nro(ipc_image.data(), ipc_image.size(), engine, result);
            if (fault != hnr::Fault::none) {
                std::cerr << hnr::fault_name(fault) << '\n';
                return 9;
            }
            if (result.exit_value != 42 || result.debug_output != "en-US") return 10;
        }
        auto malformed = ipc_image;
        replace_word(malformed, 0x2008, 0x03); // Unsupported descriptor in RegisterClient.
        if (hnr::run_nro(malformed.data(), malformed.size(), engine, result) != hnr::Fault::none ||
            result.exit_value == 42 || result.debug_output == "en-US") return 11;
    }
    std::cout << "PASS: sm: RegisterClient and GetService, set language reply, fresh handles and rejection after close.\n";
    std::cout << "PASS: malformed RegisterClient cannot yield a successful guest result.\n";
    for (const auto engine : {hnr::Engine::interpreter, hnr::Engine::arm64}) {
        hnr::SessionResult result;
        const auto fault = hnr::run_nro(tls_image.data(), tls_image.size(), engine, result);
        if (fault != hnr::Fault::none) {
            std::cerr << hnr::fault_name(fault) << '\n';
            return 12;
        }
        if (result.exit_value != 42 || result.debug_output != "en-US") return 13;

        auto loop = tls_image;
        replace_word(loop, 0x80, 0x14000000); // B to self, isolated from the session.
        if (hnr::run_nro(loop.data(), loop.size(), engine, result) != hnr::Fault::budget) return 14;
        auto invalid_stack = tls_image;
        replace_word(invalid_stack, 0x80, 0xd14017ff); // SUB SP, SP, #5, LSL #12.
        if (hnr::run_nro(invalid_stack.data(), invalid_stack.size(), engine, result) != hnr::Fault::guest_memory) return 15;
    }
    std::cout << "PASS: guest TLS construction, nested calls, backward branch, CMIF control and session close.\n";
    std::cout << "PASS: a self-branch exhausts its budget and a stack escape is rejected.\n";
    if (hnr::inspect_nro(loader_image.data(), loader_image.size()) != hnr::Fault::none) return 16;
    for (const auto engine : {hnr::Engine::interpreter, hnr::Engine::arm64}) {
        hnr::SessionResult result;
        const auto fault = hnr::run_nro(loader_image.data(), loader_image.size(), engine, result);
        if (fault != hnr::Fault::none) {
            std::cerr << hnr::fault_name(fault) << '\n';
            return 17;
        }
        if (result.exit_value != 42 || result.debug_output != "NRO loader and heap ready") return 18;
        auto read_only_target = loader_image;
        replace_word(read_only_target, 0x1020, 0x80); // RELA targeting an executable word.
        if (hnr::inspect_nro(read_only_target.data(), read_only_target.size()) != hnr::Fault::relocation ||
            hnr::run_nro(read_only_target.data(), read_only_target.size(), engine, result) != hnr::Fault::relocation) return 19;
        auto orphan_bitmap = loader_image;
        replace_word(orphan_bitmap, 0x1038, 3); // RELR starts with a bitmap instead of an address.
        if (hnr::inspect_nro(orphan_bitmap.data(), orphan_bitmap.size()) != hnr::Fault::relocation) return 20;
    }
    std::cout << "PASS: MOD0 RELA and RELR, zero BSS, heap query, allocation, shrink and zeroed regrowth.\n";
    std::cout << "PASS: read-only relocation destination and orphan RELR bitmap rejected during inspection.\n";
    for (const auto engine : {hnr::Engine::interpreter, hnr::Engine::arm64}) {
        for (uint32_t buttons : {0u, 2u}) {
            hnr::SessionResult result;
            const auto fault = hnr::run_nro(graphics_image.data(), graphics_image.size(), engine, result, buttons);
            if (fault != hnr::Fault::none) {
                std::cerr << hnr::fault_name(fault) << '\n';
                return 21;
            }
            if (result.exit_value != 42 || !result.frame || result.debug_output != "HNR graphics submitted") return 22;
            const auto pixels = hnr::render_software(*result.frame);
            if (result.frame->width != 96 || result.frame->height != 54 || pixels[0] != 0xff102a38 ||
                pixels[20 * 96 + (buttons == 2 ? 70 : 28)] != 0xffffb45f ||
                pixels[20 * 96 + (buttons == 2 ? 28 : 70)] != 0xff176d79) return 23;
        }
        hnr::SessionResult rejected;
        auto invalid = graphics_image;
        replace_word(invalid, 0x1020, 0xffffffff); // Rectangle height outside the frame.
        if (hnr::run_nro(invalid.data(), invalid.size(), engine, rejected) != hnr::Fault::none ||
            rejected.frame || rejected.exit_value != 1) return 24;
    }
    std::cout << "PASS: guest frame commands, input-dependent placement and invalid rectangle rejection.\n";
}
