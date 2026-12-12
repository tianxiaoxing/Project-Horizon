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
constexpr size_t kFsEntryLimit = 32;
constexpr size_t kFsDataLimit = 256 * 1024;
constexpr size_t kVolumeImageLimit = 512 * 1024;
constexpr uint32_t fs_result(uint32_t description) { return (description << 9) | 2; }

class VolumeStore {
public:
    virtual ~VolumeStore() = default;
    virtual bool read_volume(uint64_t, std::vector<uint8_t>&) { return false; }
    virtual bool commit_volume(uint64_t, const std::vector<uint8_t>&) { return false; }
};

// A private guest namespace. Guest path strings are only keys in the snapshot.
class Volume {
public:
    struct Node {
        bool directory = false;
        std::vector<uint8_t> data;
        uint64_t created = 0, modified = 0, accessed = 0;
    };
    struct DirectoryEntry { std::string name; bool directory; size_t size; };
    uint32_t mount_application(VolumeStore& store,const uint8_t* image,size_t size);
    bool is_executable(const Node* node) const { return node==&executable_; }
    void mount_menu(const uint8_t* image, size_t size, const std::map<std::string,std::vector<uint8_t>>& programs);
    static bool valid_path(std::string_view path);

    explicit Volume(uint64_t system_id = 0) : system_id_(system_id) {}
    uint32_t create_system(VolumeStore& store, uint64_t capacity);
    size_t capacity() const { return capacity_; }
    uint32_t mount(VolumeStore& store);
    uint32_t commit(VolumeStore& store);
    Node* find(std::string_view path);
    uint32_t create(std::string_view path, bool directory, uint64_t size);
    uint32_t resize(Node& file, uint64_t size);
    uint32_t remove(std::string_view path, bool directory);
    uint32_t rename_file(std::string_view path, std::string_view dest);
    std::vector<DirectoryEntry> list(std::string_view path, uint32_t mode) const;
    size_t free_space() const { return capacity_ - data_size(); }
    void modified(Node& file);
    void accessed(Node& file);

private:
    using Entries = std::map<std::string, Node, std::less<>>;
    Node executable_;
    uint64_t system_id_;
    size_t capacity_ = kFsDataLimit;
    Entries entries_;
    Node root_{true, {}};
    bool mounted_ = false;
    bool dirty_ = false;

    bool decode(const std::vector<uint8_t>& image, Entries& entries);
    size_t data_size() const;
};
}
