// SPDX-License-Identifier: MIT
#pragma once
#include <cstddef>
#include <cstdint>
#include <map>
#include <string>
#include <string_view>
#include <vector>

namespace hnr {
constexpr size_t kFsPathBuffer = 0x301;
constexpr size_t kFsFileLimit = 64 * 1024;
constexpr size_t kVolumeImageLimit = 512 * 1024;
constexpr uint32_t fs_result(uint32_t description) { return (description << 9) | 2; }

class VolumeStore {
public:
    virtual ~VolumeStore() = default;
    virtual bool read_volume(std::vector<uint8_t>&) { return false; }
    virtual bool commit_volume(const std::vector<uint8_t>&) { return false; }
};

// A private guest namespace. Guest path strings are only keys in the snapshot.
class Volume {
public:
    struct Node { bool directory = false; std::vector<uint8_t> data; };
    static bool valid_path(std::string_view path);

    uint32_t mount(VolumeStore& store);
    uint32_t commit(VolumeStore& store);
    Node* find(std::string_view path);
    uint32_t create(std::string_view path, bool directory, uint64_t size);
    uint32_t resize(Node& file, uint64_t size);
    void modified() { dirty_ = true; }

private:
    using Entries = std::map<std::string, Node, std::less<>>;
    Entries entries_;
    Node root_{true, {}};
    bool mounted_ = false;
    bool dirty_ = false;

    bool decode(const std::vector<uint8_t>& image, Entries& entries);
    size_t data_size() const;
};
}
