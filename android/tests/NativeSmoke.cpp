// SPDX-License-Identifier: MIT
#include "runtime.hpp"
#include <map>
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

struct MediaProbe final : hnr::SessionPort {
    bool stop_early = false;
    bool closing = false;
    size_t frames = 0;
    size_t blocks = 0;
    uint64_t time = 0;
    hnr::PcmBlock recorded;

    bool stopped() override { return closing; }
    uint32_t input() override { return frames == 0 ? 0 : 2; }
    bool present(const hnr::GraphicsFrame& frame) override {
        if (frame.width != 96 || frame.height != 54 || frame.rectangles.size() != 2 ||
            frame.rectangles.back().x != (frames == 0 ? 22 : 60)) return false;
        ++frames;
        return true;
    }
    uint64_t audio_played_frames() override { return 0; }
    bool audio(const hnr::PcmBlock& block, unsigned rate, unsigned channels) override {
        if (rate != hnr::kPcmRate || channels != 1) return false;
        if (block.size() != 3200 || block[10] != 6000 || block[30] != -6000 || frames != blocks + 1) return false;
        recorded.insert(recorded.end(), block.begin(), block.end());
        if (++blocks == 2 && stop_early) closing = true;
        return true;
    }
    void pace(uint64_t nanos) override {
        if (nanos != 200000000) closing = true;
        time += nanos;
    }
};

struct AudoutProbe final : hnr::SessionPort {
    unsigned packets = 0;
    uint64_t time = 0;
    bool cancel_wait = false;
    bool stalled = false;

    bool stopped() override { return cancel_wait && time != 0; }
    uint32_t input() override { return 0; }
    bool present(const hnr::GraphicsFrame&) override { return false; }
    uint64_t audio_played_frames() override { return !stalled && time >= 50000000 ? 2400 : 0; }
    bool audio(const hnr::PcmBlock& samples, unsigned rate, unsigned channels) override {
        ++packets;
        if (rate != 48000 || channels != 2 || samples.size() != 4800) return false;
        for (size_t frame = 0; frame < 2400; ++frame) {
            const int sign = frame % 48 < 24 ? 1 : -1;
            if (samples[2 * frame] != sign * 4200 || samples[2 * frame + 1] != sign * 2100) return false;
        }
        return true;
    }
    void pace(uint64_t nanos) override { time += nanos; }
};

struct StorageProbe final : hnr::SessionPort {
    explicit StorageProbe(std::vector<uint8_t>& image) : disk(image) {}
    std::vector<uint8_t>& disk;
    unsigned commits = 0;
    bool writable = true;

    bool stopped() override { return false; }
    uint32_t input() override { return 0; }
    bool present(const hnr::GraphicsFrame&) override { return false; }
    bool audio(const hnr::PcmBlock&, unsigned, unsigned) override { return false; }
    uint64_t audio_played_frames() override { return 0; }
    void pace(uint64_t) override {}
    std::map<uint64_t, std::vector<uint8_t>> system;
    bool read_volume(uint64_t key, std::vector<uint8_t>& image) override { image = key ? system[key] : disk; return true; }
    bool commit_volume(uint64_t key, const std::vector<uint8_t>& image) override {
        if (!writable) return false;
        (key ? system[key] : disk) = image;
        ++commits;
        return true;
    }
};

