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
    if (argc != 3) return 2;
    const auto image = read_image(argv[1]);
    const auto ipc_image = read_image(argv[2]);
    if (image.empty() || ipc_image.empty()) return 3;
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
}
