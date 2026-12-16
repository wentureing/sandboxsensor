# SettingsAndroidIdOverride.kt

## 职责

- 负责：guest 进程内 `Settings.Secure.getString(ANDROID_ID)` 覆盖（AOSP `Settings$Secure.sNameValueCache` 适配层）：写 `mValues["android_id"]` + 包 `mProviderHolder.mContentProvider` 动态代理（拦 `call` 的 arg=`android_id` 返回 `Bundle{value}`）。
- 不负责：身份单例（`GuestProcessIdentity`）、派生值（`DeviceIdentityDeriver`）。

## 函数

| 签名 | 作用 | 副作用 / 前提 |
| --- | --- | --- |
| `apply(androidId: String?, resolver: ContentResolver?)` | 安装覆盖（缓存 + provider 代理）；失败记 `DebugTrace` | 反射 AOSP 内部字段 |

## 偏差登记

| 偏差 | 原因 | 类型 | 观测 |
| --- | --- | --- | --- |
| 从 `GuestProcessIdentity` 搬出（2026-12-16，等价） | 职责拆分（AOSP 反射适配层独立） | 等价搬迁 | `[Dbg/identity] android_id override installed` / `android_id provider proxy installed` |

## 约束与坑

- AOSP 依据：`Settings.java` `NameValueCache.getStringForUser` —— 仅 `mGenerationTrackers[name] != null` 时走 `mValues`，否则必查 provider 并覆盖缓存；因此必须同时装 provider 代理。
- 只在 guest 进程内生效（fork COW，不影响宿主）；`resolver` 为 null 且 `mContentProvider` 也为空时只装缓存（记 `provider proxy skipped`）。
