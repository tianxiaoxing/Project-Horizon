// SPDX-License-Identifier: MIT
#include "storage.hpp"
#include <algorithm>
#include <utility>

namespace hnr {
namespace {
constexpr uint32_t kVolumeMagic = 0x31464e48; // HNF1
constexpr size_t kNodeLimit = 32;
constexpr size_t kDataLimit = 256 * 1024;
constexpr uint32_t kStorageError = fs_result(5305);
constexpr uint32_t kNoSpace = fs_result(39);
constexpr uint32_t kInvalidPath = fs_result(6005);

std::string_view parent_path(std::string_view path) {
    const auto separator = path.rfind('/');
    return separator == 0 ? std::string_view("/") : path.substr(0, separator);
}

bool is_path_character(char c) {
    return (c >= 'A' && c <= 'Z') || (c >= 'a' && c <= 'z') ||
           (c >= '0' && c <= '9') || c == '_' || c == '-' || c == '.';
}

uint32_t read_word(const uint8_t* data) {
    return uint32_t(data[0]) | uint32_t(data[1]) << 8 | uint32_t(data[2]) << 16 | uint32_t(data[3]) << 24;
}

void append_word(std::vector<uint8_t>& data, uint32_t value) {
    for (unsigned i = 0; i < 4; ++i) data.push_back(static_cast<uint8_t>(value >> (i * 8)));
}
}

bool Volume::valid_path(std::string_view path) {
    if (path.empty() || path.size() >= kFsPathBuffer || path.front() != '/') return false;
    if (path == "/") return true;
    if (path.back() == '/') return false;
    size_t start = 1;
    while (start < path.size()) {
        const size_t end = path.find('/', start);
        const auto part = path.substr(start, end - start);
        if (part.empty() || part == "." || part == ".." ||
            !std::all_of(part.begin(), part.end(), is_path_character)) return false;
        if (end == std::string_view::npos) break;
        start = end + 1;
    }
    return true;
}

bool Volume::decode(const std::vector<uint8_t>& image, Entries& entries) {
    if (image.empty()) return true;
    if (image.size() < 8 || image.size() > kVolumeImageLimit || read_word(image.data()) != kVolumeMagic) return false;
    const size_t count = read_word(image.data() + 4);
    if (count > kNodeLimit) return false;
    size_t offset = 8;
    size_t total_bytes = 0;
    for (size_t i = 0; i < count; ++i) {
        if (image.size() - offset < 12) return false;
        const uint32_t type = read_word(image.data() + offset);
        const size_t path_size = read_word(image.data() + offset + 4);
        const size_t data_size = read_word(image.data() + offset + 8);
        offset += 12;
        if (type > 1 || (type == 1 && data_size != 0) || data_size > kFsFileLimit ||
            data_size > kDataLimit - total_bytes ||
            path_size > image.size() - offset || data_size > image.size() - offset - path_size) return false;
        const std::string_view path(reinterpret_cast<const char*>(image.data() + offset), path_size);
        if (!valid_path(path) || path == "/") return false;
        offset += path_size;
        Node node{type == 1, {image.data() + offset, image.data() + offset + data_size}};
        if (!entries.emplace(std::string(path), std::move(node)).second) return false;
        offset += data_size;
        total_bytes += data_size;
    }
    if (offset != image.size()) return false;
    for (const auto& item : entries) {
        const auto parent = parent_path(item.first);
        if (parent == "/") continue;
        const auto found = entries.find(parent);
        if (found == entries.end() || !found->second.directory) return false;
    }
    return true;
}

uint32_t Volume::mount(VolumeStore& store) {
    if (mounted_) return 0;
    std::vector<uint8_t> image;
    Entries loaded;
    if (!store.read_volume(image) || !decode(image, loaded)) return kStorageError;
    entries_ = std::move(loaded);
    mounted_ = true;
    return 0;
}

uint32_t Volume::commit(VolumeStore& store) {
    if (!dirty_) return 0;
    std::vector<uint8_t> image;
    append_word(image, kVolumeMagic);
    append_word(image, static_cast<uint32_t>(entries_.size()));
    for (const auto& item : entries_) {
        append_word(image, item.second.directory ? 1 : 0);
        append_word(image, static_cast<uint32_t>(item.first.size()));
        append_word(image, static_cast<uint32_t>(item.second.data.size()));
        image.insert(image.end(), item.first.begin(), item.first.end());
        image.insert(image.end(), item.second.data.begin(), item.second.data.end());
    }
    if (!store.commit_volume(image)) return kStorageError;
    dirty_ = false;
    return 0;
}

Volume::Node* Volume::find(std::string_view path) {
    if (path == "/") return &root_;
    const auto found = entries_.find(path);
    return found == entries_.end() ? nullptr : &found->second;
}

size_t Volume::data_size() const {
    size_t total = 0;
    for (const auto& item : entries_) total += item.second.data.size();
    return total;
}

uint32_t Volume::create(std::string_view path, bool directory, uint64_t size) {
    if (!valid_path(path)) return kInvalidPath;
    if (find(path)) return fs_result(2);
    const auto* parent = find(parent_path(path));
    if (!parent || !parent->directory) return fs_result(1);
    if (entries_.size() >= kNodeLimit || size > kFsFileLimit || size > kDataLimit - data_size()) return kNoSpace;
    entries_.emplace(std::string(path), Node{directory, std::vector<uint8_t>(static_cast<size_t>(size))});
    modified();
    return 0;
}

uint32_t Volume::resize(Node& file, uint64_t size) {
    if (size > kFsFileLimit || size > kDataLimit - data_size() + file.data.size()) return kNoSpace;
    if (file.data.size() != size) {
        file.data.resize(static_cast<size_t>(size));
        modified();
    }
    return 0;
}
}
