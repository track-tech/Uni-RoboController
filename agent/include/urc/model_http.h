#pragma once

#include <openssl/ssl.h>

#include <atomic>
#include <cstdint>
#include <mutex>
#include <string>
#include <thread>
#include <vector>

namespace urc {

/**
 * 最小只读 HTTP(S) 模型服务：GET <route> 返回固定 zip。
 * 配置 cert/key 时启用 TLS；仅用于 mock/参考 Agent，不承担生产鉴权。
 */
class ModelHttpServer {
public:
    ModelHttpServer(std::string bind_addr, uint16_t port, std::string file, std::string route,
                    std::string cert = "", std::string key = "", std::string token = "",
                    uint64_t token_expires_ms = 0, int token_uses = -1,
                    bool require_auth = false);
    ~ModelHttpServer();

    ModelHttpServer(const ModelHttpServer&) = delete;
    ModelHttpServer& operator=(const ModelHttpServer&) = delete;

    bool start(std::string& err);
    void stop();
    /** 注册/注销会话 token；空 token 表示不鉴权。 */
    void add_token(const std::string& token, uint64_t expires_ms, int uses);
    void remove_token(const std::string& token);

private:
    struct Io;
    void loop();
    void handle_client(Io& io);
    bool send_all(Io& io, const void* data, size_t size);
    bool authorize(const std::string& presented);

    struct TokenEntry {
        std::string value;
        uint64_t expires_ms = 0;
        int uses = -1;
    };
    std::vector<TokenEntry> tokens_;
    std::mutex tokens_mu_;
    bool require_auth_ = false;

    std::string bind_addr_;
    uint16_t port_ = 0;
    std::string file_;
    std::string route_;
    std::string cert_;
    std::string key_;
    int fd_ = -1;
    SSL_CTX* ssl_ctx_ = nullptr;
    std::atomic<bool> stop_{false};
    std::thread thread_;
};

}  // namespace urc
