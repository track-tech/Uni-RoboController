// Copyright (c) 2026-2027 zbc
// C++ 服务端核心：发现/认证/会话/控制/遥测/模型/视频/看门狗/急停/注入。
// 协议与安全状态机由本类单点负责；机器人侧通过 IRobotAdapter 接入。
#pragma once

#include <array>
#include <atomic>
#include <cstdint>
#include <map>
#include <memory>
#include <optional>
#include <string>
#include <vector>

#include "urc/crypto.h"
#include "urc/frame.h"
#include "urc/messages.h"
#include "urc/net.h"
#include "urc/robot_adapter.h"

namespace urc {

class ModelHttpServer;

bool validate_model_state(const Capability& cap, const ModelStateView& state, std::string& err);
bool validate_video_frame(const Capability& cap, const VideoFrame& frame, std::string& err);

struct ServerConfig {
    std::string bind = "0.0.0.0";
    uint16_t ctrl_port = 47800;
    uint16_t discovery_port = 47810;
    uint16_t web_port = 47880;
    std::string capability = "protocol/examples/capability.mock_quadruped.json";
    std::string secret_file;
    std::string stats_file;
    bool no_camera = false;
    bool stale_state = false;
    bool verbose = false;
    double drop = 0.0;
    double corrupt_aead = 0.0;
    int hold_next_ms = 0;
    uint32_t seed = 0;
    int watchdog_ms = 300;
    int ctrl_ttl_ms = 200;
    int session_timeout_ms = 5000;
    bool test_hooks = false;
    bool strict_media = true;
    std::string policy_name = "mock";
    std::string adapter = "sim";
    std::string model_zip;
    std::string model_route = "/api/v1/model/m20_piper.zip";
    std::string model_cert;
    std::string model_key;
    std::string model_token;
    bool model_token_auto = false;
    uint64_t model_token_ttl_ms = 0;
    int model_token_uses = -1;
    int adapter_stall_ms = 0;
    bool adapter_unhealthy = false;
    int adapter_unhealthy_after_ms = 0;
    int max_viewers = 4;
    int drop_caps = 0;
    int drop_hello_ack = 0;
    int drop_auth_ok = 0;
    uint32_t seq_limit = 0xF0000000u;
    float adapter_root_x = 0.0f, adapter_root_y = 0.0f, adapter_root_z = 0.3f, adapter_root_yaw = 0.0f;
};

struct ServerStats {
    uint64_t rx_frames = 0, tx_frames = 0, rx_drop = 0, gate_drop = 0, auth_fail = 0;
    uint64_t lockout = 0, replay_drop = 0, aead_fail = 0, ttl_dropped = 0;
    uint64_t invalid_ctrl = 0, watchdog = 0, estop = 0, sessions_expired = 0;
    uint64_t dropped_tx = 0, corrupt_tx = 0, adapter_stall = 0, safe_timeout = 0;
    uint64_t adapter_unhealthy = 0;
    uint64_t caps_dropped = 0;
    uint64_t seq_rekey = 0;
    uint64_t hello_ack_dropped = 0;
    uint64_t auth_ok_dropped = 0;
    uint64_t viewer_broadcasts = 0;
    uint64_t viewer_feedback = 0;
};

class UrcServer {
public:
    UrcServer(ServerConfig config, std::unique_ptr<IRobotAdapter> adapter);
    ~UrcServer();
    UrcServer(const UrcServer&) = delete;
    UrcServer& operator=(const UrcServer&) = delete;

    int run();

private:
    // ---------- setup ----------
    bool load_secret();

    // ---------- send ----------
    void send(uint8_t type, std::span<const uint8_t> payload, uint8_t flags = 0,
              uint8_t stream = kStreamCtrl, std::optional<net::Address> to = std::nullopt,
              bool encrypt = true);
    void send_error(uint16_t code, const std::string& message,
                    std::optional<net::Address> to = std::nullopt, bool rate_limit = true);
    void send_event(uint16_t code, uint8_t level, const std::string& message);
    void send_caps();
    struct ViewerSession;
    void send_hello_ack(const net::Address& to);
    void send_viewer_hello_ack(ViewerSession& session);
    void send_auth_ok(uint8_t role, const net::Address& to);
    void send_caps_viewer(ViewerSession& session);
    void send_viewer(ViewerSession& session, uint8_t type, std::span<const uint8_t> payload,
                     uint8_t flags = 0, uint8_t stream = kStreamCtrl, bool encrypt = true);
    void send_viewer_error(ViewerSession& session, uint16_t code, const std::string& message);
    void broadcast_viewer(uint8_t type, std::span<const uint8_t> payload,
                          uint8_t flags = 0, uint8_t stream = kStreamCtrl);
    void send_telem();
    void send_model();
    void send_video();

