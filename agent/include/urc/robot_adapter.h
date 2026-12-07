// Copyright (c) 2026-2027 zbc
// 机器人适配器接口：厂商只实现机器人侧，不接触网络/会话/安全状态机。
#pragma once

#include <array>
#include <atomic>
#include <condition_variable>
#include <cstdint>
#include <memory>
#include <mutex>
#include <optional>
#include <string>
#include <thread>
#include <vector>

namespace urc {

struct AdapterConfig {
    std::string capability;
    bool camera = false;
    bool stale_state = false;
    bool strict_media = true;
    std::string policy_name = "sim";
    uint32_t seed = 0xC0FFEEu;
    int stall_ms = 0;  // test hook: block first apply_command
    bool unhealthy = false;  // test hook: health().ok=false
    int unhealthy_after_ms = 0;  // test hook: health fails after N ms
    float root_x = 0.0f, root_y = 0.0f, root_z = 0.3f, root_yaw = 0.0f;
};

enum class SafeAction { kZero, kDamping, kGetDown, kEstop };

struct AdapterCommand {
    uint64_t generation = 0;
    uint32_t mode = 0;
    std::vector<float> axes;
    // URC CTRL buttons[2] 合并为 64 位，低 32 位在前。
    uint64_t buttons = 0;
};

struct TelemetryView {
    uint8_t battery_pct = 0;
    float x = 0, y = 0, yaw = 0;
    std::vector<float> joint_q, joint_dq, joint_tau;
    std::string policy_name;
    uint32_t inference_us = 0, episode_len = 0;
};

struct ModelStateView {
    float root_pos[3] = {0, 0, 0.3f};
    float root_quat[4] = {1, 0, 0, 0};
    std::vector<float> joint_pos, joint_vel;
    uint8_t frame_id = 0, flags = 0x04;
};

struct ModelMeta {
    std::string uri;
    std::vector<uint8_t> sha256;
    std::vector<std::string> joint_order;
};

struct VideoFrame {
    int width = 0, height = 0;
    uint8_t fps = 10;
    std::vector<uint8_t> rgb888;
};

struct Health {
    bool ok = true;
    std::string detail;
};

struct Channel {
    std::string id;
    float lo = 0, hi = 0, scale = 0;
};

struct Capability {
    std::string robot_id, name, form;
    std::string canonical_json;
    uint32_t caps_hash = 0, joint_hash = 0;
    std::vector<std::string> joint_order;
    std::vector<Channel> channels;
    std::vector<uint8_t> streams;
    std::vector<uint8_t> mode_ids;
    int video_w = 160, video_h = 120, video_fps = 10;
};

class IRobotAdapter {
public:
    virtual ~IRobotAdapter() = default;
    virtual bool init(const AdapterConfig& cfg, std::string& err) = 0;
    virtual const Capability& capability() const = 0;
    virtual void on_enter_armed() = 0;
    virtual void on_disarm() = 0;
    virtual void apply_command(const AdapterCommand& cmd) = 0;
    virtual void safe_action(SafeAction action) = 0;
    virtual void on_mode_change(uint32_t mode) = 0;
    virtual TelemetryView telemetry() const = 0;
    virtual ModelStateView model_state() const = 0;
    virtual ModelMeta model_meta() const = 0;
    virtual std::optional<VideoFrame> next_video() = 0;
    virtual Health health() const = 0;
};

// 控制线程：隔离厂商适配器，server 网络/安全循环不被阻塞。
class AdapterRuntime {
public:
    explicit AdapterRuntime(std::unique_ptr<IRobotAdapter> adapter);
    ~AdapterRuntime();
    AdapterRuntime(const AdapterRuntime&) = delete;
    AdapterRuntime& operator=(const AdapterRuntime&) = delete;

    bool start(const AdapterConfig& cfg, std::string& err);
    void stop();

    const Capability& capability() const { return adapter_->capability(); }
    void submit(AdapterCommand cmd);
    void safe(SafeAction action);
    void enter_armed();
    void disarm();
    void mode(uint32_t mode);

    TelemetryView telemetry() const;
    ModelStateView model_state() const;
    ModelMeta model_meta() const;
    std::optional<VideoFrame> next_video();
    Health health() const;
    uint64_t heartbeat() const;
    uint64_t generation() const;
    uint64_t apply_slow() const { return apply_slow_.load(); }
    bool stalled(uint32_t threshold_ms) const;

private:
    void run();

    std::unique_ptr<IRobotAdapter> adapter_;
    mutable std::mutex mu_;
    std::condition_variable cv_;
    std::thread thread_;
    bool running_ = false;
    bool stop_ = false;
    bool command_pending_ = false;
    AdapterCommand command_;
    std::atomic<bool> safe_pending_{false};
    std::atomic<int> safe_action_{static_cast<int>(SafeAction::kZero)};
    std::atomic<bool> armed_pending_{false};
    std::atomic<bool> disarm_pending_{false};
    std::atomic<bool> mode_pending_{false};
    std::atomic<uint32_t> mode_{0};
    uint64_t generation_ = 0;
    std::atomic<uint64_t> heartbeat_{0};
    std::atomic<uint64_t> apply_slow_{0};
    mutable TelemetryView telemetry_;
    mutable ModelStateView model_;
    mutable ModelMeta meta_;
    mutable Health health_;
    std::atomic<bool> video_ready_{false};
    VideoFrame video_;
};

std::unique_ptr<IRobotAdapter> make_sim_adapter();

}  // namespace urc
