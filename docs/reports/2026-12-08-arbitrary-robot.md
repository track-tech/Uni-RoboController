# 任意机器人模型 + 全手柄按键（2026-12-08）

## 1. 任意机器人模型

驾驶/模型页不再写死 M20 资产，按当前 CAPS 的 `model` 字段加载：

1. `bundle_hash` 等于内置 M20 资产 hash：直接用内置资产；
2. 否则查 `cache/models/<bundle_hash>`；
3. 缓存没有时，从 CAPS 的 `web_port` + `model.url` 下载，`ModelCache` 校验 hash；
4. 下载后解析任意 `urdf+stl/v1` 包，按 `joint_order` 驱动。

- debug 使用 `http://host:web_port`；release 使用 `https://`（生产安全边界）。
- 模型缺失/格式不支持/下载失败时显示错误，不再误显示 M20。
- 查看器标题/形态也改为 CAPS 动态值。

实测：mock 使用 `TestBot` capability + 修改过 hash 的 URDF 包（`fa19beb8…`），App 下载到
`cache/models/fa19…`，驾驶页显示 `TestBot` 模型，证明不是内置资产回退。

![任意机器人](../../design/screens/drive-arbitrary.png)

## 2. 全手柄按键

`GamepadState` 保留全部 Android 按键，并映射为 URC `buttons[2]`：

| bit | 按键 | bit | 按键 |
|---|---|---|---|
| 0–3 | A/B/X/Y | 4–5 | L1/R1 |
| 6–7 | L2/R2（含模拟扳机 >0.5） | 8–9 | L3/R3 |
| 10–12 | START/SELECT/MODE | 13–17 | 方向键上/下/左/右/中 |
| 18–33 | BUTTON_1..16 | | |

- 控制循环每 20 ms 发送 2 个 u32 字，不再只发摇杆。
- 失焦/暂停清空输入，避免卡键。
- Agent 的 `AdapterCommand.buttons` 从 `uint16_t` 扩为 `uint64_t`，不再截断高 32 位。
- 驾驶页底栏显示当前按键标签。

## 3. 验证

- App tests **34**（新增按键映射 5 个），protocol **17**，lint 0；
- `ctest` 5/5；
- 任意机器人 debug 下载/加载实测通过；release M20 回归通过；
- CI run 47868473082 全绿。
- 已知边界：只支持 `urdf+stl/v1`，不支持 GLB；release 任意机器人模型服务需 HTTPS。
