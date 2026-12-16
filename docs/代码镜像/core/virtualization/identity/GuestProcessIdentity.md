# GuestProcessIdentity.kt

## 职责

- 负责：guest 进程内的设备身份单例（`install(instanceId, identityDir)` → 读 `identity.json` / 兜底派生 → `current()` 只读暴露）。
- 不负责：文件格式（`IdentityFile`）、派生算法（`DeviceIdentityDeriver`）、宿主采样（`CmdReceiver IDENTITY_GEN`）。

## 函数

| 签名 | 作用 | 副作用 / 前提 |
| --- | --- | --- |
| `install(instanceId, identityDir = null)` | 进程入口记录/加载身份 | 骨架：仅 `DebugTrace.event("identity", ...)`；不读文件、不改 `current` |
| `current(): DeviceIdentity?` | 当前进程身份（未安装为 null） | 纯读取 |
| `androidId(): String?` | `current()?.androidId` | 纯读取 |
| `clear()` | 清空（测试/STR） | 置 null |

## 偏差登记

| 偏差 | 原因 | 类型 | 观测 |
| --- | --- | --- | --- |
| 骨架阶段不读文件、不派生 | 零行为变化（批次 I 口径） | 待实现 | `debug-trace.log` 出现 `identity install ... state=stub` |

## 约束与坑

- 调用点：`GuestApplicationBinder.bindApplication` 开头（每 guest 进程一次，含子进程）。
- 不能依赖 `SandboxManager`（gobject 单例无 DI）；`identityDir` 由调用方从 `virtualContext.filesDir.parentFile` 传入。
- 不得写 `GuestBreadcrumb`（会污染 golden C1–C12）。
- 2026-12-16：AOSP `Settings$Secure.sNameValueCache` 反射覆盖已拆到 `SettingsAndroidIdOverride`（`install` 里调 `apply`）。
