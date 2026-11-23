// SPDX-License-Identifier: MIT
#include "runtime.hpp"
#include <fstream>
#include <iostream>
#include <iterator>

struct VulkanMedia final : hnr::SessionPort {
    size_t frames = 0, samples = 0;
    bool stopped() override { return false; }
    uint32_t input() override { return frames == 0 ? 0 : 2; }
    bool present(const hnr::GraphicsFrame& frame) override {
        std::vector<uint32_t> pixels;
        if (!hnr::render_vulkan(frame, pixels) || pixels != hnr::render_software(frame) ||
            frame.rectangles.back().x != (frames == 0 ? 22 : 60)) return false;
        ++frames;
        return true;
    }
    uint64_t audio_played_frames() override { return 0; }
    bool audio(const hnr::PcmBlock& block, unsigned rate, unsigned channels) override {
        if (rate != hnr::kPcmRate || channels != 1) return false;
        samples += block.size();
        return true;
    }
    void pace(uint64_t) override {}
};

int main(int argc, char** argv) {
    if (argc < 3 || argc > 4) return 2;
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
    if (argc == 4) {
        std::ifstream media_file(argv[3], std::ios::binary);
        if (!media_file) return 8;
        const std::vector<uint8_t> media{std::istreambuf_iterator<char>(media_file), std::istreambuf_iterator<char>()};
        VulkanMedia stream;
        hnr::SessionResult result;
        const auto fault = hnr::run_nro(media.data(), media.size(), hnr::Engine::interpreter, result, 0, &stream);
        if (fault != hnr::Fault::none || result.exit_value != 42 || stream.frames != 8 || stream.samples != 25600) return 9;
        std::cout << "PASS: all eight live Vulkan frames matched the reference with 25600 PCM samples interleaved.\n";
    }
}
