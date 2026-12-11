// SPDX-License-Identifier: MIT
#include "hipc.hpp"
#include <map>
#include <algorithm>
#include <array>
#include <cstring>
#include <iostream>

namespace {
constexpr uint64_t kBase = 0x7100000000;
constexpr unsigned kPath = 0x400, kDestination = 0x800, kOutput = 0xc00;
constexpr uint32_t kSfci = 0x49434653;

void put(uint8_t* data, size_t offset, uint64_t value, size_t bytes = 4) {
    for (size_t i = 0; i < bytes; ++i) data[offset + i] = static_cast<uint8_t>(value >> (8 * i));
}
uint64_t get(const uint8_t* data, size_t offset, size_t bytes = 4) {
    uint64_t value = 0;
    for (size_t i = 0; i < bytes; ++i) value |= uint64_t(data[offset + i]) << (8 * i);
    return value;
}

struct Port final : hnr::IpcPort {
    std::array<uint8_t, 0x2000> memory{};
    // Version 0.13 snapshot with one existing file, /old, containing ASCII "old".
    std::vector<uint8_t> persisted{ 'H','N','F','1', 1,0,0,0, 0,0,0,0, 4,0,0,0, 3,0,0,0,
                                    '/','o','l','d','o','l','d' };

    const uint8_t* read(uint64_t address, size_t size) const override {
        if (address < kBase || address - kBase > memory.size() || size > memory.size() - (address - kBase)) return nullptr;
        return memory.data() + (address - kBase);
    }
    uint8_t* write(uint64_t address, size_t size) override {
        return const_cast<uint8_t*>(read(address, size));
    }
    bool audio(const hnr::PcmBlock&, unsigned, unsigned, uint64_t&) override { return false; }
    uint64_t audio_played_frames() override { return 0; }
    std::map<uint64_t, std::vector<uint8_t>> system;
    bool read_volume(uint64_t key, std::vector<uint8_t>& image) override { image = key ? system[key] : persisted; return true; }
    bool commit_volume(uint64_t key, const std::vector<uint8_t>& image) override { (key ? system[key] : persisted) = image; return true; }

    void path(size_t at, std::string_view value) {
        auto* data = memory.data() + at;
        std::fill_n(data, hnr::kFsPathBuffer, uint8_t{0});
        std::copy(value.begin(), value.end(), data);
    }
};

struct Client {
    hnr::IpcSession ipc;
    Port& port;
    std::array<uint8_t, 0x100> tls{};
    uint64_t sm = 0, fs = 0;
    uint32_t root = 0, mount = 0;
    size_t args = 0;

    explicit Client(Port& text) : port(text) {}

    void message(uint32_t type, uint32_t command, unsigned length, uint32_t object = 0, unsigned paths = 0,
                 unsigned output = 0, bool pid = false) {
        tls.fill(0);
        auto* p = tls.data();
        put(p, 0, type | (paths << 16) | (output ? 1u << 24 : 0));
        const unsigned words = (32 + (object ? 16 : 0) + length + 3) / 4;
        put(p, 4, words | (pid ? 0x80000000u : 0));
        size_t cursor = 8;
        if (pid) {
            put(p, cursor, 1);
            cursor += 12;
        }
        for (unsigned i = 0; i < paths; ++i) {
            const uint64_t address = kBase + (i == 0 ? kPath : kDestination);
            put(p, cursor, (hnr::kFsPathBuffer << 16) | ((address >> 32 & 15) << 12) |
                ((address >> 36 & 63) << 6) | i);
            put(p, cursor + 4, address);
            cursor += 8;
        }
        if (output) {
            const uint64_t address = kBase + kOutput;
            put(p, cursor, output);
            put(p, cursor + 4, address);
            put(p, cursor + 8, ((address >> 32 & 15) << 28) | ((address >> 36 & 0x3fffff) << 2));
            cursor += 12;
        }
        size_t cmif = (cursor + 15) & ~size_t(15);
        if (object) {
            put(p, cmif, 1 | ((16 + length) << 16));
            put(p, cmif + 4, object);
            cmif += 16;
        }
        put(p, cmif, kSfci);
        put(p, cmif + 8, command);
        args = cmif + 16;
    }

    uint32_t send(uint64_t handle, bool domain) {
        const auto result = ipc.send(handle, tls.data(), tls.size(), port);
        return result ? result : static_cast<uint32_t>(get(tls.data(), domain ? 40 : 24));
    }

    bool setup() {
        if (ipc.connect("sm:", sm)) return false;
        message(4, 0, 8, 0, 0, 0, true);
        if (send(sm, false)) return false;
        message(4, 1, 8);
        std::memcpy(tls.data() + args, "fsp-srv", 8);
        if (send(sm, false)) return false;
        fs = get(tls.data(), 12);
        message(5, 0, 0);
        if (send(fs, false)) return false;
        root = static_cast<uint32_t>(get(tls.data(), 32));
        message(4, 1, 8, root, 0, 0, true);
        if (send(fs, true)) return false;
        message(4, 18, 0, root);
        if (send(fs, true)) return false;
        mount = static_cast<uint32_t>(get(tls.data(), 48));
        return mount != 0;
    }

    uint32_t call(uint32_t command, unsigned length = 0, unsigned paths = 1, uint64_t value = 0) {
        message(4, command, length, mount, paths);
        if (length) put(tls.data(), args, value, std::min(length, 8u));
        return send(fs, true);
    }

    uint32_t close(uint32_t object) {
        tls.fill(0);
        put(tls.data(), 0, 4);
        put(tls.data(), 4, 8);
        put(tls.data(), 16, 2);
        put(tls.data(), 20, object);
        return send(fs, true);
    }

