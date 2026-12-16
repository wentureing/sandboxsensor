# IdentityFile.kt

## 职责

- 负责：`identity.json` 的文件名常量、读写、JSON 编解码与 schema 校验。
- 不负责：何时生成（`CmdReceiver IDENTITY_GEN` / 安装时自动生成）、安装级目录计算。

## 函数

| 签名 | 作用 | 副作用 / 前提 |
| --- | --- | --- |
| `fileOf(dir): File` | 返回 `<dir>/identity.json` | 纯函数 |
| `read(file): DeviceIdentity?` | 读取并校验（schema/必填）；失败返回 null | 读文件；骨架 `TODO` |
| `write(file, identity): Boolean` | 原子写入（临时文件 + rename） | 写文件；骨架 `TODO` |
| `encode(identity): String` / `decode(json): DeviceIdentity?` | JSON 编解码 | 纯函数；骨架 `TODO` |
| `isValid(identity): Boolean` | schema 与字段约束校验 | 纯函数；骨架 `TODO` |

## 偏差登记

| 偏差 | 原因 | 类型 | 观测 |
| --- | --- | --- | --- |
| 骨架阶段全部 `TODO()` | 先骨架后实现 | 待实现 | 实现时补 `IdentityFileTest`（round-trip / 非法 JSON / schema 不符） |

## 约束与坑

- 路径：`virtual/data/<instanceId>/identity.json`；改完需 STOP + LAUNCH（与 `path_spoof.conf` 一致）。
- 失败必须返回 null/false 并让调用方走「纯派生兜底」，不可抛到 guest 生命周期。
