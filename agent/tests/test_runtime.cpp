// Copyright (c) 2026-2027 zbc
// AdapterRuntime 测试：隔离、心跳、safe_action 优先、generation、阻塞检测。
#include <atomic>
#include <cstdlib>
#include <chrono>
#include <cstdio>
#include <memory>
#include <string>
#include <thread>

#include "urc/robot_adapter.h"

namespace {

class FakeAdapter final : public urc::IRobotAdapter {
public:
    bool init(const urc::AdapterConfig& cfg, std::string& err) override {
        (void)err;
        cfg_ = cfg;
        cap_.robot_id = "fake";
        cap_.joint_order = {"j0"};
        cap_.channels = {{"x", -1, 1, 1}};
        cap_.mode_ids = {0};
        cap_.canonical_json = "{}";
        return true;
    }
    const urc::Capability& capability() const override { return cap_; }
    void on_enter_armed() override { armed = true; }
    void on_disarm() override { armed = false; }
    void apply_command(const urc::AdapterCommand& cmd) override {
        if (block_next_ms > 0) {
            block_started = true;
            std::this_thread::sleep_for(std::chrono::milliseconds(block_next_ms));
            block_next_ms = 0;
            block_finished = true;
        }
        last_x = cmd.axes.empty() ? 0.f : cmd.axes[0];
        last_generation = cmd.generation;
    }
    void safe_action(urc::SafeAction action) override {
        last_action.store(static_cast<int>(action));
        safe_seen = true;
    }
    void on_mode_change(uint32_t) override {}
    urc::TelemetryView telemetry() const override {
        urc::TelemetryView t;
        t.x = last_x;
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
    std::atomic<float> last_x{0.f};
    std::atomic<uint64_t> last_generation{0};
    std::atomic<int> last_action{static_cast<int>(urc::SafeAction::kZero)};
    std::atomic<bool> safe_seen{false};
    std::atomic<bool> block_started{false};
    std::atomic<bool> block_finished{false};
    std::atomic<int> block_next_ms{0};
    bool armed = false;
};

void check(bool cond, const char* what) {
    if (!cond) {
        std::fprintf(stderr, "runtime test failed: %s\n", what);
        std::exit(1);
    }
}

bool wait_for(const std::atomic<bool>& flag, int timeout_ms) {
    for (int i = 0; i < timeout_ms; ++i) {
        if (flag.load()) return true;
        std::this_thread::sleep_for(std::chrono::milliseconds(1));
    }
    return false;
}

}  // namespace

int main() {
    auto fake = std::make_unique<FakeAdapter>();
    FakeAdapter* raw = fake.get();
    urc::AdapterRuntime runtime(std::move(fake));
    urc::AdapterConfig cfg;
    cfg.capability = "unused";
    std::string err;
    check(runtime.start(cfg, err), "start");

    urc::AdapterCommand cmd;
    cmd.axes = {0.5f};

    // 命令带 generation；safe 后新命令 generation 必须递增
    runtime.submit(cmd);
    std::this_thread::sleep_for(std::chrono::milliseconds(30));
    const uint64_t first_gen = raw->last_generation.load();
    auto gen = runtime.generation();
    runtime.safe(urc::SafeAction::kEstop);
    check(wait_for(raw->safe_seen, 1000), "safe_seen");
    check(raw->last_action.load() == static_cast<int>(urc::SafeAction::kEstop), "estop action");
    check(runtime.generation() == gen + 1, "generation");
    runtime.submit(cmd);
    std::this_thread::sleep_for(std::chrono::milliseconds(30));
    check(raw->last_generation.load() > first_gen, "stamped generation");

    // 适配器阻塞 200ms → 心跳超时，stall 可被 server 检测
    raw->block_next_ms = 200;
    runtime.submit(cmd);
    check(wait_for(raw->block_started, 1000), "block_started");
    std::this_thread::sleep_for(std::chrono::milliseconds(80));
    check(runtime.stalled(50), "stalled");
    check(wait_for(raw->block_finished, 1000), "block_finished");

    runtime.stop();
    std::puts("runtime tests ok");
    return 0;
}

