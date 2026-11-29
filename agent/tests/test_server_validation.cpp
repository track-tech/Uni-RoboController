// Copyright (c) 2026-2027 zbc
// 服务端适配器输出契约测试：joint_order 不一致必须拒绝启动。
#include <cstdio>
#include <limits>
#include <memory>
#include <stdexcept>
#include <string>

#include "urc/server_core.h"

namespace {

class BadMetaAdapter final : public urc::IRobotAdapter {
public:
    bool init(const urc::AdapterConfig&, std::string&) override {
        cap_.robot_id = "bad";
        cap_.joint_order = {"a"};
        cap_.channels = {{"x", -1, 1, 1}};
        cap_.mode_ids = {0};
        cap_.canonical_json = "{}";
        meta_.joint_order = {"b"};
        return true;
    }
    const urc::Capability& capability() const override { return cap_; }
    void on_enter_armed() override {}
    void on_disarm() override {}
    void apply_command(const urc::AdapterCommand&) override {}
    void safe_action(urc::SafeAction) override {}
    void on_mode_change(uint32_t) override {}
    urc::TelemetryView telemetry() const override { return {}; }
    urc::ModelStateView model_state() const override {
        urc::ModelStateView s;
        s.joint_pos = {0.f};
        return s;
    }
    urc::ModelMeta model_meta() const override { return meta_; }
    std::optional<urc::VideoFrame> next_video() override { return std::nullopt; }
    urc::Health health() const override { return {true, "bad"}; }

    urc::Capability cap_;
    urc::ModelMeta meta_;
};

}  // namespace

int main() {
    urc::ServerConfig cfg;
    cfg.bind = "127.0.0.1";
    cfg.ctrl_port = 0;
    cfg.discovery_port = 0;
    bool rejected = false;
    try {
        urc::UrcServer server(cfg, std::make_unique<BadMetaAdapter>());
    } catch (const std::runtime_error&) {
        rejected = true;
    }
    if (!rejected) {
        std::puts("joint_order mismatch was accepted");
        return 1;
    }

    urc::Capability cap;
    cap.joint_order = {"a", "b"};
    cap.video_w = 160;
    cap.video_h = 120;
    cap.video_fps = 10;
    std::string err;
    urc::ModelStateView good;
    good.joint_pos = {0.f, 1.f};
    if (!urc::validate_model_state(cap, good, err)) {
        std::puts("valid model state rejected");
        return 1;
    }
    urc::ModelStateView bad_count;
    bad_count.joint_pos = {0.f};
    if (urc::validate_model_state(cap, bad_count, err)) {
        std::puts("bad joint count accepted");
        return 1;
    }
    urc::ModelStateView nan_state;
    nan_state.joint_pos = {std::numeric_limits<float>::quiet_NaN(), 0.f};
    if (urc::validate_model_state(cap, nan_state, err)) {
        std::puts("NaN joint accepted");
        return 1;
    }
    urc::VideoFrame frame;
    frame.width = 160;
    frame.height = 120;
    frame.fps = 10;
    frame.rgb888.assign(160 * 120 * 3, 0);
    if (!urc::validate_video_frame(cap, frame, err)) {
        std::puts("valid video frame rejected");
        return 1;
    }
    frame.rgb888.pop_back();
    if (urc::validate_video_frame(cap, frame, err)) {
        std::puts("bad video byte size accepted");
        return 1;
    }
    std::puts("server validation tests ok");
    return 0;
}