int main(int argc, char** argv) {
    if (argc < 11 || argc > 12) return 2;
    const auto image = read_image(argv[1]);
    const auto ipc_image = read_image(argv[2]);
    const auto tls_image = read_image(argv[3]);
    const auto loader_image = read_image(argv[4]);
    const auto graphics_image = read_image(argv[5]);
    const auto media_image = read_image(argv[6]);
    const auto audout_image = read_image(argv[7]);
    const auto auto_image = read_image(argv[8]);
    const auto boot_image = read_image(argv[9]);
    const auto fs_image = read_image(argv[10]);
    if (image.empty() || ipc_image.empty() || tls_image.empty() || loader_image.empty() ||
        graphics_image.empty() || media_image.empty() || audout_image.empty() || auto_image.empty() ||
        boot_image.empty() || fs_image.empty()) return 3;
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
    hnr::PcmBlock recorded;
    for (const auto engine : {hnr::Engine::interpreter, hnr::Engine::arm64}) {
        hnr::SessionResult result;
        MediaProbe media;
        auto fault = hnr::run_nro(media_image.data(), media_image.size(), engine, result, 0, &media);
        if (fault != hnr::Fault::none) {
            std::cerr << hnr::fault_name(fault) << '\n';
            return 25;
        }
        if (result.exit_value != 42 || result.debug_output != "HNR media stream drained" ||
            media.frames != 8 || media.blocks != 8 || media.recorded.size() != 25600 || media.time != 1600000000) return 26;
        recorded = std::move(media.recorded);

        MediaProbe early;
        early.stop_early = true;
        fault = hnr::run_nro(media_image.data(), media_image.size(), engine, result, 0, &early);
        if (fault != hnr::Fault::stopped || early.frames != 2 || early.blocks != 2 ||
            early.time != 200000000 || result.frame) return 27;
    }
    if (argc == 12) {
        std::ofstream raw(argv[11], std::ios::binary);
        if (!raw.write(reinterpret_cast<const char*>(recorded.data()), recorded.size() * sizeof(int16_t))) return 28;
    }
    std::cout << "PASS: one session streamed eight frames and 25600 PCM samples with changing input.\n";
    std::cout << "PASS: stop during streaming prevents any further frames and audio packets.\n";
    for (const auto engine : {hnr::Engine::interpreter, hnr::Engine::arm64}) {
        hnr::SessionResult result;
        AudoutProbe host;
        auto fault = hnr::run_nro(audout_image.data(), audout_image.size(), engine, result, 0, &host);
        if (fault != hnr::Fault::none || result.exit_value != 42 || host.packets != 1 ||
            result.debug_output != "HNR audout PCM released") {
            std::cerr << "audout: " << hnr::fault_name(fault) << ", exit " << result.exit_value
                      << ", host packets " << host.packets << '\n';
            return 29;
        }
        fault = hnr::run_nro(audout_image.data(), audout_image.size(), engine, result);
        if (fault != hnr::Fault::none || result.exit_value != 1 || !result.debug_output.empty()) return 30;

        AudoutProbe delayed;
        fault = hnr::run_nro(auto_image.data(), auto_image.size(), engine, result, 0, &delayed);
        if (fault != hnr::Fault::none || result.exit_value != 42 || delayed.packets != 1 ||
            delayed.time != 50000000 || result.debug_output != "HNR audout AutoSelect played") {
            std::cerr << "audout AutoSelect: " << hnr::fault_name(fault) << ", exit " << result.exit_value
                      << ", host packets " << delayed.packets << ", time " << delayed.time << '\n';
            return 31;
        }

        AudoutProbe cancelled;
        cancelled.cancel_wait = true;
        fault = hnr::run_nro(auto_image.data(), auto_image.size(), engine, result, 0, &cancelled);
        if (fault != hnr::Fault::stopped || cancelled.packets != 1 || cancelled.time != 5000000) return 32;

        AudoutProbe stalled;
        stalled.stalled = true;
        fault = hnr::run_nro(auto_image.data(), auto_image.size(), engine, result, 0, &stalled);
        if (fault != hnr::Fault::none || result.exit_value != 1 || stalled.packets != 1 ||
            stalled.time != 1000000000 || !result.debug_output.empty()) return 33;
    }
    std::cout << "PASS: audout:u negotiated stereo, rejected invalid and duplicate buffers, and released exactly one tag.\n";
    std::cout << "PASS: AutoSelect stereo completion waited for the playback cursor; timeout and cancellation worked.\n";
    for (const auto engine : {hnr::Engine::interpreter, hnr::Engine::arm64}) {
        hnr::SessionResult result;
        auto fault = hnr::run_nro(boot_image.data(), boot_image.size(), engine, result);
        if (fault != hnr::Fault::none || result.exit_value != 42 || result.debug_output != "HNR Homebrew loader") {
            std::cerr << "bootstrap: " << hnr::fault_name(fault) << ", exit " << result.exit_value << '\n';
            return 34;
        }
        auto modified = boot_image;
        replace_word(modified, 0x80, 0xf900001f); // STR XZR,[X0]: configuration must be immutable.
        fault = hnr::run_nro(modified.data(), modified.size(), engine, result);
        if (fault != hnr::Fault::guest_memory || !result.debug_output.empty()) return 35;
        replace_word(modified, 0x80, 0xd61f0000); // BR X0: configuration data must be non-executable.
        fault = hnr::run_nro(modified.data(), modified.size(), engine, result);
        if (fault != hnr::Fault::entry || !result.debug_output.empty()) return 36;
        replace_word(modified, 0x80, 0xd2800010); // MOVZ X16,#0: reserve the native register-bank pointer.
        if (hnr::inspect_nro(modified.data(), modified.size()) != hnr::Fault::instruction) return 37;
    }
    std::cout << "PASS: hbloader-style configuration, compiled C and loader return; guest configuration is read-only/non-executable.\n";
    for (const auto engine : {hnr::Engine::interpreter, hnr::Engine::arm64}) {
        std::vector<uint8_t> disk;
        StorageProbe first(disk);
        hnr::SessionResult result;
        auto fault = hnr::run_nro(fs_image.data(), fs_image.size(), engine, result, 0, &first);
        if (fault != hnr::Fault::none || result.exit_value != 42 || first.commits != 1 ||
            result.debug_output != "HNR save committed" || disk.empty()) {
            std::cerr << "storage commit: " << hnr::fault_name(fault) << ", guest exit " << result.exit_value << '\n';
            return 38;
        }
        StorageProbe second(disk);
        fault = hnr::run_nro(fs_image.data(), fs_image.size(), engine, result, 0, &second);
        if (fault != hnr::Fault::none || result.exit_value != 42 || second.commits != 0 ||
            result.debug_output != "HNR save restored") return 39;

        std::vector<uint8_t> unavailable;
        StorageProbe read_only(unavailable);
        read_only.writable = false;
        fault = hnr::run_nro(fs_image.data(), fs_image.size(), engine, result, 0, &read_only);
        if (fault != hnr::Fault::none || result.exit_value != 9 || !unavailable.empty()) return 40;

        disk.pop_back();
        const auto corrupt = disk;
        StorageProbe bad(disk);
        fault = hnr::run_nro(fs_image.data(), fs_image.size(), engine, result, 0, &bad);
        if (fault != hnr::Fault::none || result.exit_value != 4 || disk != corrupt) return 41;
    }
    std::cout << "PASS: fsp-srv domain filesystem committed and reopened data; rejected bad paths, oversize and failed storage.\n";
}
