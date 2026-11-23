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

int main(int argc, char** argv) {
    if (argc != 2) return 2;
    std::ifstream file(argv[1], std::ios::binary);
    if (!file) return 3;
    const std::vector<uint8_t> image{std::istreambuf_iterator<char>(file), std::istreambuf_iterator<char>()};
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
}
