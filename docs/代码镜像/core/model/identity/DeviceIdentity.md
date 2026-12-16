# DeviceIdentity.kt

## 职责

- 负责：`identity.json` 的数据模型（`DeviceIdentity` / `IdentityField` / `IdentitySources` 常量）与字段键名常量。
- 不负责：文件读写（`IdentityFile`）、派生规则（`DeviceIdentityDeriver`）、进程级单例（`GuestProcessIdentity`）。

## 函数

| 签名 | 作用 | 副作用 / 前提 |
| --- | --- | --- |
| `value(key): String?` | 取 `fields[key].value` | 纯函数 |
| `androidId` / `imei` / `imsi` / `macAddress`（getter） | 常用字段快捷取值 | 纯函数 |
| `withField(key, value, source)` | 复制并替换一个字段 | 纯函数（不改原对象） |

## 偏差登记

| 偏差 | 原因 | 类型 | 观测 |
| --- | --- | --- | --- |
| 无（新建） | 对齐 `设计-设备身份API接线骨架.md` §四 JSON 结构 | — | 单测待批次 I 实现时补 |

## 约束与坑

- 骨架阶段（2026-12-15）：仅数据类与常量，可编译；无运行时行为。
- `source` 使用 String（`IdentitySources` 常量）而非 enum，兼容文档中组合来源（如 `inherit-mcc+derive-msin`）。
- `schema` 当前固定 1；`IdentityFile` 校验只接受 `SCHEMA`。
