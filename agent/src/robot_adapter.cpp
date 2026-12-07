// Copyright (c) 2026-2027 zbc
// 适配器运行时与 SimAdapter（S2 参考实现）。
#include "urc/robot_adapter.h"

#include <openssl/evp.h>

#include <algorithm>
#include <chrono>
#include <cmath>
#include <fstream>
#include <random>
#include <span>
#include <chrono>

#include "nlohmann/json.hpp"
#include "urc/crc32c.h"


namespace urc {
namespace {

uint64_t now_ms() {
    using namespace std::chrono;
    return duration_cast<milliseconds>(steady_clock::now().time_since_epoch()).count();
}
uint64_t now_us() {
    using namespace std::chrono;
    return duration_cast<microseconds>(steady_clock::now().time_since_epoch()).count();
}

std::array<uint8_t, 32> sha256(std::span<const uint8_t> data) {
    std::array<uint8_t, 32> out{};
    unsigned int len = 0;
    EVP_Digest(data.data(), data.size(), out.data(), &len, EVP_sha256(), nullptr);
    return out;
}

class SimAdapter final : public IRobotAdapter {
public:
    bool init(const AdapterConfig& cfg, std::string& err) override {
        cfg_ = cfg;
        unhealthy_ = cfg.unhealthy;
        started_us_ = now_us();
        if (!load_capability(cfg.capability, err)) return false;
        if (cfg_.strict_media) {
            const bool has_stream = !cap_.streams.empty();
            if (cfg_.camera && !has_stream) {
                err = "camera enabled but capability declares no streams";
                return false;
            }
            if (!cfg_.camera && has_stream) {
                err = "capability declares streams but camera is disabled";
                return false;
            }
        }
        axes_.assign(cap_.channels.size(), 0.0f);
        stall_ms_ = cfg_.stall_ms;
        return true;
    }

    const Capability& capability() const override { return cap_; }
    void on_enter_armed() override {}
    void on_disarm() override { std::fill(axes_.begin(), axes_.end(), 0.0f); }
    void apply_command(const AdapterCommand& cmd) override {
        if (cmd.axes.size() != cap_.channels.size()) return;
        if (stall_ms_ > 0) {
            int ms = stall_ms_;
            stall_ms_ = 0;
            std::this_thread::sleep_for(std::chrono::milliseconds(ms));
        }
        for (size_t i = 0; i < cmd.axes.size(); ++i) {
            const auto& ch = cap_.channels[i];
            axes_[i] = std::clamp(cmd.axes[i], ch.lo, ch.hi);
        }
        mode_ = cmd.mode;
        buttons_ = cmd.buttons;
    }
    void safe_action(SafeAction action) override {
        std::fill(axes_.begin(), axes_.end(), 0.0f);
        if (action == SafeAction::kEstop) estop_ = true;
    }
    void on_mode_change(uint32_t mode) override { mode_ = mode; }

    TelemetryView telemetry() const override {
        TelemetryView t;
        t.battery_pct = 88;
        t.x = axes_.size() > 0 ? axes_[0] : 0;
        t.y = axes_.size() > 1 ? axes_[1] : 0;
        t.yaw = axes_.size() > 2 ? axes_[2] : 0;
        t.policy_name = cfg_.policy_name;
        return t;
    }

    ModelStateView model_state() const override {
        ModelStateView s;
        s.flags = 0x04;
        s.root_pos[0] = cfg_.root_x;
        s.root_pos[1] = cfg_.root_y;
        s.root_pos[2] = cfg_.root_z;
        float half_yaw = cfg_.root_yaw * 0.5f;
        s.root_quat[0] = std::cos(half_yaw);
        s.root_quat[1] = 0.0f;
        s.root_quat[2] = 0.0f;
        s.root_quat[3] = std::sin(half_yaw);
        s.joint_pos.resize(cap_.joint_order.size());
        double t = static_cast<double>(now_us()) / 1e6;
        for (size_t i = 0; i < s.joint_pos.size(); ++i) {
            float value = static_cast<float>(0.2 * std::sin(t * 2.0 + static_cast<double>(i)));
            if (i < joint_ranges_.size()) {
                value = std::clamp(value, joint_ranges_[i].first, joint_ranges_[i].second);
            }
            s.joint_pos[i] = value;
        }
        return s;
    }
    ModelMeta model_meta() const override { return meta_; }

