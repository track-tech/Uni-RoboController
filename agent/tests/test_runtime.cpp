// Copyright (c) 2026-2027 zbc
// AdapterRuntime 测试：隔离、心跳、safe_action 优先、generation、视频。
#include <cassert>
#include <chrono>
#include <cstdio>
#include <memory>
#include <string>
#include <thread>

#include "urc/robot_adapter.h"

#ifndef URC_EXAMPLES_DIR
#define URC_EXAMPLES_DIR "protocol/examples"
#endif

namespace {

class FakeAdapter final : public urc::IRobotAdapter {
public:
    bool init(const urc::AdapterConfig& cfg, std::string& err) override {
        (void)err;
        cap_.robot_id = "fake";
        cap_.joint_order = {"j0"};
        cap_.channels = {{"x", -1, 1, 1}};
        cap_.mode_ids = {0};
        cap_.canonical_json = "{}";
        cfg_ = cfg;
        return true;
    }
    const urc::Capability& capability() const override { return cap_; }
    void on_enter_armed() override { armed = true; }
    void on_disarm() override { armed = false; }
    void apply_command(const urc::AdapterCommand& cmd) override {
        if (block_next_ms > 0) {
            std::this_thread::sleep_for(std::chrono::milliseconds(block_next_ms));
            block_next_ms = 0;
        }
        last = cmd;
    }
    void safe_action(urc::SafeAction action) override { last_action = action; }
    void on_mode_change(uint32_t) override {}
    urc::TelemetryView telemetry() const override {
        urc::TelemetryView t;
        t.x = last.axes.empty() ? 0.f : last.axes[0];
        return t;
    }
    urc::ModelStateView model_state() const override {
        urc::ModelStateView s;
        s.joint_pos = {0.f};
        return s;
    }
    urc::ModelMeta model_meta() const override { return {}; }
    std::optional<urc::VideoFrame> next_video() override { return std::nullopt; }
    urc::Health health() const override { return {true, "fake"}; }

    urc::AdapterConfig cfg_{};
    urc::Capability cap_;
    urc::AdapterCommand last;
    urc::SafeAction last_action = urc::SafeAction::kZero;
    int block_next_ms = 0;
    bool armed = false;
};

}  // namespace

int main() {
    auto fake = std::make_unique<FakeAdapter>();
    FakeAdapter* raw = fake.get();
    urc::AdapterRuntime runtime(std::move(fake));
    urc::AdapterConfig cfg;
    cfg.capability = "unused";
    std::string err;
    assert(runtime.start(cfg, err));

    // safe_action 优先且递增 generation
    urc::AdapterCommand cmd;
    cmd.axes = {0.5f};
    runtime.submit(cmd);
    std::this_thread::sleep_for(std::chrono::milliseconds(50));
    auto gen = runtime.generation();
    runtime.safe(urc::SafeAction::kEstop);
    std::this_thread::sleep_for(std::chrono::milliseconds(50));
    assert(raw->last_action == urc::SafeAction::kEstop);
    assert(runtime.generation() == gen + 1);

    // 适配器阻塞 >50ms → stall 可被 server 检测
    raw->block_next_ms = 200;
    runtime.submit(cmd);
    std::this_thread::sleep_for(std::chrono::milliseconds(80));
    assert(runtime.stalled(50));

    std::this_thread::sleep_for(std::chrono::milliseconds(200));
    runtime.stop();
    std::puts("runtime tests ok");
    return 0;
}
