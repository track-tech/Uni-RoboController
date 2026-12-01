# M20_Piper 模型资产来源

- 上游：<https://github.com/DeepRoboticsLab/deep_robotics_model>
- 路径：`M20_Piper/urdf/`（`M20_Piper.urdf` + `meshes/*.STL`，27 个网格）
- 许可：BSD 3-Clause（见同目录 `LICENSE.txt`，版权归 DeepRoboticsLab）
- 本次引入：仅用于 App 内 URDF 加载/渲染的功能验证，未修改几何。

## 已知上游问题

`M20_Piper.urdf` 第 70 行 `fl_hipx_joint` 的 `<limit upper="0。611">` 使用了全角句号
（U+3002）而非小数点，标准 URDF 解析器会直接报错。本 App 的解析器会在加载时检测并
按小数点修正，同时在界面上提示该告警；不会静默当成 0。

若后续把该模型包纳入正式测试资产，应先向上游修正，或使用修正后的副本并记录哈希。

Bundle hash (`urdf+stl/v1`): `06b8aa63ed566c25afe695e7ab9cdbaaaa97fff1bbb6f0849d04d6413adb8898`
