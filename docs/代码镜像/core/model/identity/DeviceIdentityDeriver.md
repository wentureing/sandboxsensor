# DeviceIdentityDeriver.kt

## 职责

- 负责：按 `instanceId` 确定性派生设备标识（androidId/imei/imsi/phone/simSerial/macAddress/serial/advertisingId）的纯函数集合。
- 不负责：读取宿主真值、写文件、日志、开关（由 `GuestProcessIdentity` / 调用方负责）。

## 函数

| 签名 | 作用 | 副作用 / 前提 |
| --- | --- | --- |
| `androidId(instanceId): String` | 派生 16 位 hex ANDROID_ID | 纯函数；骨架 `TODO` |
| `imei(instanceId): String` | 派生 15 位 IMEI（Luhn） | 同上 |
| `imsi(instanceId, mcc, mnc): String` | 派生 15 位 IMSI | 同上 |
| `phone(instanceId) / simSerial(instanceId) / macAddress(instanceId) / serial(seed) / advertisingId(instanceId)` | 派生对应字段 | 同上 |
| `luhnCheckDigit(number): Char` | Luhn 校验位 | 同上 |

## 偏差登记

| 偏差 | 原因 | 类型 | 观测 |
| --- | --- | --- | --- |
| 骨架阶段全部 `TODO()` | 先骨架后实现（2026-12-15 用户口径） | 待实现 | 实现时须与 `IdentitySpoofingEngine` 现有生成规则逐字一致（规则 10） |

## 约束与坑

- 纯 JVM 可测：实现阶段必须补 `DeviceIdentityDeriverTest`（同 instanceId 稳定、不同 instanceId 不同、Luhn 有效）。
- 输出只依赖入参（不读宿主），保证多 guest 隔离与可重现。
