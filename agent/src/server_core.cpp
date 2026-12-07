// Copyright (c) 2026-2027 zbc
// C++ mock 服务端实现：发现/认证/会话/控制/遥测/模型/视频/看门狗/急停/注入。
#include "urc/server_core.h"
#include "urc/model_http.h"

#include <openssl/evp.h>
#include <openssl/rand.h>

#include <sys/stat.h>

#include <algorithm>
#include <chrono>
#include <cmath>
#include <cstdio>
#include <cstring>
#include <fstream>
#include <iostream>
#include <random>
#include <stdexcept>
#include <thread>

#include "nlohmann/json.hpp"
#include "urc/crc32c.h"
#include "urc/wire.h"

namespace urc {

namespace {
std::array<uint8_t, 32> caps_sha256(std::string_view data) {
    std::array<uint8_t, 32> out{};
    unsigned int len = 0;
    EVP_Digest(data.data(), data.size(), out.data(), &len, EVP_sha256(), nullptr);
    return out;
}
}  // namespace

bool validate_model_state(const Capability& cap, const ModelStateView& state, std::string& err) {
    if (state.joint_pos.size() != cap.joint_order.size()) {
        err = "joint count mismatch";
        return false;
    }
    if (!state.joint_vel.empty() && state.joint_vel.size() != state.joint_pos.size()) {
        err = "joint velocity count mismatch";
        return false;
    }
    for (float v : state.joint_pos) {
        if (!std::isfinite(v)) {
            err = "joint value is not finite";
            return false;
        }
    }
    for (float v : state.joint_vel) {
        if (!std::isfinite(v)) {
            err = "joint velocity is not finite";
            return false;
        }
    }
    for (int i = 0; i < 3; ++i) {
        if (!std::isfinite(state.root_pos[i])) {
            err = "root position is not finite";
            return false;
        }
    }
    for (int i = 0; i < 4; ++i) {
        if (!std::isfinite(state.root_quat[i])) {
            err = "root quaternion is not finite";
            return false;
        }
    }
    return true;
}

bool validate_video_frame(const Capability& cap, const VideoFrame& frame, std::string& err) {
    if (frame.width != cap.video_w || frame.height != cap.video_h || frame.fps != cap.video_fps) {
        err = "video format mismatch with capability";
        return false;
    }
    const size_t expected = static_cast<size_t>(frame.width) * frame.height * 3;
    if (frame.rgb888.size() != expected) {
        err = "video byte size mismatch";
        return false;
    }
    return true;
}

namespace {

constexpr uint16_t kEvtEstopAcked = 0x0001;
constexpr uint16_t kEvtWatchdog = 0x0002;
constexpr uint16_t kEvtArmed = 0x0003;
constexpr uint16_t kEvtSessionExpired = 0x0004;
constexpr uint16_t kEvtEstopReleased = 0x0005;
constexpr uint16_t kEvtSafeTimeout = 0x0006;
constexpr uint16_t kEvtAdapterFault = 0x0007;
constexpr uint16_t kErrAuth = 0x0101;
constexpr uint16_t kErrRole = 0x0103;
constexpr uint16_t kErrRange = 0x0301;
constexpr uint16_t kErrEstop = 0x0302;
constexpr uint16_t kErrLocked = 0x0602;

/** 密码学随机数：secret/session_id/robot_nonce 必须用它，不能复用注入 RNG。 */
void crypto_random(std::span<uint8_t> out) {
    if (out.empty()) return;
    if (RAND_bytes(out.data(), static_cast<int>(out.size())) != 1) {
        throw std::runtime_error("RAND_bytes failed");
    }
}

std::string base64(std::span<const uint8_t> data) {
    std::string out;
    out.resize(4 * ((data.size() + 2) / 3) + 1);
    int n = EVP_EncodeBlock(reinterpret_cast<unsigned char*>(out.data()), data.data(),
                            static_cast<int>(data.size()));
    out.resize(static_cast<size_t>(n));
    return out;
}

uint64_t monotonic_ms() { return net::now_ms(); }

}  // namespace

namespace {
std::string random_hex_token() {
    std::array<uint8_t, 16> raw{};
    crypto_random(raw);
    static const char* kHex = "0123456789abcdef";
    std::string out(raw.size() * 2, '0');
    for (size_t i = 0; i < raw.size(); ++i) {
        out[i * 2] = kHex[raw[i] >> 4];
        out[i * 2 + 1] = kHex[raw[i] & 0x0F];
    }
    return out;
}

uint32_t caps_hash_of(const std::string& json) {
    auto digest = caps_sha256(json);
    return static_cast<uint32_t>(digest[0]) | static_cast<uint32_t>(digest[1]) << 8 |
           static_cast<uint32_t>(digest[2]) << 16 | static_cast<uint32_t>(digest[3]) << 24;
}
}  // namespace

UrcServer::UrcServer(ServerConfig config, std::unique_ptr<IRobotAdapter> adapter)
    : config_(std::move(config)), runtime_(std::make_unique<AdapterRuntime>(std::move(adapter))) {
    std::string error;
    AdapterConfig adapter_cfg;
    adapter_cfg.capability = config_.capability;
    adapter_cfg.camera = !config_.no_camera;
    adapter_cfg.stale_state = config_.stale_state;
    adapter_cfg.strict_media = config_.strict_media;
    adapter_cfg.policy_name = config_.policy_name;
    adapter_cfg.seed = config_.seed;
    adapter_cfg.stall_ms = config_.adapter_stall_ms;
    adapter_cfg.unhealthy = config_.adapter_unhealthy;
    adapter_cfg.unhealthy_after_ms = config_.adapter_unhealthy_after_ms;
    adapter_cfg.root_x = config_.adapter_root_x;
    adapter_cfg.root_y = config_.adapter_root_y;
    adapter_cfg.root_z = config_.adapter_root_z;
    adapter_cfg.root_yaw = config_.adapter_root_yaw;
    if (!runtime_->start(adapter_cfg, error)) throw std::runtime_error("adapter init failed: " + error);
    cap_ = &runtime_->capability();
    auto meta = runtime_->model_meta();
    if (meta.joint_order != cap_->joint_order) {
        throw std::runtime_error("adapter model_meta joint_order mismatch with capability");
    }
    if (!load_secret()) throw std::runtime_error("secret init failed");
    if (!ctrl_.open(config_.bind, config_.ctrl_port)) throw std::runtime_error("bind ctrl failed");
    if (!discovery_.open(config_.bind, config_.discovery_port)) throw std::runtime_error("bind discovery failed");
    hold_next_ms_ = config_.hold_next_ms;
    std::mt19937 seed_rng(config_.seed ? config_.seed : 0xC0FFEEu);
    rng_state_ = seed_rng();
    if (rng_state_ == 0) rng_state_ = 1;
}

UrcServer::SessionCaps UrcServer::make_session_caps() {
    SessionCaps caps;
    caps.json = cap_->canonical_json;
    caps.hash = cap_->caps_hash;
    if (!config_.model_token_auto) return caps;
    caps.token = random_hex_token();
    try {
        auto json = nlohmann::json::parse(cap_->canonical_json);
        if (!json.contains("model") || !json["model"].is_object()) {
            json["model"] = nlohmann::json::object();
        }
        json["model"]["token"] = caps.token;
        caps.json = json.dump();
        caps.hash = caps_hash_of(caps.json);
    } catch (const std::exception& e) {
        std::cerr << "[mock] token inject failed: " << e.what() << std::endl;
        caps.token.clear();
    }
    return caps;
}

void UrcServer::bind_model_token(SessionCaps& caps) {
    if (!config_.model_token_auto || !model_http_ || caps.token.empty()) return;
    const uint64_t expires = config_.model_token_ttl_ms > 0
                                 ? monotonic_ms() + config_.model_token_ttl_ms
                                 : 0;
    model_http_->add_token(caps.token, expires, config_.model_token_uses);
}

void UrcServer::release_model_token(const std::string& token) {
    if (model_http_ && !token.empty()) model_http_->remove_token(token);
}

UrcServer::~UrcServer() {
    write_stats();
    if (runtime_) runtime_->stop();
    ctrl_.close();
    discovery_.close();
}

uint32_t UrcServer::next_random() {
    rng_state_ ^= rng_state_ << 13;
    rng_state_ ^= rng_state_ >> 17;
    rng_state_ ^= rng_state_ << 5;
    return rng_state_;
}

bool UrcServer::load_secret() {
    crypto_random(secret_);
    if (config_.secret_file.empty()) {
        std::cout << "URCPAIR:" << base64(secret_) << std::endl;
        return true;
    }
    std::ifstream in(config_.secret_file, std::ios::binary);
    if (in) {
        std::vector<char> buf((std::istreambuf_iterator<char>(in)), std::istreambuf_iterator<char>());
        if (buf.size() != 32) return false;
        std::memcpy(secret_.data(), buf.data(), 32);
        std::cout << "[mock] loaded secret from " << config_.secret_file << std::endl;
        return true;
    }
    std::ofstream out(config_.secret_file, std::ios::binary);
    if (!out) return false;
    out.write(reinterpret_cast<const char*>(secret_.data()), secret_.size());
    out.close();
    // 自动生成的配对秘密只允许属主读写（0600）。
    if (::chmod(config_.secret_file.c_str(), S_IRUSR | S_IWUSR) != 0) {
        std::cerr << "[mock] warning: chmod 0600 failed for " << config_.secret_file << std::endl;
    }
    std::cout << "URCPAIR:" << base64(secret_) << std::endl;
    return true;
}

// ---------- send ----------

bool UrcServer::drop_or_corrupt(std::vector<uint8_t>& raw) {
    if (config_.drop > 0 && (next_random() % 10000) < config_.drop * 100) {
        ++stats_.dropped_tx;
        return false;
    }
    if (config_.corrupt_aead > 0 && has_ctx_ &&
        (next_random() % 10000) < config_.corrupt_aead * 100) {
        if (raw.size() > 48) {
            size_t idx = 32 + (next_random() % (raw.size() - 48));
            raw[idx] ^= 0xFF;
            std::vector<uint8_t> crc_input(raw.begin(), raw.begin() + 28);
            crc_input.insert(crc_input.end(), raw.begin() + 32, raw.end());
            auto crc = crc32c(crc_input);
            raw[28] = static_cast<uint8_t>(crc);
            raw[29] = static_cast<uint8_t>(crc >> 8);
            raw[30] = static_cast<uint8_t>(crc >> 16);
            raw[31] = static_cast<uint8_t>(crc >> 24);
            ++stats_.corrupt_tx;
        }
    }
    return true;
}

void UrcServer::send(uint8_t type, std::span<const uint8_t> payload, uint8_t flags, uint8_t stream,
                      std::optional<net::Address> to, bool encrypt) {
    if (tx_seq_ >= 0xFFFFFFFFu) return;  // 绝不允许 nonce 回绕
    net::Address target = to.value_or(peer_);
    if (!to.has_value() && !has_peer_) return;
    Frame frame;
    frame.type = type;
    frame.flags = flags;
    frame.stream = stream;
    frame.session_id = session_id_;
    frame.seq = ++tx_seq_;
    frame.ts_us = net::now_us();
    frame.payload.assign(payload.begin(), payload.end());
    auto raw = pack_frame(frame, (encrypt && has_ctx_) ? &ctx_ : nullptr, false);
    if (!drop_or_corrupt(raw)) return;
    if (ctrl_.send(target, raw)) ++stats_.tx_frames;
}

void UrcServer::send_viewer(ViewerSession& session, uint8_t type,
                            std::span<const uint8_t> payload, uint8_t flags,
                            uint8_t stream, bool encrypt) {
    if (!session.active || session.tx_seq >= 0xFFFFFFFFu) return;
    Frame frame;
    frame.type = type;
    frame.flags = flags;
    frame.stream = stream;
    frame.session_id = session.session_id;
    frame.seq = ++session.tx_seq;
    frame.ts_us = net::now_us();
    frame.payload.assign(payload.begin(), payload.end());
    auto raw = pack_frame(frame, (encrypt && session.authenticated) ? &session.ctx : nullptr, false);
    if (drop_or_corrupt(raw)) {
        if (ctrl_.send(session.peer, raw)) ++stats_.tx_frames;
    }
}

void UrcServer::send_viewer_error(ViewerSession& session, uint16_t code, const std::string& message) {
    if (!session.active) return;
    ErrorMsg err{code, message};
    auto payload = pack_error(err);
    send_viewer(session, kError, payload, 0, kStreamCtrl, session.authenticated);
}

void UrcServer::broadcast_viewer(uint8_t type, std::span<const uint8_t> payload,
                                 uint8_t flags, uint8_t stream) {
    for (auto& session : viewers_) {
        if (session.ready) {
            send_viewer(session, type, payload, flags, stream);
            ++stats_.viewer_broadcasts;
        }
    }
}

UrcServer::ViewerSession* UrcServer::find_viewer(const net::Address& peer) {
    for (auto& session : viewers_) {
        if (session.active && session.peer == peer) return &session;
    }
    return nullptr;
}

UrcServer::ViewerSession* UrcServer::acquire_viewer(const net::Address& peer) {
    if (auto* existing = find_viewer(peer)) return existing;
    if (static_cast<int>(viewers_.size()) >= config_.max_viewers) return nullptr;
    viewers_.emplace_back();
    auto& session = viewers_.back();
    session.active = true;
    session.peer = peer;
    return &session;
}

void UrcServer::send_error(uint16_t code, const std::string& message,
                            std::optional<net::Address> to, bool rate_limit) {
    net::Address target = to.value_or(peer_);
    if (!to.has_value() && !has_peer_) return;
    if (rate_limit) {
        uint64_t now = monotonic_ms();
        auto& times = error_times_[target.key()];
        times.erase(std::remove_if(times.begin(), times.end(),
                                   [now](uint64_t t) { return now - t > 1000; }),
                    times.end());
        if (times.size() >= 2) return;
        times.push_back(now);
    }
    ErrorMsg err{code, message};
    bool encrypt = has_peer_ && target == peer_ && authenticated_ && has_ctx_;
    auto payload = pack_error(err);
    send(kError, payload, 0, kStreamCtrl, target, encrypt);
}

void UrcServer::send_event(uint16_t code, uint8_t level, const std::string& message) {
    if (!authenticated_) return;
    Event ev{code, level, message};
    auto payload = pack_event(ev);
    send(kEvent, payload);
    broadcast_viewer(kEvent, payload);
}

void UrcServer::send_hello_ack(const net::Address& to) {
    if (config_.drop_hello_ack > 0) {
        --config_.drop_hello_ack;
        ++stats_.hello_ack_dropped;
        return;
    }
    HelloAck ack;
    ack.session_id = session_id_;
    ack.robot_id = cap_->robot_id;
    ack.robot_name = cap_->name;
    ack.form = cap_->form;
    ack.robot_nonce = robot_nonce_;
    ack.caps_hash = controller_caps_.json.empty() ? cap_->caps_hash : controller_caps_.hash;
    ack.ctrl_port = config_.ctrl_port;
    ack.video_port = 0;
    ack.depth_port = 0;
    ack.map_port = 0;
    ack.web_port = config_.web_port;
    ack.auth_required = 1;
    send(kHelloAck, pack_hello_ack(ack), 0, kStreamCtrl, to, false);
}

void UrcServer::send_viewer_hello_ack(ViewerSession& session) {
    HelloAck ack;
    ack.session_id = session.session_id;
    ack.robot_id = cap_->robot_id;
    ack.robot_name = cap_->name;
    ack.form = cap_->form;
    ack.robot_nonce = session.robot_nonce;
    ack.caps_hash = session.caps.json.empty() ? cap_->caps_hash : session.caps.hash;
    ack.ctrl_port = config_.ctrl_port;
    ack.video_port = 0;
    ack.depth_port = 0;
    ack.map_port = 0;
    ack.web_port = config_.web_port;
    ack.auth_required = 1;
    send_viewer(session, kHelloAck, pack_hello_ack(ack), 0, kStreamCtrl, false);
}

void UrcServer::send_auth_ok(uint8_t role, const net::Address& to) {
    if (config_.drop_auth_ok > 0) {
        --config_.drop_auth_ok;
        ++stats_.auth_ok_dropped;
        return;
    }
    send(kAuthOk, pack_auth_ok(role, ctx_.key_confirm, net::now_us()), 0, kStreamCtrl, to, false);
}

void UrcServer::send_caps() {
    if (config_.drop_caps > 0) {
        --config_.drop_caps;
        ++stats_.caps_dropped;
        return;
    }
    const auto& caps = controller_caps_.json.empty() ? cap_->canonical_json : controller_caps_.json;
    auto payload = pack_caps_raw(std::span<const uint8_t>(
        reinterpret_cast<const uint8_t*>(caps.data()), caps.size()));
    auto parts = fragment_payload(payload, 1190, 0x1000);
    for (size_t i = 0; i < parts.size(); ++i) {
        send(kCaps, parts[i], i + 1 == parts.size() ? kFlagLastFrag : 0, kStreamConfig);
    }
}

void UrcServer::send_caps_viewer(ViewerSession& session) {
    if (config_.drop_caps > 0) {
        --config_.drop_caps;
        ++stats_.caps_dropped;
        return;
    }
    const auto& caps = session.caps.json.empty() ? cap_->canonical_json : session.caps.json;
    auto payload = pack_caps_raw(std::span<const uint8_t>(
        reinterpret_cast<const uint8_t*>(caps.data()), caps.size()));
    auto parts = fragment_payload(payload, 1190, 0x2000);
    for (size_t i = 0; i < parts.size(); ++i) {
        send_viewer(session, kCaps, parts[i], i + 1 == parts.size() ? kFlagLastFrag : 0, kStreamConfig);
    }
}

void UrcServer::send_telem() {
    auto view = runtime_->telemetry();
    Telemetry t;
    t.seq = ++telem_seq_;
    t.ts_us = net::now_us();
    t.fsm_state = estop_latched_ ? 2 : ((adapter_stalled_ || adapter_unhealthy_ || state_invalid_) ? 3 : (armed_ ? 1 : 0));
    t.fault_flags = fault_flags();
    t.battery_pct = view.battery_pct;
    t.x = view.x;
    t.y = view.y;
    t.yaw = view.yaw;
    t.policy_name = view.policy_name;
    t.remote_age_ms = last_ctrl_ms_ ? static_cast<uint32_t>(monotonic_ms() - last_ctrl_ms_) : 9999;
    auto payload = pack_telem(t);
    send(kTelem, payload, 0, kStreamTelemetry);
    broadcast_viewer(kTelem, payload, 0, kStreamTelemetry);
}

void UrcServer::send_model() {
    if (cap_->joint_order.empty()) return;
    auto view = runtime_->model_state();
    std::string err;
    if (!validate_model_state(*cap_, view, err)) {
        state_invalid_ = true;
        return;
    }
    ModelState s;
    s.seq = ++model_seq_;
    s.ts_us = net::now_us();
    s.joint_order_hash = cap_->joint_hash;
    s.joint_count = static_cast<uint16_t>(cap_->joint_order.size());
    s.flags = view.flags;
    s.root_pos = {view.root_pos[0], view.root_pos[1], view.root_pos[2]};
    s.root_quat = {view.root_quat[0], view.root_quat[1], view.root_quat[2], view.root_quat[3]};
    s.joint_pos = std::move(view.joint_pos);
    auto payload = pack_model_state(s);
    send(kModelState, payload, 0, kStreamTelemetry);
    broadcast_viewer(kModelState, payload, 0, kStreamTelemetry);
}

void UrcServer::send_video() {
    auto frame = runtime_->next_video();
    if (!frame.has_value() || frame->rgb888.empty()) return;
    std::string err;
    if (!validate_video_frame(*cap_, *frame, err)) {
        state_invalid_ = true;
        return;
    }
    auto& data = frame->rgb888;
    const size_t chunk = 1190 - 23;
    size_t count = (data.size() + chunk - 1) / chunk;
    ++video_frame_id_;
    for (size_t i = 0; i < count; ++i) {
        size_t off = i * chunk;
        size_t n = std::min(chunk, data.size() - off);
        VideoHeader vh;
        vh.frame_id = video_frame_id_;
        vh.frame_ts_us = net::now_us();
        vh.frame_bytes = static_cast<uint32_t>(data.size());
        vh.pkt_idx = static_cast<uint16_t>(i);
        vh.pkt_cnt = static_cast<uint16_t>(count);
        vh.media_flags = 0x01 | (i + 1 == count ? 0x04 : 0);
        auto payload = pack_video(vh, std::span<const uint8_t>(data.data() + off, n));
        send(kVideo, payload, kFlagKeyframe, kStreamVideo);
    }
}

// ---------- receive ----------

void UrcServer::handle_discovery(const net::Datagram& datagram) {
    const auto& data = datagram.data;
    if (data.size() < 41) return;
    if (data[0] != 0x55 || data[1] != 0x52 || data[2] != 0x43 || data[3] != 0x31) return;
    if (data[5] != kDiscover) return;
    uint32_t crc = static_cast<uint32_t>(data[data.size() - 4]) |
                   static_cast<uint32_t>(data[data.size() - 3]) << 8 |
                   static_cast<uint32_t>(data[data.size() - 2]) << 16 |
                   static_cast<uint32_t>(data[data.size() - 1]) << 24;
    if (crc32c(std::span<const uint8_t>(data.data(), data.size() - 4)) != crc) return;
    uint64_t now = monotonic_ms();
    announce_times_.erase(std::remove_if(announce_times_.begin(), announce_times_.end(),
                                         [now](uint64_t t) { return now - t > 1000; }),
                          announce_times_.end());
    if (announce_times_.size() >= 20) return;  // ANNOUNCE ≤20/s（全局）
    announce_times_.push_back(now);
    Announce ann;
    ann.robot_id = cap_->robot_id;
    ann.robot_name = cap_->name;
    ann.form = cap_->form;
    ann.ctrl_port = config_.ctrl_port;
    ann.video_port = 0;
    ann.depth_port = 0;
    ann.map_port = 0;
    ann.web_port = config_.web_port;
    ann.caps_hash = caps_hash();
    ann.pair_state = authenticated_ ? 1 : 0;
    auto raw = pack_announce(ann);
    discovery_.send(datagram.from, raw);
}

void UrcServer::handle_datagram(const net::Datagram& datagram) {
    ++stats_.rx_frames;
    const auto& data = datagram.data;
    if (data.size() < kHeaderSize || data[0] != 0x55 || data[1] != 0x52 || data[2] != 0x43 || data[3] != 0x31) {
        ++stats_.rx_drop;
        return;
    }
    bool encrypted = (data[6] & kFlagEncrypted) != 0;
    last_datagram_ms_ = monotonic_ms();
    try {
        if (!encrypted) {
            auto frame = unpack_frame(data);
            if (frame.type == kHello || frame.type == kAuth) {
                handle_plain(frame, datagram.from);
            } else {
                ++stats_.gate_drop;
            }
            return;
        }
        if (auto* viewer = find_viewer(datagram.from); viewer && viewer->authenticated) {
            auto frame = unpack_frame(data, &viewer->ctx, false);
            if (frame.session_id != viewer->session_id) {
                ++stats_.gate_drop;
                return;
            }
            if (!viewer->replay.accept(frame.seq)) {
                ++stats_.replay_drop;
                return;
            }
            viewer->last_rx_ms = monotonic_ms();
            on_viewer_encrypted(*viewer, frame, datagram.from);
            return;
        }
        if (!authenticated_ || !has_ctx_ || datagram.from != peer_) {
            ++stats_.gate_drop;
            return;
        }
        auto frame = unpack_frame(data, &ctx_, false);
        if (frame.session_id != session_id_) {
            ++stats_.gate_drop;
            return;
        }
        if (!client_replay_.accept(frame.seq)) {
            ++stats_.replay_drop;
            return;
        }
        last_rx_ms_ = monotonic_ms();
        if (frame.type == kCtrl && hold_next_ms_ > 0) {
            uint64_t recv_ms = monotonic_ms();
            std::this_thread::sleep_for(std::chrono::milliseconds(hold_next_ms_));
            hold_next_ms_ = 0;
            if (static_cast<int>(monotonic_ms() - recv_ms) > config_.ctrl_ttl_ms) {
                ++stats_.ttl_dropped;
                return;
            }
        }
        handle_encrypted(frame, datagram.from);
    } catch (const std::exception&) {
        if (encrypted) {
            ++stats_.aead_fail;
        } else {
            ++stats_.rx_drop;
        }
    }
}

void UrcServer::handle_plain(const Frame& frame, const net::Address& from) {
    if (frame.type == kHello) {
        Hello hello;
        try {
            hello = unpack_hello(frame.payload);
        } catch (const std::exception&) {
            return;
        }
        if (hello.role == 1) {
            on_viewer_hello(frame, from);
        } else {
            on_hello(frame, from);
        }
    } else if (frame.type == kAuth) {
        if (find_viewer(from)) {
            on_viewer_auth(frame, from);
        } else {
            on_auth(frame, from);
        }
    }
}

void UrcServer::on_hello(const Frame& frame, const net::Address& from) {
    uint64_t now = monotonic_ms();
    auto& hellos = hello_times_[from.key()];
    hellos.erase(std::remove_if(hellos.begin(), hellos.end(),
                                [now](uint64_t t) { return now - t > 1000; }),
                 hellos.end());
    if (hellos.size() >= 10) return;  // HELLO_ACK ≤10/s/来源
    hellos.push_back(now);
    if (claimed_ && (!has_peer_ || !(peer_ == from))) {
        send_error(kErrRole, "controller occupied", from, true);
        return;
    }
    Hello hello;
    try {
        hello = unpack_hello(frame.payload);
    } catch (const std::exception&) {
        return;
    }
    if (hello.proto_major != 1) {
        send_error(0x0201, "protocol major mismatch", from, true);
        return;
    }
    if (pending_ && has_peer_ && peer_ == from && app_nonce_ == hello.app_nonce &&
        session_id_ != 0) {
        send_hello_ack(from);
        return;
    }
    reset_session(true);
    has_peer_ = true;
    peer_ = from;
    pending_ = true;
    pending_since_ms_ = monotonic_ms();
    std::array<uint8_t, 4> sid{};
    crypto_random(sid);
    session_id_ = static_cast<uint32_t>(sid[0]) | static_cast<uint32_t>(sid[1]) << 8 |
                  static_cast<uint32_t>(sid[2]) << 16 | static_cast<uint32_t>(sid[3]) << 24;
    if (session_id_ == 0) session_id_ = 1;
    app_nonce_ = hello.app_nonce;
    std::array<uint8_t, kNonceLen> rn{};
    crypto_random(rn);
    robot_nonce_ = rn;
    ctx_ = CryptoContext::derive(secret_, app_nonce_, robot_nonce_);
    has_ctx_ = true;
    controller_caps_ = make_session_caps();
    bind_model_token(controller_caps_);
    send_hello_ack(from);
}

void UrcServer::on_auth(const Frame& frame, const net::Address& from) {
    uint64_t now = monotonic_ms();
    auto locked = lock_until_ms_.find(from.key());
    if (locked != lock_until_ms_.end() && now < locked->second) {
        send_error(kErrLocked, "auth locked", from, false);
        return;
    }
    if (authenticated_ && has_peer_ && peer_ == from && frame.session_id == session_id_) {
        // AUTH_OK 丢失后的重复 AUTH：重新校验 proof 后幂等重发
        Auth duplicate;
        try {
            duplicate = unpack_auth(frame.payload);
        } catch (const std::exception&) {
            return;
        }
        auto want = auth_proof(secret_, app_nonce_, robot_nonce_, session_id_);
        if (std::memcmp(duplicate.proof.data(), want.data(), want.size()) != 0) {
            ++stats_.auth_fail;
            return;
        }
        send_auth_ok(0, from);
        return;
    }
    if (!pending_ || !has_peer_ || !(peer_ == from) || frame.session_id != session_id_) {
        ++stats_.gate_drop;  // 无 pending / 来源不符 / 会话不符：静默丢弃并计数
        return;
    }
    Auth auth;
    try {
        auth = unpack_auth(frame.payload);
    } catch (const std::exception&) {
        return;
    }
    auto want = auth_proof(secret_, app_nonce_, robot_nonce_, session_id_);
    if (std::memcmp(auth.proof.data(), want.data(), want.size()) != 0) {
        ++stats_.auth_fail;
        uint32_t& count = auth_failures_[from.key()];
        ++count;
        if (count >= 5) {
            lock_until_ms_[from.key()] = now + 30000;
            ++stats_.lockout;
        }
        send_error(kErrAuth, "auth failed", from, false);
        return;
    }
    authenticated_ = true;
    pending_ = false;
    auth_failures_.erase(from.key());
    last_rx_ms_ = now;
    send_auth_ok(0, from);
}

void UrcServer::on_viewer_hello(const Frame& frame, const net::Address& from) {
    uint64_t now = monotonic_ms();
    auto& hellos = hello_times_[from.key()];
    hellos.erase(std::remove_if(hellos.begin(), hellos.end(),
                                [now](uint64_t t) { return now - t > 1000; }),
                 hellos.end());
    if (hellos.size() >= 10) return;
    hellos.push_back(now);
    Hello hello;
    try {
        hello = unpack_hello(frame.payload);
    } catch (const std::exception&) {
        return;
    }
    if (hello.proto_major != 1) {
        send_error(0x0201, "protocol major mismatch", from, true);
        return;
    }
    if (hello.role != 1) {
        send_error(kErrRole, "viewer role required", from, true);
        return;
    }
    if (auto* existing = find_viewer(from);
        existing && existing->pending && existing->app_nonce == hello.app_nonce &&
        existing->session_id != 0) {
        send_viewer_hello_ack(*existing);
        return;
    }
    auto* acquired = acquire_viewer(from);
    if (acquired == nullptr) {
        send_error(kErrRole, "viewer capacity", from, true);
        return;
    }
    reset_viewer(*acquired);
    auto& v = *acquired;
    v.active = true;
    v.pending = true;
    v.peer = from;
    v.pending_since_ms = now;
    std::array<uint8_t, 4> sid{};
    crypto_random(sid);
    v.session_id = static_cast<uint32_t>(sid[0]) | static_cast<uint32_t>(sid[1]) << 8 |
                   static_cast<uint32_t>(sid[2]) << 16 | static_cast<uint32_t>(sid[3]) << 24;
    if (v.session_id == 0) v.session_id = 1;
    v.app_nonce = hello.app_nonce;
    std::array<uint8_t, kNonceLen> rn{};
    crypto_random(rn);
    v.robot_nonce = rn;
    v.ctx = CryptoContext::derive(secret_, v.app_nonce, v.robot_nonce);
    v.caps = make_session_caps();
    bind_model_token(v.caps);
    send_viewer_hello_ack(v);
}

void UrcServer::on_viewer_auth(const Frame& frame, const net::Address& from) {
    uint64_t now = monotonic_ms();
    auto locked = lock_until_ms_.find(from.key());
    if (locked != lock_until_ms_.end() && now < locked->second) {
        send_error(kErrLocked, "auth locked", from, false);
        return;
    }
    auto* vp = find_viewer(from);
    if (vp != nullptr && vp->authenticated && frame.session_id == vp->session_id) {
        Auth duplicate;
        try {
            duplicate = unpack_auth(frame.payload);
        } catch (const std::exception&) {
            return;
        }
        auto want = auth_proof(secret_, vp->app_nonce, vp->robot_nonce, vp->session_id);
        if (std::memcmp(duplicate.proof.data(), want.data(), want.size()) != 0) {
            ++stats_.auth_fail;
            return;
        }
        send_viewer(*vp, kAuthOk, pack_auth_ok(1, vp->ctx.key_confirm, net::now_us()),
                    0, kStreamCtrl, false);
        return;
    }
    if (vp == nullptr || !vp->active || !vp->pending ||
        frame.session_id != vp->session_id) {
        ++stats_.gate_drop;
        return;
    }
    auto& v = *vp;
    Auth auth;
    try {
        auth = unpack_auth(frame.payload);
    } catch (const std::exception&) {
        return;
    }
    auto want = auth_proof(secret_, v.app_nonce, v.robot_nonce, v.session_id);
    if (std::memcmp(auth.proof.data(), want.data(), want.size()) != 0) {
        ++stats_.auth_fail;
        uint32_t& count = auth_failures_[from.key()];
        ++count;
        if (count >= 5) {
            lock_until_ms_[from.key()] = now + 30000;
            ++stats_.lockout;
        }
        send_error(kErrAuth, "auth failed", from, false);
        return;
    }
    v.authenticated = true;
    v.pending = false;
    v.last_rx_ms = now;
    auth_failures_.erase(from.key());
    send_viewer(v, kAuthOk, pack_auth_ok(1, v.ctx.key_confirm, net::now_us()),
                0, kStreamCtrl, false);
}

void UrcServer::on_viewer_encrypted(ViewerSession& session, const Frame& frame,
                                    const net::Address& from) {
    if (!session.authenticated || !(session.peer == from)) {
        ++stats_.gate_drop;
        return;
    }
    switch (frame.type) {
        case kSessionCtrl: {
            uint8_t action = 0;
            try {
                action = unpack_session_ctrl(frame.payload);
            } catch (const std::exception&) {
                return;
            }
            if (action == kActViewer) {
                session.ready = true;
                send_caps_viewer(session);
            } else {
                send_viewer_error(session, kErrRole, "viewer read-only");
            }
            break;
        }
        case kPing:
            send_viewer(session, kPong, frame.payload, 0, kStreamCtrl, true);
            break;
        case kFeedback:
            ++stats_.viewer_feedback;
            break;
        case kCtrl:
        case kEstop:
            ++stats_.gate_drop;  // viewer 不得控制
            break;
        default:
            ++stats_.invalid_ctrl;
            break;
    }
}

void UrcServer::reset_viewer(ViewerSession& session) {
    release_model_token(session.caps.token);
    session.caps = SessionCaps{};
    session.active = false;
    session.pending = false;
    session.authenticated = false;
    session.ready = false;
    session.peer = net::Address{};
    session.session_id = 0;
    session.app_nonce.fill(0);
    session.robot_nonce.fill(0);
    session.ctx = CryptoContext{};
    session.replay = ReplayWindow(2048);
    session.pending_since_ms = 0;
    session.last_rx_ms = 0;
    session.tx_seq = 0;
}

void UrcServer::handle_encrypted(const Frame& frame, const net::Address& from) {
    if (!(from == peer_)) {
        ++stats_.gate_drop;
        return;
    }
    switch (frame.type) {
        case kSessionCtrl: on_session_ctrl(frame); break;
        case kCtrl: on_ctrl(frame); break;
        case kEstop: on_estop(frame); break;
        case kPing: on_ping(frame); break;
        case kFeedback: break;
        default: ++stats_.invalid_ctrl; break;
    }
}

bool UrcServer::is_controller(const net::Address& from) const {
    return claimed_ && has_peer_ && peer_ == from;
}

void UrcServer::on_session_ctrl(const Frame& frame) {
    uint8_t action = 0;
    try {
        action = unpack_session_ctrl(frame.payload);
    } catch (const std::exception&) {
        return;
    }
    switch (action) {
        case kActClaim:
            if (claimed_) {
                // 同一 controller 重复 claim：幂等重发 CAPS（弱网丢包重试）
                send_caps();
                return;
            }
            claimed_ = true;
            armed_ = false;
            send_caps();
            break;
        case kActRelease:
            if (!is_controller(peer_)) return;
            claimed_ = false;
            armed_ = false;
            runtime_->disarm();
            runtime_->safe(SafeAction::kZero);
            break;
        case kActViewer:
            send_error(kErrRole, "viewer not implemented");
            break;
        case kActArm:
            if (!claimed_) {
                send_error(kErrRole, "claim required");
                return;
            }
            if (adapter_unhealthy_) {
                send_error(kErrEstop, "adapter unhealthy");
                return;
            }
            if (estop_latched_) {
                send_error(kErrEstop, "estop latched");
                return;
            }
            armed_ = true;
            watchdog_fired_ = false;
            last_ctrl_ms_ = monotonic_ms();
            runtime_->enter_armed();
            send_event(kEvtArmed, 0, "armed");
            break;
        case kActReleaseEstop:
            if (!estop_latched_) return;  // 未锁存时 no-op
            estop_latched_ = false;
            armed_ = false;
            watchdog_fired_ = false;
            runtime_->disarm();
            runtime_->safe(SafeAction::kZero);
            send_event(kEvtEstopReleased, 0, "estop released");
            break;
        default:
            send_error(kErrRange, "bad session action");
            break;
    }
}

void UrcServer::on_ctrl(const Frame& frame) {
    // TTL 覆盖正常路径（不再只在 --hold-next-ms 注入时检查）
    if (last_datagram_ms_ != 0 &&
        monotonic_ms() - last_datagram_ms_ > static_cast<uint64_t>(config_.ctrl_ttl_ms)) {
        ++stats_.ttl_dropped;
        return;
    }
    if (!claimed_ || !armed_ || estop_latched_) {
        ++stats_.invalid_ctrl;
        runtime_->safe(SafeAction::kZero);
        return;
    }
    Ctrl ctrl;
    try {
        ctrl = unpack_ctrl(frame.payload);
    } catch (const std::exception&) {
        ++stats_.invalid_ctrl;
        return;
    }
    if (ctrl.axes.size() != cap_->channels.size()) {
        ++stats_.invalid_ctrl;
        send_error(kErrRange, "bad axis count");
        return;
    }
    if (std::find(cap_->mode_ids.begin(), cap_->mode_ids.end(), ctrl.mode) == cap_->mode_ids.end()) {
        ++stats_.invalid_ctrl;
        send_error(kErrRange, "bad mode");
        return;
    }
    if ((ctrl.flags & 0x01) == 0) {
        runtime_->safe(SafeAction::kZero);
        last_ctrl_ms_ = monotonic_ms();
        return;
    }
    std::vector<float> values(ctrl.axes.size());
    for (size_t i = 0; i < ctrl.axes.size(); ++i) {
        const auto& ch = cap_->channels[i];
        float physical = static_cast<float>(ctrl.axes[i]) / 32767.0f * ch.scale;
        if (physical < ch.lo - 1e-3f || physical > ch.hi + 1e-3f) {
            ++stats_.invalid_ctrl;
            send_error(kErrRange, "axis " + ch.id + " out of range");
            return;
        }
        values[i] = physical;
    }
    AdapterCommand cmd;
    cmd.mode = ctrl.mode;
    cmd.axes = std::move(values);
    cmd.buttons = static_cast<uint64_t>(ctrl.buttons.size() > 0 ? ctrl.buttons[0] : 0);
    if (ctrl.buttons.size() > 1) cmd.buttons |= static_cast<uint64_t>(ctrl.buttons[1]) << 32;
    runtime_->submit(std::move(cmd));
    last_ctrl_ms_ = monotonic_ms();
    watchdog_fired_ = false;
}

void UrcServer::on_estop(const Frame& frame) {
    Estop estop;
    try {
        estop = unpack_estop(frame.payload);
    } catch (const std::exception&) {
        return;
    }
    if (estop.reason == 0) return;
    estop_latched_ = true;
    ++stats_.estop;
    armed_ = false;
    watchdog_fired_ = false;
    runtime_->safe(SafeAction::kEstop);
    safe_pending_ = true;
    safe_started_ms_ = monotonic_ms();
    send_event(kEvtEstopAcked, 0, "estop acked");
}

void UrcServer::on_ping(const Frame& frame) {
    uint64_t echo = 0;
    try {
        echo = unpack_ping(frame.payload);
    } catch (const std::exception&) {
        return;
    }
    send(kPong, pack_pong(echo));
}

// ---------- state/timers ----------

void UrcServer::reset_session(bool keep_estop) {
    release_model_token(controller_caps_.token);
    controller_caps_ = SessionCaps{};
    has_peer_ = false;
    pending_ = false;
    authenticated_ = false;
    claimed_ = false;
    armed_ = false;
    session_id_ = 0;
    has_ctx_ = false;
    client_replay_ = ReplayWindow(2048);
    if (!keep_estop) estop_latched_ = false;
    watchdog_fired_ = false;
    adapter_stalled_ = false;
    safe_pending_ = false;
    tx_seq_ = 0;
    runtime_->disarm();
    runtime_->safe(SafeAction::kZero);
}

uint16_t UrcServer::fault_flags() const {
    uint16_t flags = 0;
    if (watchdog_fired_) flags |= 0x0001;
    if (estop_latched_) flags |= 0x0002;
    if (adapter_stalled_) flags |= 0x0010;      // bit4 adapter_fault/stall
    if (adapter_unhealthy_) flags |= 0x0010;    // bit4 adapter health failure
    if (state_invalid_) flags |= 0x0010;        // bit4 输出契约错误
    if (safe_pending_) flags |= 0x0020;         // bit5 safe_action_pending
    return flags;
}

void UrcServer::tick() {
    uint64_t now = monotonic_ms();
    if (pending_ && now - pending_since_ms_ > static_cast<uint64_t>(config_.session_timeout_ms)) {
        release_model_token(controller_caps_.token);
        controller_caps_ = SessionCaps{};
        pending_ = false;
        has_peer_ = false;
        session_id_ = 0;
        has_ctx_ = false;
    }
    if (authenticated_ && now - last_rx_ms_ > static_cast<uint64_t>(config_.session_timeout_ms)) {
        send_event(kEvtSessionExpired, 1, "session expired");
        ++stats_.sessions_expired;
        reset_session(true);
    }
    if (authenticated_ && tx_seq_ >= config_.seq_limit) {
        ++stats_.seq_rekey;
        send_event(kEvtSessionExpired, 1, "seq rekey required");
        reset_session(true);
    }
    for (auto it = viewers_.begin(); it != viewers_.end();) {
        const bool rekey = it->authenticated && it->tx_seq >= config_.seq_limit;
        const bool expired = rekey ||
            (it->pending && now - it->pending_since_ms >
                                static_cast<uint64_t>(config_.session_timeout_ms)) ||
            (it->authenticated && now - it->last_rx_ms >
                                      static_cast<uint64_t>(config_.session_timeout_ms));
        if (rekey) ++stats_.seq_rekey;
        if (expired) {
            release_model_token(it->caps.token);
            it = viewers_.erase(it);
        } else {
            ++it;
        }
    }
    const auto health = runtime_->health();
    if (!health.ok) {
        if (!adapter_unhealthy_) {
            adapter_unhealthy_ = true;
            ++stats_.adapter_unhealthy;
            // 健康故障：清 arm、锁存急停、执行阻尼；恢复后仍需两步复位
            estop_latched_ = true;
            armed_ = false;
            runtime_->disarm();
            runtime_->safe(SafeAction::kDamping);
            if (claimed_) send_event(kEvtAdapterFault, 1, "adapter unhealthy: " + health.detail);
        }
    } else {
        adapter_unhealthy_ = false;
    }
    if (runtime_->stalled(50) && !adapter_stalled_) {
        adapter_stalled_ = true;
        ++stats_.adapter_stall;
        if (armed_) {
            armed_ = false;
            watchdog_fired_ = true;
            ++stats_.watchdog;
            runtime_->disarm();
            runtime_->safe(SafeAction::kZero);
            send_event(kEvtWatchdog, 1, "watchdog: adapter stall");
        }
    } else if (!runtime_->stalled(50)) {
        adapter_stalled_ = false;
    }
    if (safe_pending_ && now - safe_started_ms_ > 100) {
        if (adapter_stalled_) {
            ++stats_.safe_timeout;
            send_event(kEvtSafeTimeout, 1, "safe action timeout");
        }
        safe_pending_ = false;
    }
    if (armed_ && now - last_ctrl_ms_ > static_cast<uint64_t>(config_.watchdog_ms)) {
        armed_ = false;
        watchdog_fired_ = true;
        ++stats_.watchdog;
        runtime_->disarm();
        runtime_->safe(SafeAction::kZero);
        send_event(kEvtWatchdog, 1, "watchdog: zero speed");
    }
    const bool viewer_ready = std::any_of(viewers_.begin(), viewers_.end(),
                                          [](const ViewerSession& v) { return v.ready; });
    if (authenticated_ || viewer_ready) {
        if (now >= next_telem_ms_) {
            next_telem_ms_ = now + 50;
            send_telem();
        }
        if (now >= next_model_ms_ && !config_.stale_state) {
            next_model_ms_ = now + 33;
            send_model();
        }
        if (now >= next_video_ms_ && !config_.no_camera) {
            next_video_ms_ = now + 1000 / std::max(1, cap_->video_fps);
            send_video();
        }
    }
    if (!config_.stats_file.empty() && now >= next_stats_ms_) {
        next_stats_ms_ = now + 500;
        write_stats();
    }
}

// ---------- stats ----------

void UrcServer::write_stats() {
    if (config_.stats_file.empty()) return;
    nlohmann::json j = {
        {"rx_frames", stats_.rx_frames}, {"tx_frames", stats_.tx_frames},
        {"rx_drop", stats_.rx_drop}, {"gate_drop", stats_.gate_drop},
        {"auth_fail", stats_.auth_fail}, {"lockout", stats_.lockout},
        {"replay_drop", stats_.replay_drop}, {"aead_fail", stats_.aead_fail},
        {"ttl_dropped", stats_.ttl_dropped}, {"invalid_ctrl", stats_.invalid_ctrl},
        {"watchdog", stats_.watchdog}, {"estop", stats_.estop},
        {"sessions_expired", stats_.sessions_expired}, {"dropped_tx", stats_.dropped_tx},
        {"corrupt_tx", stats_.corrupt_tx}, {"adapter_stall", stats_.adapter_stall},
        {"adapter_unhealthy", stats_.adapter_unhealthy},
        {"caps_dropped", stats_.caps_dropped}, {"seq_rekey", stats_.seq_rekey},
        {"hello_ack_dropped", stats_.hello_ack_dropped},
        {"auth_ok_dropped", stats_.auth_ok_dropped},
        {"viewer_broadcasts", stats_.viewer_broadcasts},
        {"viewer_feedback", stats_.viewer_feedback},
        {"safe_timeout", stats_.safe_timeout},
        {"session", {{"authenticated", authenticated_}, {"claimed", claimed_}, {"armed", armed_},
                     {"estop_latched", estop_latched_}, {"pending", pending_}}},
        {"viewer", {{"active", !viewers_.empty()},
                    {"authenticated", std::any_of(viewers_.begin(), viewers_.end(),
                        [](const ViewerSession& v) { return v.authenticated; })},
                    {"ready", std::any_of(viewers_.begin(), viewers_.end(),
                        [](const ViewerSession& v) { return v.ready; })},
                    {"count", viewers_.size()}}},
    };
    std::string tmp = config_.stats_file + ".tmp";
    std::ofstream out(tmp);
    if (!out) return;
    out << j.dump();
    out.close();
    std::rename(tmp.c_str(), config_.stats_file.c_str());
}

// ---------- main loop ----------

int UrcServer::run() {
    controller_caps_.json = cap_->canonical_json;
    controller_caps_.hash = cap_->caps_hash;

    std::unique_ptr<ModelHttpServer> model_http;
    if (!config_.model_zip.empty()) {
        const std::string& static_token = config_.model_token;
        model_http = std::make_unique<ModelHttpServer>(
            config_.bind, config_.web_port, config_.model_zip, config_.model_route,
            config_.model_cert, config_.model_key, config_.model_token_auto ? "" : static_token,
            0, config_.model_token_uses,
            config_.model_token_auto || !static_token.empty());
        std::string err;
        if (!model_http->start(err)) {
            std::cerr << "[mock] model http: " << err << std::endl;
            return 2;
        }
        model_http_ = model_http.get();
    }
    std::cout << "[mock] ctrl=" << config_.bind << ":" << config_.ctrl_port
              << " discovery=" << config_.discovery_port << " caps_hash=0x" << std::hex
              << caps_hash() << std::dec << " joints=" << cap_->joint_order.size() << std::endl;
    write_stats();
    next_telem_ms_ = next_model_ms_ = next_video_ms_ = next_stats_ms_ = monotonic_ms();
    while (!stop_ || !stop_->load()) {
        int rc = net::select_readable({ctrl_.fd(), discovery_.fd()}, 2);
        if (rc > 0) {
            while (auto datagram = ctrl_.recv()) handle_datagram(*datagram);
            while (auto datagram = discovery_.recv()) handle_discovery(*datagram);
        }
        tick();
    }
    if (model_http) model_http->stop();
    runtime_->safe(SafeAction::kZero);
    std::this_thread::sleep_for(std::chrono::milliseconds(20));
    runtime_->stop();
    write_stats();
    std::cout << "[mock] bye" << std::endl;
    return 0;
}

}  // namespace urc


