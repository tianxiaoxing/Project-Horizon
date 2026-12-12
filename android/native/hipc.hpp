// SPDX-License-Identifier: MIT
#pragma once
#include "media.hpp"
#include "menu_session.hpp"
#include <array>
#include <cstddef>
#include <cstdint>
#include <memory>
#include <string_view>

namespace hnr {
constexpr uint32_t kernel_result(uint32_t description) { return (description << 9) | 1; }
constexpr uint32_t kWaitTimedOut = kernel_result(117);

class IpcPort : public VolumeStore {
public:
    virtual ~IpcPort() = default;
    virtual const uint8_t* read(uint64_t address, size_t size) const = 0;
    virtual uint8_t* write(uint64_t address, size_t size) = 0;
    virtual bool audio(const PcmBlock& samples, unsigned rate, unsigned channels, uint64_t& end_frame) = 0;
    virtual uint64_t audio_played_frames() = 0;
};

class IpcSession {
public:
    explicit IpcSession(bool trace = false, MenuSession* menu = nullptr) : trace_(trace), menu_(menu) {}
    bool mount_menu(const uint8_t* image, size_t size,VolumeStore& store) {
        if (menu_->game()) return !volume_.mount(store);
        if (!menu_->loader) return !volume_.mount_application(store,image,size);
        if (menu_->system_entry) {
            const auto& hb=menu_->programs.at("hbmenu.nro");
            volume_.mount_menu(hb.data(), hb.size(), {});
        } else volume_.mount_menu(image, size, menu_->programs);
        return true;
    }
    bool commit_application(VolumeStore& store) { return !volume_.commit(store); }
    uint8_t* shared_region(uint64_t handle, uint64_t size);
    const std::string& last_request() const { return last_request_; }
    bool connected_vi_producer() const { return connected_vi_producer_; }
    static constexpr unsigned page_size = 0x1000;
    uint32_t connect(std::string_view port, uint64_t& out_handle);
    uint32_t close(uint64_t handle);
    uint32_t transfer(uint32_t length, uint64_t& handle);
    uint32_t reset_signal(uint64_t handle, IpcPort& port);
    uint32_t poll_events(const uint64_t* handles, size_t count, IpcPort& port, uint64_t& index);
    uint32_t send(uint64_t handle, uint8_t* buffer, size_t size, IpcPort& port);

private:
    enum class Endpoint { closed, sm, set, audio_manager, audio_out, audio_event, fs,
                          time, system_clock, steady_clock, timezone, vi_root, vi_app, vi_relay, nv, nv_transfer,
                          applet, applet_event, hid, hid_resource, hid_memory, settings, pl, font_memory, applications, account, profile, offline_ssl, power, apm, apm_session };
    struct AudioBuffer { uint64_t tag = 0; uint64_t end_frame = 0; };
    struct AudioStream {
        bool started = false;
        bool signaled = false;
        std::array<AudioBuffer, 8> buffers{};
        size_t count = 0;
        size_t ready = 0;

        void update(uint64_t played);
        void detach();
    };
    enum class FsKind { closed, proxy, filesystem, file, directory, save_reader };
    struct FsObject {
        FsKind kind;
        Volume::Node* node;
        uint32_t mode;
        Volume* volume = nullptr;
        std::vector<Volume::DirectoryEntry> children;
        size_t cursor = 0;

        FsObject(FsKind type = FsKind::closed, Volume::Node* target = nullptr, uint32_t access = 0)
            : kind(type), node(target), mode(access) {}
    };
    struct FsDomain {
        std::map<uint32_t, FsObject> objects;
        uint32_t next_object = 2;
        bool initialized = false;
    };
    struct Display {
        uint64_t id = 0;
        uint32_t producer = 0;
        uint32_t references[2]{};
        bool connected = false;
        struct Slot { uint32_t map = 0, offset = 0; };
        std::array<Slot, 3> slots{};
        unsigned next = 0, dequeued = slots.size();
    };
    struct Entry {
        Endpoint endpoint = Endpoint::closed;
        bool initialized = false;
        bool disconnected = false;
        uint32_t transfer_size = 0;
        std::shared_ptr<AudioStream> audio;
        std::shared_ptr<FsDomain> fs;
        std::shared_ptr<Display> display;
    };
    std::map<uint32_t, Entry> handles_;
    uint32_t next_handle_ = 0x100;
    uint32_t next_display_id_ = 1;
    Volume volume_;
    std::map<uint64_t, Volume> system_saves_;
    bool trace_;
    MenuSession* menu_;
    uint32_t send_menu(Entry& entry, uint8_t* page, size_t size, IpcPort& port);
    bool connected_vi_producer_ = false;
    std::string last_request_;
    struct Allocation { uint32_t size; uint64_t address; };
    std::map<uint32_t, Allocation> maps_;
    uint32_t next_map_ = 1;
    bool nvmap_open_ = false, nvctrl_open_ = false;
    uint32_t send_nv(Entry& entry, uint8_t* page, size_t size, IpcPort& port);
    uint32_t produce(Display& display, uint32_t code, const uint8_t* fields, size_t bytes,
                     uint8_t* output, size_t capacity, IpcPort& port);
    uint32_t send_vi(Entry& entry, uint8_t* page, size_t size, IpcPort& port);

    bool fs_node_open(const Volume::Node* node) const;
    uint32_t send_fs(Entry& entry, uint8_t* page, size_t size, IpcPort& port);
    Entry* lookup(uint64_t handle);
    uint32_t open(Endpoint endpoint, uint64_t& out_handle);
};
}