    std::optional<VideoFrame> next_video() override {
        if (cap_.streams.empty()) return std::nullopt;
        VideoFrame f;
        f.width = cap_.video_w;
        f.height = cap_.video_h;
        f.fps = static_cast<uint8_t>(cap_.video_fps);
        f.rgb888.resize(static_cast<size_t>(f.width) * f.height * 3);
        for (int y = 0; y < f.height; ++y) {
            for (int x = 0; x < f.width; ++x) {
                size_t o = (static_cast<size_t>(y) * f.width + x) * 3;
                f.rgb888[o] = static_cast<uint8_t>(x * 255 / std::max(1, f.width));
                f.rgb888[o + 1] = static_cast<uint8_t>(y * 255 / std::max(1, f.height));
                f.rgb888[o + 2] = 128;
            }
        }
        return f;
    }
    Health health() const override {
        bool bad = unhealthy_;
        if (!bad && cfg_.unhealthy_after_ms > 0 &&
            now_us() - started_us_ >= static_cast<uint64_t>(cfg_.unhealthy_after_ms) * 1000) {
            bad = true;
        }
        return {!bad, bad ? "sim adapter unhealthy" : "sim"};
    }

private:
    bool load_capability(const std::string& path, std::string& err) {
        std::ifstream in(path);
        if (!in) {
            err = "cannot open capability: " + path;
            return false;
        }
        nlohmann::json j;
        try {
            in >> j;
        } catch (const std::exception& exc) {
            err = std::string("bad capability json: ") + exc.what();
            return false;
        }
        cap_.robot_id = j.value("robot_id", "mock-quadruped");
        cap_.name = j.value("name", "Mock Robot");
        cap_.form = j.value("form", "quadruped");
        cap_.canonical_json = j.dump();
        auto digest = sha256(std::span<const uint8_t>(
            reinterpret_cast<const uint8_t*>(cap_.canonical_json.data()), cap_.canonical_json.size()));
        cap_.caps_hash = static_cast<uint32_t>(digest[0]) | static_cast<uint32_t>(digest[1]) << 8 |
                         static_cast<uint32_t>(digest[2]) << 16 | static_cast<uint32_t>(digest[3]) << 24;
        if (j.contains("model") && j["model"].contains("joint_order")) {
            for (const auto& name : j["model"]["joint_order"]) cap_.joint_order.push_back(name.get<std::string>());
        }
        std::string joined;
        for (size_t i = 0; i < cap_.joint_order.size(); ++i) {
            if (i) joined.push_back('\n');
            joined += cap_.joint_order[i];
        }
        cap_.joint_hash = crc32c(std::span<const uint8_t>(
            reinterpret_cast<const uint8_t*>(joined.data()), joined.size()));
        // 若 capability 声明了逐关节范围，SimAdapter 必须遵守，避免故意发越界状态。
        joint_ranges_.clear();
        if (j.contains("limits") && j["limits"].contains("joint_ranges")) {
            const auto& ranges = j["limits"]["joint_ranges"];
            if (ranges.is_array() && ranges.size() == cap_.joint_order.size()) {
                for (const auto& r : ranges) {
                    if (!r.is_array() || r.size() != 2 || !r[0].is_number() || !r[1].is_number()) {
                        joint_ranges_.clear();
                        break;
                    }
                    float lo = r[0].get<float>();
                    float hi = r[1].get<float>();
                    if (!(lo <= hi)) {
                        joint_ranges_.clear();
                        break;
                    }
                    joint_ranges_.emplace_back(lo, hi);
                }
            }
        }
        for (const auto& mode : j["control"]["modes"]) {
            cap_.mode_ids.push_back(static_cast<uint8_t>(mode["id"].get<int>()));
        }
        const auto& mode = j["control"]["modes"][0];
        for (const auto& ch : mode["channels"]) {
            Channel c;
            c.id = ch.value("id", "");
            c.lo = ch["range"][0].get<float>();
            c.hi = ch["range"][1].get<float>();
            c.scale = ch.contains("scale") ? ch["scale"].get<float>() : std::max(std::abs(c.lo), std::abs(c.hi));
            cap_.channels.push_back(c);
        }
        if (j.contains("streams") && !j["streams"].empty()) {
            const auto& stream = j["streams"][0];
            for (const auto& codec : stream["codecs"]) {
                if (codec.get<std::string>() == "rgb888") {
                    cap_.streams.push_back(static_cast<uint8_t>(stream.value("id", 0)));
                    break;
                }
            }
            if (!cap_.streams.empty()) {
                if (stream.contains("res") && stream["res"].size() >= 2) {
                    cap_.video_w = stream["res"][0].get<int>();
                    cap_.video_h = stream["res"][1].get<int>();
                }
                if (stream.contains("fps") && !stream["fps"].empty()) {
                    cap_.video_fps = stream["fps"][0].get<int>();
                }
            }
        }
        meta_.joint_order = cap_.joint_order;
        return true;
    }

