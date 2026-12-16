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
| 已实现（2026-12-15/16）：`decide` 返回 `Throws(SecurityException, "<方法前缀> The uid <uid> does not meet …")`；`messagePrefix` 按 API 给前缀（`getImeiForSlot: ` / `getMeidForSlot: ` / `getDeviceId: ` / `getSubscriberIdForSubscriber: ` / `getIccSerialNumber: ` / `getSerial: `） | 对齐真机/Gaia 实测文案（Gaia §5.6：带方法名前缀；`getDeviceId` 不是 `getDeviceIdWithFeature` 前缀） | 必要偏差（对齐 AOSP） | `DeviceIdentifierPolicyTest`（前缀断言） |
| 另：`getDeviceIdWithFeature` 映射到 `DEVICE_ID`，`isLockedApi(api, sdkInt)` 用 `api` 查 lockSdk | AOSP `TelephonyManager.getDeviceId()` → `ITelephony.getDeviceIdWithFeature`；`isLockedApi` 的 `api` 原先未用（detekt `UnusedParameter`） | 修复 | detekt 不再报该条 |
| 文案模板末尾加 `.`（`…access device identifiers.`） | 2026-12-16 17:08 宿主 / 17:01 Gaia 实测文案带句号（三方对照 §5.7）；原模板无句号 | 对齐真机（行为修正） | `DeviceIdentifierPolicyTest` 4 处期望值同步更新 |

## 约束与坑

- 决策只依赖入参（sdkInt/mode/uid），不读宿主权限（宿主有没有权限不影响「普通 app」语义）。
- `TelephonyManagerProxyHandler.invokeDispatch` 的 `catch (SecurityException)` 已于 2026-12-16 改为**原样重抛**（此前吞成默认值，已修）；接入时必须对 `IdentifierOutcome.Throws` 直接重抛（不能走 catch）。
- `Build.getSerial` 的 `Invalid callingPackage…uid` 是另一类身份校验失败，不在本策略里合流（单独处理）。
