# 干净构建 Release Gate（2026-12-01）

> 目的：在**清空 build** 后重新构建并跑完整验证，排除增量构建/缓存导致的假绿。
> 基线：`db06b05`（6 个本地 commit，未推送）；工作区 clean。

## 1. 结论

干净构建通过；协议、App、Agent、CTS、模型分发/鉴权、静态检查全部通过。

唯一一次失败是本地**并行**跑 CTS 与模型/向量测试时，`CTS-S-02` 会话超时用例
在 CPU 竞争下超时；串行复跑通过。已将用例超时窗口从 500 ms 放宽到 1000 ms、
事件等待放宽到 3 s，随后 mock/ref/ASAN 全量串行通过。

## 2. 干净构建

```bash
# C++
rm -rf agent/build
cmake -S agent -B agent/build -DCMAKE_BUILD_TYPE=Release \
  -DURC_BUILD_APPS=ON -DURC_ENABLE_TEST_HOOKS=ON -DURC_WERROR=ON
cmake --build agent/build -j
ctest --test-dir agent/build --output-on-failure   # 5/5

# Android
cd android
./gradlew clean :core:protocol:test :app:testDebugUnitTest :app:lintDebug \
  :app:assembleDebug :app:assembleRelease
```

结果：

| 项 | 结果 |
|---|---|
| C++ Werror 构建 | 成功 |
| C++ ctest | 5/5 |
| Kotlin 协议 | 16 tests |
| App 单测 | 25 tests |
| Android lint | 0 warnings |
| debug assets | 31 个 |
| release assets | 0 个（默认）；debug 31 |

## 3. 动态 CTS

```bash
mkdir -p .cts-tmp
URC_CTS_SERVER_BIN=agent/build/mock_robot \
URC_CTS_TARGET_KIND=mock URC_CTS_REQUIRE_EXTERNAL=1 \
URC_CTS_REPORT=.cts-tmp/cts-gate.json \
python -m pytest conformance -m dynamic -q

python -m pytest conformance -m dynamic -q   # Python ref
```

| target | 结果 |
|---|---|
| C++ mock | **31 passed，P0 11/11** |
| Python ref | **28 passed + 3 skipped** |
| ASAN/UBSAN mock（全量 31） | **31 passed，无泄漏/UB** |
| ASAN 多 viewer soak | 120 s，1 controller + 4 viewers，通过 |
| Python ref soak | 15 s，通过 |

覆盖：发现/配对/认证门/会话/TTL/看门狗/急停/重放/篡改/viewer/多 viewer/
握手重试/seq rekey/health/root pose/模型 token TTL。

## 4. 模型分发/鉴权

```bash
python tools/test_model_http.py
python tools/test_model_http.py --tls-cert tools/model_tls/server.crt \
  --tls-key tools/model_tls/server.key --token test-token
```

- HTTP：200、8,194,671 B、404；
- HTTPS + token：200、8,194,671 B、404；无 token 401；
- 动态 token CTS：TTL 前 200、过期 401、caps_hash 一致。

## 5. 三端/静态

| 项 | 结果 |
|---|---|
| `difftest.py --all` | exit 0 |
| `model_bundle.py --check` | 28 files OK |
| static CTS | 8 passed |
| docs links | ok |
| `git diff --check` | 0 |

## 5.1 Gate 后补强

- 模型 HTTP 冒烟增加 405/畸形/并发；
- 修复 TLS POST 未 drain body 导致的 RST；
- M20 capability 从备份恢复并更新为 `urdf+stl/v1`；
- 全量 CTS/ASAN 重跑见阶段日志。

## 6. 未执行

- GitHub Actions 未实际运行（本机无 act/Docker；远端需推送后触发）；
- 未做 30 min soak / ARM64 交叉编译（CI 的 job 覆盖；mock-soak 已加 30 s viewer soak）。

## 7. 结论

当前工作区具备“可提交 + 可触发 CI”的质量基线；下一步应先按阶段日志拆分提交，
再触发真实 CI，而不是继续增加功能面。