    AdapterConfig cfg_;
    Capability cap_;
    ModelMeta meta_;
    std::vector<float> axes_;
    std::vector<std::pair<float, float>> joint_ranges_;
    uint32_t mode_ = 0;
    uint64_t buttons_ = 0;
    bool estop_ = false;
    bool unhealthy_ = false;
    uint64_t started_us_ = 0;
    int stall_ms_ = 0;
};

}  // namespace

std::unique_ptr<IRobotAdapter> make_sim_adapter() { return std::make_unique<SimAdapter>(); }

AdapterRuntime::AdapterRuntime(std::unique_ptr<IRobotAdapter> adapter) : adapter_(std::move(adapter)) {}

AdapterRuntime::~AdapterRuntime() { stop(); }

bool AdapterRuntime::start(const AdapterConfig& cfg, std::string& err) {
    if (running_) return true;
    if (!adapter_->init(cfg, err)) return false;
    {
        std::lock_guard<std::mutex> lock(mu_);
        telemetry_ = adapter_->telemetry();
        model_ = adapter_->model_state();
        meta_ = adapter_->model_meta();
        health_ = adapter_->health();
    }
    stop_ = false;
    running_ = true;
    thread_ = std::thread(&AdapterRuntime::run, this);
    return true;
}

void AdapterRuntime::stop() {
    if (!running_) return;
    {
        std::lock_guard<std::mutex> lock(mu_);
        stop_ = true;
    }
    cv_.notify_all();
    if (thread_.joinable()) thread_.join();
    running_ = false;
}

void AdapterRuntime::submit(AdapterCommand cmd) {
    {
        std::lock_guard<std::mutex> lock(mu_);
        if (safe_pending_.load()) return;
        cmd.generation = generation_;
        command_ = std::move(cmd);
        command_pending_ = true;
    }
    cv_.notify_all();
}

void AdapterRuntime::safe(SafeAction action) {
    {
        std::lock_guard<std::mutex> lock(mu_);
        command_pending_ = false;
        safe_action_.store(static_cast<int>(action));
        safe_pending_.store(true);
        ++generation_;
    }
    cv_.notify_all();
}

void AdapterRuntime::enter_armed() {
    armed_pending_.store(true);
    cv_.notify_all();
}

void AdapterRuntime::disarm() {
    disarm_pending_.store(true);
    cv_.notify_all();
}

void AdapterRuntime::mode(uint32_t mode) {
    mode_.store(mode);
    mode_pending_.store(true);
    cv_.notify_all();
}

TelemetryView AdapterRuntime::telemetry() const {
    std::lock_guard<std::mutex> lock(mu_);
    return telemetry_;
}
ModelStateView AdapterRuntime::model_state() const {
    std::lock_guard<std::mutex> lock(mu_);
    return model_;
}
ModelMeta AdapterRuntime::model_meta() const {
    std::lock_guard<std::mutex> lock(mu_);
    return meta_;
}
Health AdapterRuntime::health() const {
    std::lock_guard<std::mutex> lock(mu_);
    return health_;
}
uint64_t AdapterRuntime::heartbeat() const { return heartbeat_.load(); }
uint64_t AdapterRuntime::generation() const {
    std::lock_guard<std::mutex> lock(mu_);
    return generation_;
}
bool AdapterRuntime::stalled(uint32_t threshold_ms) const {
    uint64_t hb = heartbeat_.load();
    return hb != 0 && now_ms() - hb > threshold_ms;
}

std::optional<VideoFrame> AdapterRuntime::next_video() {
    std::lock_guard<std::mutex> lock(mu_);
    if (!video_ready_.load()) return std::nullopt;
    video_ready_.store(false);
    return video_;
}

void AdapterRuntime::run() {
    using namespace std::chrono_literals;
    while (true) {
        SafeAction safe = SafeAction::kZero;
        bool do_safe = false, do_armed = false, do_disarm = false, do_mode = false, do_cmd = false;
        AdapterCommand cmd;
        uint32_t mode = 0;
        {
            std::unique_lock<std::mutex> lock(mu_);
            cv_.wait_for(lock, 10ms, [this] {
                return stop_ || safe_pending_.load() || command_pending_ || armed_pending_.load() ||
                       disarm_pending_.load() || mode_pending_.load();
            });
            if (stop_) break;
            if (safe_pending_.exchange(false)) {
                do_safe = true;
                safe = static_cast<SafeAction>(safe_action_.load());
                command_pending_ = false;
            }
            if (armed_pending_.exchange(false)) do_armed = true;
            if (disarm_pending_.exchange(false)) do_disarm = true;
            if (mode_pending_.exchange(false)) {
                do_mode = true;
                mode = mode_.load();
            }
            if (!do_safe && command_pending_) {
                if (command_.generation == generation_) {
                    do_cmd = true;
                    cmd = command_;
                }
                command_pending_ = false;
            }
        }

        if (do_safe) adapter_->safe_action(safe);
        if (do_disarm) adapter_->on_disarm();
        if (do_armed) adapter_->on_enter_armed();
        if (do_mode) adapter_->on_mode_change(mode);
        if (do_cmd) {
            const auto start = std::chrono::steady_clock::now();
            adapter_->apply_command(cmd);
            const auto elapsed = std::chrono::duration_cast<std::chrono::microseconds>(
                std::chrono::steady_clock::now() - start);
            if (elapsed > std::chrono::milliseconds(2)) {
                apply_slow_.store(apply_slow_.load() + 1);
            }
        }

        auto telem = adapter_->telemetry();
        auto model = adapter_->model_state();
        auto health = adapter_->health();
        std::optional<VideoFrame> frame;
        if (!do_safe) frame = adapter_->next_video();
        {
            std::lock_guard<std::mutex> lock(mu_);
            telemetry_ = telem;
            model_ = model;
            health_ = health;
            if (frame.has_value()) {
                video_ = std::move(*frame);
                video_ready_.store(true);
            }
            ++heartbeat_;
            heartbeat_.store(now_ms());
        }
    }
}

}  // namespace urc

