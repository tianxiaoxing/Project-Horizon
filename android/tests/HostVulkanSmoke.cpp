// SPDX-License-Identifier: MIT
#include "runtime.hpp"
#include <fstream>
#include <iostream>
#include <iterator>

int main(int argc, char** argv) {
    if (argc != 3) return 2;
    std::ifstream file(argv[1], std::ios::binary);
    if (!file) return 3;
    const std::vector<uint8_t> image{std::istreambuf_iterator<char>(file), std::istreambuf_iterator<char>()};
    std::vector<uint32_t> pixels;
    for (uint32_t input : {0u, 2u}) {
        hnr::SessionResult result;
        const auto fault = hnr::run_nro(image.data(), image.size(), hnr::Engine::interpreter, result, input);
        if (fault != hnr::Fault::none || result.exit_value != 42 || !result.frame) return 4;
        if (!hnr::render_vulkan(*result.frame, pixels)) {
            std::cerr << "Vulkan setup or rendering failed\n";
            return 5;
        }
        if (result.frame->width != 96 || result.frame->height != 54 ||
            pixels != hnr::render_software(*result.frame)) {
            std::cerr << "Vulkan pixels differ from the reference frame\n";
            return 6;
        }
    }
    std::ofstream frame(argv[2], std::ios::binary);
    if (!frame.write(reinterpret_cast<const char*>(pixels.data()), pixels.size() * sizeof(uint32_t))) return 7;
    std::cout << "PASS: Vulkan readback matches every reference pixel for both input states.\n";
}
