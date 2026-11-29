// Copyright (c) 2026-2027 zbc
// SimAdapter 单元测试：capability/命令映射/状态/视频/安全动作（NDEBUG-safe）。
#include <cstdio>
#include <cstdlib>
#include <string>

#include "urc/robot_adapter.h"

#ifndef URC_EXAMPLES_DIR
#define URC_EXAMPLES_DIR "protocol/examples"
#endif

namespace {

void check(bool cond, const char* what) {
    if (!cond) {
        std::fprintf(stderr, "adapter test failed: %s\n", what);
        std::exit(1);
    }
}

void test_sim_capability_and_command() {
    urc::AdapterConfig cfg;
    cfg.capability = std::string(URC_EXAMPLES_DIR) + "/capability.mock_quadruped.json";
    cfg.camera = true;
    auto adapter = urc::make_sim_adapter();
    std::string err;
    check(adapter->init(cfg, err), "init");
    const auto& cap = adapter->capability();
    check(cap.joint_order.size() == 16, "joint count");
    check(cap.channels.size() == 4, "channel count");
    check(cap.video_w > 0 && cap.video_h > 0, "video dims");
    check(adapter->model_meta().joint_order == cap.joint_order, "meta joint order");

    urc::AdapterCommand cmd;
    cmd.mode = cap.mode_ids.front();
    cmd.axes = {0.5f, -0.5f, 0.25f, 0.0f};
    adapter->apply_command(cmd);
    auto telem = adapter->telemetry();
    check(telem.x == 0.5f && telem.y == -0.5f && telem.yaw == 0.25f, "command mapping");

    adapter->safe_action(urc::SafeAction::kZero);
    telem = adapter->telemetry();
    check(telem.x == 0.0f, "zero action");
    auto frame = adapter->next_video();
    check(frame.has_value(), "video frame");
    check(frame->rgb888.size() == static_cast<size_t>(frame->width) * frame->height * 3, "video bytes");
}

void test_sim_no_media_rejected_with_camera() {
    urc::AdapterConfig cfg;
    cfg.capability = std::string(URC_EXAMPLES_DIR) + "/capability.reference_agent.json";
    cfg.camera = true;
    cfg.strict_media = true;
    auto adapter = urc::make_sim_adapter();
    std::string err;
    check(!adapter->init(cfg, err), "camera without streams must fail");
}

}  // namespace

int main() {
    test_sim_capability_and_command();
    test_sim_no_media_rejected_with_camera();
    std::puts("adapter tests ok");
    return 0;
}