    uint64_t value(size_t width = 8) const { return get(tls.data(), 48, width); }
};

#define CHECK(test) do { if (!(test)) { std::cerr << "FS check at line " << __LINE__ << ": " #test "\n"; return 1; } } while (false)
}

int main() {
    Port port;
    Client client(port);
    CHECK(client.setup());
    const auto sd = client.mount;
    const auto system_id = uint64_t{0x80000000484e5201};
    const auto open_save = [&](Client& c, uint64_t id) {
        c.message(4, 52, 72, c.root);
        put(c.tls.data(), c.args + 32, id, 8);
        return c.send(c.fs, true);
    };
    CHECK(open_save(client, system_id) == hnr::fs_result(1));
    client.message(4, 23, 128, client.root);
    put(client.tls.data(), client.args + 24, system_id, 8);
    put(client.tls.data(), client.args + 64, 64, 8);
    put(client.tls.data(), client.args + 80, 0x4000, 8);
    const auto create_request = client.tls;
    CHECK(client.send(client.fs, true) == 0);
    client.tls = create_request;
    CHECK(client.send(client.fs, true) == hnr::fs_result(2));
    CHECK(open_save(client, system_id) == 0);
    client.mount = client.value(4);
    port.path(kPath, "/");
    CHECK(client.call(12) == 0 && client.value() == 64);
    port.path(kPath, "/private");
    client.message(4, 0, 16, client.mount, 1);
    put(client.tls.data(), client.args + 8, 65, 8);
    CHECK(client.send(client.fs, true) == hnr::fs_result(39));
    CHECK(client.call(2) == 0 && client.call(10, 0, 0) == 0);
    client.mount = sd;
    CHECK(client.call(7) == hnr::fs_result(1));
    Client second(port);
    CHECK(second.setup() && open_save(second, system_id) == 0);
    second.mount = second.value(4);
    CHECK(second.call(7) == 0 && second.value(4) == 0);
    CHECK(open_save(second, system_id + 1) == hnr::fs_result(1));
    auto& named_image = port.system.at(system_id);
    named_image[0] = 0;
    Client damaged(port);
    CHECK(damaged.setup() && open_save(damaged, system_id) == hnr::fs_result(5305));
    port.path(kPath, "/old");
    CHECK(client.call(14) == 0 && client.tls[72] == 0);
    CHECK(client.call(8, 4, 1, 1) == 0);
    const auto file = static_cast<uint32_t>(client.value(4));
    client.message(4, 4, 0, file);
    CHECK(client.send(client.fs, true) == 0 && client.value() == 3);
    port.path(kDestination, "/new");
    CHECK(client.call(5, 0, 2) == hnr::fs_result(7));
    CHECK(client.call(1) == hnr::fs_result(7));
    CHECK(client.close(file) == 0);
    CHECK(client.call(5, 0, 2) == 0);
    CHECK(client.call(7) == hnr::fs_result(1));
    port.path(kPath, "/new");
    CHECK(client.call(7) == 0 && client.value(4) == 1);

    port.path(kPath, "/folder");
    CHECK(client.call(2) == 0 && client.call(14) == 0 && client.tls[72] == 1);
    port.path(kPath, "/");
    CHECK(client.call(3) == hnr::fs_result(6005));
    CHECK(client.call(9, 4, 1, 3) == 0);
    const auto dir = static_cast<uint32_t>(client.value(4));
    client.message(4, 1, 0, dir);
    CHECK(client.send(client.fs, true) == 0 && client.value() == 2);
    client.message(4, 0, 0, dir, 0, 0x310);
    CHECK(client.send(client.fs, true) == 0 && client.value() == 1);
    CHECK(std::memcmp(port.memory.data() + kOutput, "folder", 7) == 0);
    CHECK(port.memory[kOutput + 0x304] == 0);
    client.message(4, 0, 0, dir, 0, 0x310);
    CHECK(client.send(client.fs, true) == 0 && client.value() == 1);
    CHECK(std::memcmp(port.memory.data() + kOutput, "new", 4) == 0);
    CHECK(port.memory[kOutput + 0x304] == 1 && get(port.memory.data() + kOutput, 0x308, 8) == 3);
    client.message(4, 0, 0, dir, 0, 0x310);
    CHECK(client.send(client.fs, true) == 0 && client.value() == 0);
    CHECK(client.close(dir) == 0);
    CHECK(client.call(11) == 0 && client.value() == hnr::kFsDataLimit - 3);
    CHECK(client.call(12) == 0 && client.value() == hnr::kFsDataLimit);

    // Quotas bound simultaneous objects, not the number of opens since launch.
    for (unsigned i = 0; i < 64; ++i) {
        port.path(kPath, "/new");
        CHECK(client.call(8, 4, 1, 1) == 0);
        auto current = static_cast<uint32_t>(client.value(4));
        CHECK(current != file && client.close(file) == hnr::kernel_result(114));
        CHECK(client.close(current) == 0);
        uint64_t session = 0;
        CHECK(client.ipc.connect("sm:", session) == 0);
        CHECK(client.ipc.close(session) == 0 && client.ipc.close(session) == hnr::kernel_result(114));
    }

    port.path(kPath, "/new");
    CHECK(client.call(1) == 0 && client.call(7) == hnr::fs_result(1));
    port.path(kPath, "/folder");
    CHECK(client.call(3) == 0 && client.call(7) == hnr::fs_result(1));
    CHECK(client.call(10, 0, 0) == 0 && port.persisted.size() == 8 && port.persisted[3] == '2');
    Client reopened(port);
    CHECK(reopened.setup() && reopened.call(7) == hnr::fs_result(1));
    std::cout << "PASS: filesystem domains enumerated entries, handled locks and mutations, and reopened the old and new snapshot formats.\n";
}
