# DeviceIdentifierPolicy.kt

## 职责

- 负责：设备标识类 API（Telephony IMEI/MEID/DeviceId/IMSI/SimSerial、`Build.getSerial`）在 Android 10+ 下的**异常语义决策**（返回 null / 抛 SecurityException / 透传），纯逻辑。
- 不负责：实际调用原 Binder、读取 guest 权限状态、写日志（调用方 `TelephonyManagerProxyHandler` 负责）。

## 函数

| 签名 | 作用 | 副作用 / 前提 |
| --- | --- | --- |
| `DeviceIdentifierApi.fromMethodName(name): Api?` | 方法名 → 枚举 | 纯函数；骨架 `TODO` |
| `isLockedApi(api, sdkInt): Boolean` | 该 API 在对应 SDK 是否被系统锁死（Android 10+） | 纯函数；骨架 `TODO` |
| `decide(api, sdkInt, mode, uid): IdentifierOutcome` | 输出 `Value` / `Throws(SecurityException, DENIED_MESSAGE_TEMPLATE)` / `PassThrough` | 纯函数；骨架 `TODO` |

## 偏差登记

| 偏差 | 原因 | 类型 | 观测 |
| --- | --- | --- | --- |
| 骨架阶段全部 `TODO()` | 批次 III 未做；先立策略，不改现有 handler 行为 | 待实现 | 实现后 `SystemServiceProxyManagerIdentityTest` 扩充 |
| 目标异常文案 `The uid <uid> does not meet the requirements to access device identifiers` | 对齐真机/Gaia 实测（理念 4 行为真实） | 必要偏差（对齐 AOSP） | `checks.log` 记 `S identity api=... outcome=throw` |

## 约束与坑

- 决策只依赖入参（sdkInt/mode/uid），不读宿主权限（宿主有没有权限不影响「普通 app」语义）。
- 现状 `TelephonyManagerProxyHandler.invokeDispatch` 的 `catch (SecurityException)` 会吞异常返回默认值——接入时必须对 `IdentifierOutcome.Throws` 直接重抛（不能走 catch）。
- `Build.getSerial` 的 `Invalid callingPackage…uid` 是另一类身份校验失败，不在本策略里合流（单独处理）。
