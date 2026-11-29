// Copyright (c) 2026-2027 zbc
// urc-reference-agent：最小参考 Agent（UrcServer + SimAdapter），配置驱动、默认无相机。
#include <atomic>
#include <csignal>
#include <filesystem>
#include <fstream>
#include <iostream>
#include <string>

#include "nlohmann/json.hpp"
#include "urc/server_core.h"

namespace {

std::atomic<bool> g_stop{false};
void on_signal(int) { g_stop.store(true); }

void usage() {
    std::cout << "Usage: urc-reference-agent [options]\n"
                 "  --config PATH            config JSON (default reference/agent.json)\n"
                 "  --check-config           validate config and exit\n"
                 "  --bind ADDR              override bind address\n"
                 "  --ctrl-port PORT         override control port\n"
                 "  --discovery-port PORT    override discovery port\n"
                 "  --web-port PORT          override advertised web port (0=off)\n"
                 "  --capability PATH        override capability JSON\n"
                 "  --secret-file PATH       override secret file (required)\n"
                 "  --stats-file PATH        override stats JSON path\n"
                 "  --camera / --no-camera   enable/disable RGB test stream\n"
                 "  --watchdog-ms MS         override watchdog (300)\n"
                 "  --ctrl-ttl-ms MS         override control TTL (200)\n"
                 "  --session-timeout-ms MS  override session timeout (5000)\n"
                 "  --test-hooks             enable test-only hooks (hold/stale/stall)\n"
                 "  --adapter-stall-ms MS    test hook: block first adapter command\n"
                 "  --hold-next-ms MS        test hook: hold next CTRL\n"
                 "  --stale-state            test hook: stop MODEL_STATE\n"
                 "  --verbose                verbose logs\n"
                 "  --help                   show this help\n";
}

struct JsonConfig {
    std::string bind = "127.0.0.1";
    int ctrl_port = 47800;
    int discovery_port = 47810;
    int web_port = 0;
    std::string capability;
    std::string secret_file;
    std::string stats_file;
    std::string adapter = "sim";
    bool camera = false;
    int session_timeout_ms = 5000;
    int watchdog_ms = 300;
    int ctrl_ttl_ms = 200;
    bool verbose = false;
};

bool load_json_config(const std::string& path, JsonConfig& cfg, std::string& err) {
    std::ifstream in(path);
    if (!in) {
        err = "cannot open config: " + path;
        return false;
    }
    nlohmann::json j;
    try {
        in >> j;
    } catch (const std::exception& exc) {
        err = std::string("bad config json: ") + exc.what();
        return false;
    }
    static const char* kKnown[] = {"bind", "ctrl_port", "discovery_port", "web_port", "capability",
                                   "secret_file", "stats_file", "adapter", "camera",
                                   "session_timeout_ms", "watchdog_ms", "ctrl_ttl_ms", "verbose"};
    for (const auto& [key, _] : j.items()) {
        bool known = false;
        for (const char* k : kKnown) known = known || key == k;
        if (!known) {
            err = "unknown config field: " + key;
            return false;
        }
    }
    const std::filesystem::path base = std::filesystem::path(path).parent_path();
    auto resolve = [&](const std::string& p) {
        std::filesystem::path v(p);
        return v.is_absolute() ? v.string() : (base / v).lexically_normal().string();
    };
    if (!j.contains("capability") || !j.contains("secret_file")) {
        err = "capability and secret_file are required";
        return false;
    }
    cfg.bind = j.value("bind", cfg.bind);
    cfg.ctrl_port = j.value("ctrl_port", cfg.ctrl_port);
    cfg.discovery_port = j.value("discovery_port", cfg.discovery_port);
    cfg.web_port = j.value("web_port", cfg.web_port);
    cfg.capability = resolve(j.value("capability", ""));
    cfg.secret_file = resolve(j.value("secret_file", ""));
    cfg.stats_file = resolve(j.value("stats_file", ""));
    cfg.adapter = j.value("adapter", cfg.adapter);
    cfg.camera = j.value("camera", cfg.camera);
    cfg.session_timeout_ms = j.value("session_timeout_ms", cfg.session_timeout_ms);
    cfg.watchdog_ms = j.value("watchdog_ms", cfg.watchdog_ms);
    cfg.ctrl_ttl_ms = j.value("ctrl_ttl_ms", cfg.ctrl_ttl_ms);
    cfg.verbose = j.value("verbose", cfg.verbose);
    if (cfg.capability.empty() || cfg.secret_file.empty()) {
        err = "capability and secret_file are required";
        return false;
    }
    if (cfg.adapter != "sim") {
        err = "unsupported adapter: " + cfg.adapter;
        return false;
    }
    return true;
}

bool validate_secret(const std::string& path, std::string& err) {
    std::ifstream in(path, std::ios::binary);
    if (!in) {
        err = "secret file missing: " + path;
        return false;
    }
    std::vector<char> buf((std::istreambuf_iterator<char>(in)), std::istreambuf_iterator<char>());
    if (buf.size() != 32) {
        err = "secret file must be 32 bytes: " + path;
        return false;
    }
    return true;
}

bool validate_stats(const std::string& path, std::string& err) {
    if (path.empty()) return true;
    std::filesystem::path parent = std::filesystem::path(path).parent_path();
    if (!parent.empty() && !std::filesystem::exists(parent)) {
        err = "stats directory missing: " + parent.string();
        return false;
    }
    std::ofstream probe(path + ".probe", std::ios::binary);
    if (!probe) {
        err = "stats file not writable: " + path;
        return false;
    }
    probe.close();
    std::error_code ec;
    std::filesystem::remove(path + ".probe", ec);
    return true;
}

}  // namespace

