#include "urc/model_http.h"

#include <arpa/inet.h>
#include <fcntl.h>
#include <netinet/in.h>
#include <poll.h>
#include <sys/socket.h>
#include <sys/stat.h>
#include <unistd.h>

#include <algorithm>
#include <cctype>
#include <cerrno>
#include <chrono>
#include <csignal>
#include <cstring>
#include <fstream>
#include <iostream>
#include <vector>

namespace urc {

struct ModelHttpServer::Io {
    int fd = -1;
    SSL* ssl = nullptr;

    ssize_t read(void* buffer, size_t size) {
        return ssl ? SSL_read(ssl, buffer, static_cast<int>(size))
                   : ::recv(fd, buffer, size, 0);
    }

    ssize_t write(const void* buffer, size_t size) {
        return ssl ? SSL_write(ssl, buffer, static_cast<int>(size))
                   : ::send(fd, buffer, size, MSG_NOSIGNAL);
    }
};

ModelHttpServer::ModelHttpServer(std::string bind_addr, uint16_t port, std::string file,
                                 std::string route, std::string cert, std::string key,
                                 std::string token, uint64_t token_expires_ms, int token_uses,
                                 bool require_auth)
    : require_auth_(require_auth), bind_addr_(std::move(bind_addr)), port_(port),
      file_(std::move(file)), route_(std::move(route)), cert_(std::move(cert)),
      key_(std::move(key)) {
    if (!token.empty()) add_token(token, token_expires_ms, token_uses);
}

ModelHttpServer::~ModelHttpServer() { stop(); }

void ModelHttpServer::add_token(const std::string& token, uint64_t expires_ms, int uses) {
    if (token.empty()) return;
    std::lock_guard<std::mutex> lock(tokens_mu_);
    tokens_.push_back(TokenEntry{token, expires_ms, uses});
}

void ModelHttpServer::remove_token(const std::string& token) {
    if (token.empty()) return;
    std::lock_guard<std::mutex> lock(tokens_mu_);
    tokens_.erase(std::remove_if(tokens_.begin(), tokens_.end(),
                                 [&token](const TokenEntry& entry) {
                                     return entry.value == token;
                                 }),
                  tokens_.end());
}

bool ModelHttpServer::authorize(const std::string& request) {
    std::string lower = request;
    std::transform(lower.begin(), lower.end(), lower.begin(),
                   [](unsigned char c) { return static_cast<char>(std::tolower(c)); });
    const auto auth_pos = lower.find("\r\nauthorization:");
    std::string presented;
    if (auth_pos != std::string::npos) {
        const size_t value_start = auth_pos + 2 + std::strlen("authorization:");
        const auto value_end = request.find("\r\n", value_start);
        if (value_end != std::string::npos) {
            std::string value = request.substr(value_start, value_end - value_start);
            const auto first_nonspace = value.find_first_not_of(" \t");
            if (first_nonspace != std::string::npos) value.erase(0, first_nonspace);
            const auto last_nonspace = value.find_last_not_of(" \t");
            if (last_nonspace != std::string::npos) value.erase(last_nonspace + 1);
            if (value.rfind("Bearer ", 0) == 0) presented = value.substr(7);
        }
    }
    std::lock_guard<std::mutex> lock(tokens_mu_);
    if (tokens_.empty()) return !require_auth_;
    const auto now_ms = static_cast<uint64_t>(
        std::chrono::duration_cast<std::chrono::milliseconds>(
            std::chrono::steady_clock::now().time_since_epoch()).count());
    tokens_.erase(std::remove_if(tokens_.begin(), tokens_.end(),
                                 [now_ms](const TokenEntry& entry) {
                                     return entry.expires_ms != 0 && now_ms > entry.expires_ms;
                                 }),
                  tokens_.end());
    if (presented.empty()) return false;
    for (auto& entry : tokens_) {
        if (entry.value.size() != presented.size() ||
            CRYPTO_memcmp(entry.value.data(), presented.data(), presented.size()) != 0) {
            continue;
        }
        if (entry.uses == 0) return false;
        if (entry.uses > 0) --entry.uses;  // 单线程 accept，先扣减保证单次语义
        return true;
    }
    return false;
}

bool ModelHttpServer::start(std::string& err) {
    struct stat st {};
    if (::stat(file_.c_str(), &st) != 0 || !S_ISREG(st.st_mode)) {
        err = "model zip not found: " + file_;
        return false;
    }
    if (!cert_.empty() || !key_.empty()) {
        if (cert_.empty() || key_.empty()) {
            err = "tls requires both cert and key";
            return false;
        }
        OPENSSL_init_ssl(0, nullptr);
        ssl_ctx_ = SSL_CTX_new(TLS_server_method());
        if (ssl_ctx_ == nullptr) {
            err = "SSL_CTX_new failed";
            return false;
        }
        SSL_CTX_set_min_proto_version(ssl_ctx_, TLS1_2_VERSION);
        SSL_CTX_set_options(ssl_ctx_, SSL_OP_NO_COMPRESSION | SSL_OP_NO_RENEGOTIATION);
        if (SSL_CTX_use_certificate_chain_file(ssl_ctx_, cert_.c_str()) != 1 ||
            SSL_CTX_use_PrivateKey_file(ssl_ctx_, key_.c_str(), SSL_FILETYPE_PEM) != 1 ||
            SSL_CTX_check_private_key(ssl_ctx_) != 1) {
            err = "cannot load TLS cert/key";
            SSL_CTX_free(ssl_ctx_);
            ssl_ctx_ = nullptr;
            return false;
        }
        // TLS 写失败时避免 SIGPIPE 终止整个 mock。
        std::signal(SIGPIPE, SIG_IGN);
    }

    fd_ = ::socket(AF_INET, SOCK_STREAM, 0);
    if (fd_ < 0) {
        err = std::string("socket: ") + std::strerror(errno);
        return false;
    }
    int one = 1;
    ::setsockopt(fd_, SOL_SOCKET, SO_REUSEADDR, &one, sizeof(one));

    sockaddr_in addr{};
    addr.sin_family = AF_INET;
    addr.sin_port = htons(port_);
    if (bind_addr_.empty() || bind_addr_ == "0.0.0.0") {
        addr.sin_addr.s_addr = htonl(INADDR_ANY);
    } else if (::inet_pton(AF_INET, bind_addr_.c_str(), &addr.sin_addr) != 1) {
        err = "bad bind address: " + bind_addr_;
        ::close(fd_);
        fd_ = -1;
        return false;
    }
    if (::bind(fd_, reinterpret_cast<sockaddr*>(&addr), sizeof(addr)) != 0) {
        err = std::string("bind web_port: ") + std::strerror(errno);
        ::close(fd_);
        fd_ = -1;
        return false;
    }
    if (::listen(fd_, 8) != 0) {
        err = std::string("listen: ") + std::strerror(errno);
        ::close(fd_);
        fd_ = -1;
        return false;
    }
    thread_ = std::thread([this] { loop(); });
    std::cout << "[model-" << (ssl_ctx_ ? "https" : "http") << "] " << bind_addr_ << ":" << port_
              << " serving " << file_ << " at " << route_ << std::endl;
    return true;
}

void ModelHttpServer::stop() {
    if (stop_.exchange(true)) return;
    if (fd_ >= 0) ::shutdown(fd_, SHUT_RDWR);
    if (thread_.joinable()) thread_.join();
    if (fd_ >= 0) {
        ::close(fd_);
        fd_ = -1;
    }
    if (ssl_ctx_ != nullptr) {
        SSL_CTX_free(ssl_ctx_);
        ssl_ctx_ = nullptr;
    }
}

void ModelHttpServer::loop() {
    while (!stop_.load()) {
        pollfd p{fd_, POLLIN, 0};
        int rc = ::poll(&p, 1, 200);
        if (rc <= 0) continue;
        sockaddr_in peer{};
        socklen_t len = sizeof(peer);
        int client = ::accept(fd_, reinterpret_cast<sockaddr*>(&peer), &len);
        if (client < 0) continue;
        timeval timeout{2, 0};
        ::setsockopt(client, SOL_SOCKET, SO_RCVTIMEO, &timeout, sizeof(timeout));
        ::setsockopt(client, SOL_SOCKET, SO_SNDTIMEO, &timeout, sizeof(timeout));
        if (ssl_ctx_ != nullptr) {
            SSL* ssl = SSL_new(ssl_ctx_);
            if (ssl != nullptr) {
                SSL_set_fd(ssl, client);
                if (SSL_accept(ssl) == 1) {
                    Io io{client, ssl};
                    handle_client(io);
                }
                // 单向关闭即可；不等待 close_notify，避免 HTTP body 场景下客户端收到 RST。
                SSL_free(ssl);
            }
        } else {
            Io io{client, nullptr};
            handle_client(io);
        }
        ::close(client);
    }
}

bool ModelHttpServer::send_all(Io& io, const void* data, size_t size) {
    const auto* ptr = static_cast<const uint8_t*>(data);
    while (size > 0) {
        ssize_t sent = io.write(ptr, size);
        if (sent <= 0) return false;
        ptr += sent;
        size -= static_cast<size_t>(sent);
    }
    return true;
}

void ModelHttpServer::handle_client(Io& io) {
    std::string request;
    char buffer[1024];
    while (request.size() < 4096) {
        ssize_t n = io.read(buffer, sizeof(buffer));
        if (n <= 0) return;
        request.append(buffer, static_cast<size_t>(n));
        if (request.find("\r\n\r\n") != std::string::npos) break;
    }
    const auto line_end = request.find("\r\n");
    if (line_end == std::string::npos) return;
    const auto header_end = request.find("\r\n\r\n");
    if (header_end != std::string::npos) {
        std::string lower_headers = request.substr(0, header_end);
        std::transform(lower_headers.begin(), lower_headers.end(), lower_headers.begin(),
                       [](unsigned char c) { return static_cast<char>(std::tolower(c)); });
        auto cl_pos = lower_headers.find("\r\ncontent-length:");
        if (cl_pos == std::string::npos && lower_headers.rfind("content-length:", 0) == 0) {
            cl_pos = 0;
        }
        if (cl_pos != std::string::npos) {
            const auto value_start = lower_headers.find(':', cl_pos) + 1;
            const auto value_end = lower_headers.find("\r\n", value_start);
            const auto length = static_cast<size_t>(
                std::strtoull(lower_headers.substr(value_start, value_end - value_start).c_str(),
                              nullptr, 10));
            size_t have = request.size() - (header_end + 4);
            while (have < length && length <= 1024 * 1024) {
                char sink[1024];
                const auto n = io.read(sink, sizeof(sink));
                if (n <= 0) break;
                have += static_cast<size_t>(n);
            }
        }
    }
    if (!authorize(request)) {
        static const char body[] = "unauthorized\n";
        std::string response = "HTTP/1.1 401 Unauthorized\r\nConnection: close\r\nContent-Length: 13\r\n\r\n" + std::string(body);
        send_all(io, response.data(), response.size());
        return;
    }
    const std::string first = request.substr(0, line_end);
    if (first.rfind("GET ", 0) != 0) {
        static const char body[] = "method not allowed\n";
        std::string response = "HTTP/1.1 405 Method Not Allowed\r\nConnection: close\r\nContent-Length: 19\r\n\r\n" + std::string(body);
        send_all(io, response.data(), response.size());
        return;
    }
    const auto path_end = first.find(' ', 4);
    const std::string path = first.substr(4, path_end == std::string::npos ? std::string::npos : path_end - 4);
    if (path != route_) {
        static const char body[] = "not found\n";
        std::string response = "HTTP/1.1 404 Not Found\r\nConnection: close\r\nContent-Length: 10\r\n\r\n" + std::string(body);
        send_all(io, response.data(), response.size());
        return;
    }
    std::ifstream input(file_, std::ios::binary);
    if (!input) return;
    input.seekg(0, std::ios::end);
    const auto size = static_cast<size_t>(input.tellg());
    input.seekg(0, std::ios::beg);
    std::string header = "HTTP/1.1 200 OK\r\nContent-Type: application/zip\r\n"
                         "Cache-Control: no-store\r\nConnection: close\r\nContent-Length: " +
                         std::to_string(size) + "\r\n\r\n";
    if (!send_all(io, header.data(), header.size())) return;
    std::vector<char> chunk(64 * 1024);
    while (input) {
        input.read(chunk.data(), static_cast<std::streamsize>(chunk.size()));
        std::streamsize got = input.gcount();
        if (got <= 0) break;
        if (!send_all(io, chunk.data(), static_cast<size_t>(got))) return;
    }
}

}  // namespace urc
