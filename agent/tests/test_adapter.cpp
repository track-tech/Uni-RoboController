// Copyright (c) 2026-2027 zbc
// SimAdapter 单元测试：capability/命令映射/状态/视频/安全动作。
#include <cassert>
#include <cstdio>
#include <string>

#include "urc/robot_adapter.h"

#ifndef URC_EXAMPLES_DIR
#define URC_EXAMPLES_DIR "protocol/examples"
#endif

namespace {

void test_sim_capability_and_command() {
    urc::AdapterConfig cfg;
    cfg.capability = std::string(URC_EXAMPLES_DIR) + "/capability.mock_quadruped.json";
    cfg.camera = true;
    auto adapter = urc::make_sim_adapter();
    std::string err;
    const bool ok = adapter->init(cfg, err);
    assert(ok);
    if (!ok) return;
    const auto& cap = adapter->capability();
    assert(cap.joint_order.size() == 16);
    assert(cap.channels.size() == 4);
    assert(cap.video_w > 0 && cap.video_h > 0);

    urc::AdapterCommand cmd;
    cmd.mode = cap.mode_ids.front();
    cmd.axes = {0.5f, -0.5f, 0.25f, 0.0f};
    adapter->apply_command(cmd);
    auto telem = adapter->telemetry();
    assert(telem.x == 0.5f);
    assert(telem.y == -0.5f);
    assert(telem.yaw == 0.25f);

    adapter->safe_action(urc::SafeAction::kZero);
    telem = adapter->telemetry();
    assert(telem.x == 0.0f);
    auto frame = adapter->next_video();
    assert(frame.has_value());
    assert(frame->rgb888.size() == static_cast<size_t>(frame->width) * frame->height * 3);
}

void test_sim_no_media_rejected_with_camera() {
    urc::AdapterConfig cfg;
    cfg.capability = std::string(URC_EXAMPLES_DIR) + "/capability.reference_agent.json";
    cfg.camera = true;
    cfg.strict_media = true;
    auto adapter = urc::make_sim_adapter();
    std::string err;
    const bool ok = adapter->init(cfg, err);
    assert(!ok);
    if (ok) return;
}

}  // namespace

int main() {
    test_sim_capability_and_command();
    test_sim_no_media_rejected_with_camera();
    std::puts("adapter tests ok");
    return 0;
}