int main(int argc, char** argv) {
    std::string config_path = "reference/agent.json";
    bool check_only = false;
    bool cli_camera = false, camera_set = false, test_hooks = false;
    bool cli_verbose = false;
    JsonConfig cfg;
    std::string cli_bind, cli_cap, cli_secret, cli_stats;
    int cli_ctrl = -1, cli_disc = -1, cli_web = -1, cli_watch = -1, cli_ttl = -1, cli_session = -1;
    int hold_next = 0;
    int adapter_stall_ms = 0;
    bool stale_state = false;

    for (int i = 1; i < argc; ++i) {
        std::string arg = argv[i];
        auto next = [&](const char* name) -> std::string {
            if (i + 1 >= argc) {
                std::cerr << "missing value for " << name << std::endl;
                std::exit(2);
            }
            return argv[++i];
        };
        try {
            if (arg == "--config") config_path = next("--config");
            else if (arg == "--check-config") check_only = true;
            else if (arg == "--bind") cli_bind = next("--bind");
            else if (arg == "--ctrl-port") cli_ctrl = std::stoi(next("--ctrl-port"));
            else if (arg == "--discovery-port") cli_disc = std::stoi(next("--discovery-port"));
            else if (arg == "--web-port") cli_web = std::stoi(next("--web-port"));
            else if (arg == "--capability") cli_cap = next("--capability");
            else if (arg == "--secret-file") cli_secret = next("--secret-file");
            else if (arg == "--stats-file") cli_stats = next("--stats-file");
            else if (arg == "--camera") { cli_camera = true; camera_set = true; }
            else if (arg == "--no-camera") { cli_camera = false; camera_set = true; }
            else if (arg == "--watchdog-ms") cli_watch = std::stoi(next("--watchdog-ms"));
            else if (arg == "--ctrl-ttl-ms") cli_ttl = std::stoi(next("--ctrl-ttl-ms"));
            else if (arg == "--session-timeout-ms") cli_session = std::stoi(next("--session-timeout-ms"));
            else if (arg == "--test-hooks") test_hooks = true;
            else if (arg == "--adapter-stall-ms") adapter_stall_ms = std::stoi(next("--adapter-stall-ms"));
            else if (arg == "--hold-next-ms") hold_next = std::stoi(next("--hold-next-ms"));
            else if (arg == "--stale-state") stale_state = true;
            else if (arg == "--verbose") cli_verbose = true;
            else if (arg == "--help" || arg == "-h") { usage(); return 0; }
            else { std::cerr << "unknown option: " << arg << std::endl; usage(); return 2; }
        } catch (const std::exception& exc) {
            std::cerr << "bad argument " << arg << ": " << exc.what() << std::endl;
            return 2;
        }
    }

    std::string err;
    if (!load_json_config(config_path, cfg, err)) {
        std::cerr << "config error: " << err << std::endl;
        return 2;
    }
    if (!cli_bind.empty()) cfg.bind = cli_bind;
    if (cli_ctrl > 0) cfg.ctrl_port = cli_ctrl;
    if (cli_disc > 0) cfg.discovery_port = cli_disc;
    if (cli_web >= 0) cfg.web_port = cli_web;
    if (!cli_cap.empty()) cfg.capability = cli_cap;
    if (!cli_secret.empty()) cfg.secret_file = cli_secret;
    if (!cli_stats.empty()) cfg.stats_file = cli_stats;
    if (camera_set) cfg.camera = cli_camera;
    if (cli_watch > 0) cfg.watchdog_ms = cli_watch;
    if (cli_ttl > 0) cfg.ctrl_ttl_ms = cli_ttl;
    if (cli_session > 0) cfg.session_timeout_ms = cli_session;
    if (cli_verbose) cfg.verbose = true;
    if ((hold_next > 0 || stale_state || adapter_stall_ms > 0) && !test_hooks) {
        std::cerr << "test hooks require --test-hooks" << std::endl;
        return 2;
    }
#ifndef URC_ENABLE_TEST_HOOKS
    if (test_hooks) {
        std::cerr << "test hooks are disabled in this build" << std::endl;
        return 2;
    }
#endif
    if (!validate_secret(cfg.secret_file, err) || !validate_stats(cfg.stats_file, err)) {
        std::cerr << "config error: " << err << std::endl;
        return 2;
    }
    if (check_only) {
        urc::AdapterConfig adapter_cfg;
        adapter_cfg.capability = cfg.capability;
        adapter_cfg.camera = cfg.camera;
        adapter_cfg.strict_media = true;
        auto adapter = urc::make_sim_adapter();
        std::string init_err;
        if (!adapter->init(adapter_cfg, init_err)) {
            std::cerr << "config error: " << init_err << std::endl;
            return 2;
        }
        urc::net::UdpSocket ctrl_probe, discovery_probe;
        if (!ctrl_probe.open(cfg.bind, static_cast<uint16_t>(cfg.ctrl_port))) {
            std::cerr << "config error: ctrl port unavailable: " << cfg.ctrl_port << std::endl;
            return 2;
        }
        if (!discovery_probe.open(cfg.bind, static_cast<uint16_t>(cfg.discovery_port))) {
            std::cerr << "config error: discovery port unavailable: " << cfg.discovery_port << std::endl;
            return 2;
        }
        std::cout << "[reference-agent] config ok: " << config_path << std::endl;
        return 0;
    }

    urc::ServerConfig server_cfg;
    server_cfg.bind = cfg.bind;
    server_cfg.ctrl_port = static_cast<uint16_t>(cfg.ctrl_port);
    server_cfg.discovery_port = static_cast<uint16_t>(cfg.discovery_port);
    server_cfg.web_port = static_cast<uint16_t>(cfg.web_port);
    server_cfg.capability = cfg.capability;
    server_cfg.secret_file = cfg.secret_file;
    server_cfg.stats_file = cfg.stats_file;
    server_cfg.no_camera = !cfg.camera;
    server_cfg.stale_state = stale_state;
    server_cfg.hold_next_ms = hold_next;
    server_cfg.watchdog_ms = cfg.watchdog_ms;
    server_cfg.ctrl_ttl_ms = cfg.ctrl_ttl_ms;
    server_cfg.session_timeout_ms = cfg.session_timeout_ms;
    server_cfg.test_hooks = test_hooks;
    server_cfg.adapter_stall_ms = adapter_stall_ms;
    server_cfg.verbose = cfg.verbose;
    server_cfg.strict_media = true;
    server_cfg.policy_name = "reference";

    std::signal(SIGINT, on_signal);
    std::signal(SIGTERM, on_signal);
    try {
        urc::UrcServer server(server_cfg, urc::make_sim_adapter());
        server.set_stop_flag(&g_stop);
        return server.run();
    } catch (const std::exception& exc) {
        std::cerr << "urc-reference-agent failed: " << exc.what() << std::endl;
        return 1;
    }
}