    // ---------- receive ----------
    void handle_datagram(const net::Datagram& datagram);
    void handle_discovery(const net::Datagram& datagram);
    void handle_plain(const Frame& frame, const net::Address& from);
    void handle_encrypted(const Frame& frame, const net::Address& from);
    void on_hello(const Frame& frame, const net::Address& from);
    void on_auth(const Frame& frame, const net::Address& from);
    void on_viewer_hello(const Frame& frame, const net::Address& from);
    void on_viewer_auth(const Frame& frame, const net::Address& from);
    void on_viewer_encrypted(ViewerSession& session, const Frame& frame, const net::Address& from);
    void on_session_ctrl(const Frame& frame);
    void on_ctrl(const Frame& frame);
    void on_estop(const Frame& frame);
    void on_ping(const Frame& frame);

    // ---------- state ----------
    struct SessionCaps {
        std::string json;
        uint32_t hash = 0;
        std::string token;
    };

    void reset_session(bool keep_estop);
    void reset_viewer(ViewerSession& session);
    SessionCaps make_session_caps();
    void bind_model_token(SessionCaps& caps);
    void release_model_token(const std::string& token);
    ViewerSession* find_viewer(const net::Address& peer);
    ViewerSession* acquire_viewer(const net::Address& peer);
    bool is_controller(const net::Address& from) const;
    uint16_t fault_flags() const;
    void tick();

    // ---------- stats ----------
    void write_stats();
    bool drop_or_corrupt(std::vector<uint8_t>& raw);

    struct ViewerSession {
        bool active = false;
        bool pending = false;
        bool authenticated = false;
        bool ready = false;
        net::Address peer{};
        uint32_t session_id = 0;
        std::array<uint8_t, kNonceLen> app_nonce{};
        std::array<uint8_t, kNonceLen> robot_nonce{};
        CryptoContext ctx{};
        ReplayWindow replay{2048};
        uint64_t pending_since_ms = 0;
        uint64_t last_rx_ms = 0;
        uint32_t tx_seq = 0;
        SessionCaps caps;
    };

    std::vector<ViewerSession> viewers_;

    ServerConfig config_;
    std::unique_ptr<AdapterRuntime> runtime_;
    const Capability* cap_ = nullptr;
    SessionCaps controller_caps_;
    ModelHttpServer* model_http_ = nullptr;
    net::UdpSocket ctrl_;
    net::UdpSocket discovery_;
    std::array<uint8_t, kSecretLen> secret_{};
    CryptoContext ctx_{};
    bool has_ctx_ = false;

    net::Address peer_{};
    bool has_peer_ = false;
    bool pending_ = false;
    bool authenticated_ = false;
    bool claimed_ = false;
    bool armed_ = false;
    bool estop_latched_ = false;
    uint32_t session_id_ = 0;
    std::array<uint8_t, kNonceLen> app_nonce_{};
    std::array<uint8_t, kNonceLen> robot_nonce_{};
    uint64_t pending_since_ms_ = 0;
    uint64_t last_rx_ms_ = 0;
    uint64_t last_datagram_ms_ = 0;
    uint64_t last_ctrl_ms_ = 0;
    ReplayWindow client_replay_{2048};
    bool replay_initialized_ = false;
    uint32_t tx_seq_ = 0;

    std::map<uint64_t, uint32_t> auth_failures_;
    std::map<uint64_t, uint64_t> lock_until_ms_;
    std::map<uint64_t, std::vector<uint64_t>> error_times_;
    std::map<uint64_t, std::vector<uint64_t>> hello_times_;
    std::vector<uint64_t> announce_times_;

    bool watchdog_fired_ = false;
    bool adapter_stalled_ = false;
    bool adapter_unhealthy_ = false;
    bool state_invalid_ = false;
    bool safe_pending_ = false;
    uint64_t safe_started_ms_ = 0;
    uint32_t telem_seq_ = 0;
    uint32_t model_seq_ = 0;
    uint32_t video_frame_id_ = 0;
    uint64_t next_telem_ms_ = 0;
    uint64_t next_model_ms_ = 0;
    uint64_t next_video_ms_ = 0;
    uint64_t next_stats_ms_ = 0;
    int hold_next_ms_ = 0;
    ServerStats stats_;
    uint32_t rng_state_ = 0;
    std::atomic<bool>* stop_ = nullptr;

public:
    void set_stop_flag(std::atomic<bool>* flag) { stop_ = flag; }
    const Capability& capability() const { return *cap_; }
    const std::string& caps_json() const {
        return controller_caps_.json.empty() ? cap_->canonical_json : controller_caps_.json;
    }
    uint32_t caps_hash() const {
        return controller_caps_.json.empty() ? cap_->caps_hash : controller_caps_.hash;
    }
    uint32_t next_random();
};

}  // namespace urc
