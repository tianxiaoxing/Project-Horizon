// SPDX-License-Identifier: MIT
#include "storage.hpp"
#include <algorithm>
#include <chrono>
#include <utility>

namespace hnr {
namespace {
constexpr uint32_t kLegacyVolumeMagic = 0x31464e48; // HNF1
constexpr uint32_t kVolumeMagic = 0x32464e48; // HNF2
constexpr uint32_t kSystemVolumeMagic = 0x31534e48; // HNS1: capacity followed by the HNF2 filesystem.
constexpr size_t kLegacyEntryHeader = 12;
constexpr size_t kEntryHeader = 36;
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

uint64_t read_double_word(const uint8_t* data) {
    return uint64_t(read_word(data)) | uint64_t(read_word(data + 4)) << 32;
}

uint64_t seconds_since_epoch() {
    using namespace std::chrono;
    const auto now = duration_cast<seconds>(system_clock::now().time_since_epoch()).count();
    return now > 0 ? static_cast<uint64_t>(now) : 0;
}

void append_word(std::vector<uint8_t>& data, uint32_t value) {
    for (unsigned i = 0; i < 4; ++i) data.push_back(static_cast<uint8_t>(value >> (i * 8)));
}
void append_double_word(std::vector<uint8_t>& data, uint64_t value) {
    append_word(data, static_cast<uint32_t>(value));
    append_word(data, static_cast<uint32_t>(value >> 32));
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
    if (image.size() < 8 || image.size() > kVolumeImageLimit) return false;
    const uint32_t magic = read_word(image.data());
    if (magic != kVolumeMagic && magic != kLegacyVolumeMagic) return false;
    const bool legacy = magic == kLegacyVolumeMagic;
    const size_t count = read_word(image.data() + 4);
    if (count > kFsEntryLimit) return false;
    const size_t header_size = legacy ? kLegacyEntryHeader : kEntryHeader;
    size_t offset = 8;
    size_t total_bytes = 0;
    for (size_t i = 0; i < count; ++i) {
        if (image.size() - offset < header_size) return false;
        const auto* header = image.data() + offset;
        const uint32_t type = read_word(header);
        const size_t path_size = read_word(header + 4);
        const size_t data_size = read_word(header + 8);
        const uint64_t created = legacy ? 0 : read_double_word(header + 12);
        const uint64_t modified = legacy ? 0 : read_double_word(header + 20);
        const uint64_t accessed = legacy ? 0 : read_double_word(header + 28);
        offset += header_size;
        if (type > 1 || (type == 1 && data_size != 0) || data_size > kFsFileLimit ||
            data_size > kFsDataLimit - total_bytes ||
            path_size > image.size() - offset || data_size > image.size() - offset - path_size) return false;
        const std::string_view path(reinterpret_cast<const char*>(image.data() + offset), path_size);
        if (!valid_path(path) || path == "/") return false;
        offset += path_size;
        Node node{type == 1, {image.data() + offset, image.data() + offset + data_size},
                  created, modified, accessed};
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

uint32_t Volume::create_system(VolumeStore& store, uint64_t capacity) {
    if (!system_id_ || capacity == 0 || capacity > kFsDataLimit) return fs_result(6001);
    std::vector<uint8_t> existing;
    if (!store.read_volume(system_id_, existing)) return kStorageError;
    if (!existing.empty()) return fs_result(2);
    capacity_ = static_cast<size_t>(capacity);
    dirty_ = true;
    const auto result = commit(store);
    mounted_ = result == 0;
    return result;
}

void Volume::mount_menu(const uint8_t* image, size_t size,
                        const std::map<std::string,std::vector<uint8_t>>& programs) {
    mounted_ = true;
    capacity_ = 48 * 1024 * 1024;
    entries_["/hbmenu.nro"].data.assign(image, image + size);
    entries_["/switch"].directory = true;
    for (const auto& program : programs) entries_["/switch/" + program.first].data = program.second;
}

uint32_t Volume::mount(VolumeStore& store) {
    if (mounted_) return 0;
    std::vector<uint8_t> image;
    Entries loaded;
    if (!store.read_volume(system_id_, image)) return kStorageError;
    if (system_id_) {
        if (image.empty()) return fs_result(1);
        if (image.size() < 16 || read_word(image.data()) != kSystemVolumeMagic) return kStorageError;
        capacity_ = read_word(image.data() + 4);
        if (!capacity_ || capacity_ > kFsDataLimit) return kStorageError;
        image.erase(image.begin(), image.begin() + 8);
    }
    if (!decode(image, loaded)) return kStorageError;
    size_t used = 0;
    for (const auto& item : loaded) used += item.second.data.size();
    if (used > capacity_) return kStorageError;
    entries_ = std::move(loaded);
    mounted_ = true;
    return 0;
}

uint32_t Volume::commit(VolumeStore& store) {
    if (!dirty_) return 0;
    std::vector<uint8_t> image;
    if (system_id_) {
        append_word(image, kSystemVolumeMagic);
        append_word(image, static_cast<uint32_t>(capacity_));
    }
    append_word(image, kVolumeMagic);
    append_word(image, static_cast<uint32_t>(entries_.size()));
    for (const auto& item : entries_) {
        append_word(image, item.second.directory ? 1 : 0);
        append_word(image, static_cast<uint32_t>(item.first.size()));
        append_word(image, static_cast<uint32_t>(item.second.data.size()));
        append_double_word(image, item.second.created);
        append_double_word(image, item.second.modified);
        append_double_word(image, item.second.accessed);
        image.insert(image.end(), item.first.begin(), item.first.end());
        image.insert(image.end(), item.second.data.begin(), item.second.data.end());
    }
    if (!store.commit_volume(system_id_, image)) return kStorageError;
    dirty_ = false;
    return 0;
}

uint32_t Volume::mount_application(VolumeStore& store,const uint8_t* image,size_t size) {
    auto result=mount(store);
    if (result) return result;
    for (const auto* path : {"/switch","/switch/EdiZon"}) {
        if (!find(path) && create(path,true,0)) return kStorageError;
        if (!find(path)->directory) return kStorageError;
    }
    executable_.data.assign(image,image+size);
    return 0;
}

Volume::Node* Volume::find(std::string_view path) {
    if (path=="/switch/EdiZon/EdiZon.nro" && !executable_.data.empty()) return &executable_;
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
    if (entries_.size() >= kFsEntryLimit || size > kFsFileLimit || size > free_space()) return kNoSpace;
    const uint64_t now = seconds_since_epoch();
    entries_.emplace(std::string(path), Node{directory, std::vector<uint8_t>(static_cast<size_t>(size)), now, now, now});
    dirty_ = true;
    return 0;
}

uint32_t Volume::resize(Node& file, uint64_t size) {
    if (size > kFsFileLimit || size > free_space() + file.data.size()) return kNoSpace;
    if (file.data.size() != size) {
        file.data.resize(static_cast<size_t>(size));
        modified(file);
    }
    return 0;
}

uint32_t Volume::remove(std::string_view path, bool directory) {
    if (!valid_path(path) || path == "/") return kInvalidPath;
    const auto found = entries_.find(path);
    if (found == entries_.end() || found->second.directory != directory) return fs_result(1);
    if (directory) {
        const std::string prefix = std::string(path) + '/';
        const auto child = entries_.lower_bound(prefix);
        if (child != entries_.end() && child->first.compare(0, prefix.size(), prefix) == 0) return fs_result(8);
    }
    entries_.erase(found);
    dirty_ = true;
    return 0;
}

uint32_t Volume::rename_file(std::string_view path, std::string_view dest) {
    if (!valid_path(path) || !valid_path(dest) || dest == "/") return kInvalidPath;
    const auto found = entries_.find(path);
    if (found == entries_.end() || found->second.directory) return fs_result(1);
    if (path == dest) return 0;
    if (find(dest)) return fs_result(2);
    const auto* parent = find(parent_path(dest));
    if (!parent || !parent->directory) return fs_result(1);
    std::string key(dest);
    auto handle = entries_.extract(found);
    handle.key() = std::move(key);
    entries_.insert(std::move(handle));
    dirty_ = true;
    return 0;
}

std::vector<Volume::DirectoryEntry> Volume::list(std::string_view path, uint32_t mode) const {
    std::vector<DirectoryEntry> children;
    for (const auto& item : entries_) {
        const auto parent = parent_path(item.first);
        if (parent != path || (mode & (item.second.directory ? 1u : 2u)) == 0) continue;
        const auto name = std::string_view(item.first).substr(parent == "/" ? 1 : parent.size() + 1);
        const size_t size = (mode & (1u << 31)) ? 0 : item.second.data.size();
        children.push_back({std::string(name), item.second.directory, size});
    }
    return children;
}

void Volume::modified(Node& file) {
    file.modified = seconds_since_epoch();
    dirty_ = true;
}

void Volume::accessed(Node& file) {
    file.accessed = seconds_since_epoch();
}
}
