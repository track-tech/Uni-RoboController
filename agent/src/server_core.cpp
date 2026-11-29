// Copyright (c) 2026-2027 zbc
// C++ mock 服务端实现：发现/认证/会话/控制/遥测/模型/视频/看门狗/急停/注入。
#include "urc/server_core.h"

#include <openssl/evp.h>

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
constexpr uint16_t kErrAuth = 0x0101;
constexpr uint16_t kErrRole = 0x0103;
constexpr uint16_t kErrRange = 0x0301;
constexpr uint16_t kErrEstop = 0x0302;
constexpr uint16_t kErrLocked = 0x0602;

std::vector<uint8_t> random_bytes(size_t n, std::mt19937& rng) {    std::vector<uint8_t> out(n);
    for (auto& b : out) b = static_cast<uint8_t>(rng() & 0xFF);
    return out;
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
    std::mt19937 rng(static_cast<uint32_t>(std::random_device{}()));
    auto bytes = random_bytes(32, rng);
    std::memcpy(secret_.data(), bytes.data(), secret_.size());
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
    send(kEvent, pack_event(ev));
}

void UrcServer::send_caps() {
    auto payload = pack_caps_raw(std::span<const uint8_t>(
        reinterpret_cast<const uint8_t*>(cap_->canonical_json.data()), cap_->canonical_json.size()));
    auto parts = fragment_payload(payload, 1190, 0x1000);
    for (size_t i = 0; i < parts.size(); ++i) {
        send(kCaps, parts[i], i + 1 == parts.size() ? kFlagLastFrag : 0, kStreamConfig);
    }
}

void UrcServer::send_telem() {
    auto view = runtime_->telemetry();
    Telemetry t;
    t.seq = ++telem_seq_;
    t.ts_us = net::now_us();
    t.fsm_state = estop_latched_ ? 2 : ((adapter_stalled_ || state_invalid_) ? 3 : (armed_ ? 1 : 0));
    t.fault_flags = fault_flags();
    t.battery_pct = view.battery_pct;
    t.x = view.x;
    t.y = view.y;
    t.yaw = view.yaw;
    t.policy_name = view.policy_name;
    t.remote_age_ms = last_ctrl_ms_ ? static_cast<uint32_t>(monotonic_ms() - last_ctrl_ms_) : 9999;
    send(kTelem, pack_telem(t), 0, kStreamTelemetry);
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
    send(kModelState, pack_model_state(s), 0, kStreamTelemetry);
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
    ann.caps_hash = cap_->caps_hash;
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
        if (!authenticated_ || !has_ctx_ || datagram.from != peer_) {
            ++stats_.gate_drop;
            return;
        }
        auto frame = unpack_frame(data, &ctx_, false);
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
        on_hello(frame, from);
    } else if (frame.type == kAuth) {
        on_auth(frame, from);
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
    reset_session(true);
    has_peer_ = true;
    peer_ = from;
    pending_ = true;
    pending_since_ms_ = monotonic_ms();
    session_id_ = next_random();
    app_nonce_ = hello.app_nonce;
    auto rng = std::mt19937(next_random());
    auto rn = random_bytes(16, rng);
    std::memcpy(robot_nonce_.data(), rn.data(), robot_nonce_.size());
    ctx_ = CryptoContext::derive(secret_, app_nonce_, robot_nonce_);
    has_ctx_ = true;
    HelloAck ack;
    ack.session_id = session_id_;
    ack.robot_id = cap_->robot_id;
    ack.robot_name = cap_->name;
    ack.form = cap_->form;
    ack.robot_nonce = robot_nonce_;
    ack.caps_hash = cap_->caps_hash;
    ack.ctrl_port = config_.ctrl_port;
    ack.video_port = 0;
    ack.depth_port = 0;
    ack.map_port = 0;
    ack.web_port = config_.web_port;
    ack.auth_required = 1;
    send(kHelloAck, pack_hello_ack(ack), 0, kStreamCtrl, from, false);
}

void UrcServer::on_auth(const Frame& frame, const net::Address& from) {
    uint64_t now = monotonic_ms();
    auto locked = lock_until_ms_.find(from.key());
    if (locked != lock_until_ms_.end() && now < locked->second) {
        send_error(kErrLocked, "auth locked", from, false);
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
    send(kAuthOk, pack_auth_ok(0, ctx_.key_confirm, net::now_us()), 0, kStreamCtrl, from, false);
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
                send_error(kErrRole, "controller occupied");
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
    cmd.buttons = static_cast<uint16_t>(ctrl.buttons.size() > 0 ? ctrl.buttons[0] & 0xFFFF : 0);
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
    runtime_->disarm();
    runtime_->safe(SafeAction::kZero);
}

uint16_t UrcServer::fault_flags() const {
    uint16_t flags = 0;
    if (watchdog_fired_) flags |= 0x0001;
    if (estop_latched_) flags |= 0x0002;
    if (adapter_stalled_) flags |= 0x0010;      // bit4 adapter_fault/stall
    if (state_invalid_) flags |= 0x0010;        // bit4 输出契约错误
    if (safe_pending_) flags |= 0x0020;         // bit5 safe_action_pending
    return flags;
}

void UrcServer::tick() {
    uint64_t now = monotonic_ms();
    if (pending_ && now - pending_since_ms_ > static_cast<uint64_t>(config_.session_timeout_ms)) {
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
    if (authenticated_) {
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
        {"safe_timeout", stats_.safe_timeout},
        {"session", {{"authenticated", authenticated_}, {"claimed", claimed_}, {"armed", armed_},
                     {"estop_latched", estop_latched_}, {"pending", pending_}}},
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
    std::cout << "[mock] ctrl=" << config_.bind << ":" << config_.ctrl_port
              << " discovery=" << config_.discovery_port << " caps_hash=0x" << std::hex
              << cap_->caps_hash << std::dec << " joints=" << cap_->joint_order.size() << std::endl;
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
    runtime_->safe(SafeAction::kZero);
    std::this_thread::sleep_for(std::chrono::milliseconds(20));
    runtime_->stop();
    write_stats();
    std::cout << "[mock] bye" << std::endl;
    return 0;
}

}  // namespace urc


