// SPDX-License-Identifier: MIT
#include "runtime.hpp"
#include <map>
#include <fstream>
#include <iostream>
#include <iterator>

struct ProbePort final : hnr::SessionPort {
    std::vector<uint8_t> volume;
    bool stopped() override { return false; }
    uint32_t input() override { return 0; }
    bool present(const hnr::GraphicsFrame&) override { return false; }
    bool audio(const hnr::PcmBlock&, unsigned, unsigned) override { return false; }
    uint64_t audio_played_frames() override { return 0; }
    void pace(uint64_t) override {}
    std::map<uint64_t, std::vector<uint8_t>> system;
    bool read_volume(uint64_t key, std::vector<uint8_t>& image) override { image = key ? system[key] : volume; return true; }
    bool commit_volume(uint64_t key, const std::vector<uint8_t>& image) override { (key ? system[key] : volume) = image; return true; }
};

int main(int argc, char** argv) {
    if (argc != 2) return 2;
    std::ifstream file(argv[1], std::ios::binary | std::ios::ate);
    const auto size = file.tellg();
    if (size <= 0 || size > 16 * 1024 * 1024) return 3;
    std::vector<uint8_t> image(static_cast<size_t>(size));
    file.seekg(0);
    if (!file.read(reinterpret_cast<char*>(image.data()), size)) return 3;
    ProbePort port;
    hnr::SessionResult result;
    const auto fault = hnr::run_nro(image.data(), image.size(), hnr::Engine::compatibility, result, 0, &port);
    if (fault != hnr::Fault::none) {
        std::cout << "Compatibility stopped: " << hnr::fault_name(fault) << " " << result.diagnostic << '\n';
        if (!result.debug_output.empty()) std::cout << result.debug_output << '\n';
        return 10;
    }
    std::cout << "Compatibility exit " << result.exit_value << ": " << result.debug_output << '\n';
}
