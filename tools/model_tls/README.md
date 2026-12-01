# 测试用 TLS 证书

仅用于本地 emulator / mock 的 HTTPS 模型下载验证，**不是生产证书**。

- `server.crt`：自签名证书，SAN = `IP:10.0.2.2, DNS:localhost`
- `server.key`：测试私钥，权限 600
- Android debug 通过 `src/debug/res/raw/model_test_cert.pem` 信任该证书
- 生产必须替换为受系统信任的证书，并关闭 cleartext

重新生成：

```bash
openssl req -x509 -newkey rsa:2048 -nodes -days 3650 \
  -keyout tools/model_tls/server.key -out tools/model_tls/server.crt \
  -subj "/CN=10.0.2.2" -addext "subjectAltName=IP:10.0.2.2,DNS:localhost"
cp tools/model_tls/server.crt android/app/src/debug/res/raw/model_test_cert.pem
```
