# GuestPermissionPolicy.kt

## 职责

- 负责：guest 运行时权限视图（`checkSelfPermission`/`checkPermission`）的决策逻辑——按宿主真实授权状态与 guest 声明计算 `GuestPermissionView`。
- 不负责：读取宿主权限（调用方传 `hostGranted`）、权限请求 UI、AppOps。

## 函数

| 签名 | 作用 | 副作用 / 前提 |
| --- | --- | --- |
| `resolve(permission, hostGranted, requestedByGuest, mode): GuestPermissionView` | 按 mode（`host` 默认 / `auto-grant`）得出 granted 与 source | 纯函数；骨架 `TODO` |

## 偏差登记

| 偏差 | 原因 | 类型 | 观测 |
| --- | --- | --- | --- |
| 骨架阶段 `TODO()` | 差距 #5 未实现；先立契约 | 待实现 | 实现时补 `GuestPermissionPolicyTest`（四种入参组合） |
| 默认 `MODE_HOST` 与 `VirtualPermissionManager` 现状「全自动授予」相反 | 三方对照：宿主/Gaia `READ_PHONE_STATE/READ_PHONE_NUMBERS` granted，容器 denied；目标改为与宿主一致，且能区分权限状态 | 行为变更（批次后） | `checks.log` 记 `S identity perm=... granted=... src=...` |

## 约束与坑

- 仅对「guest 请求过的权限」有意义；未声明的权限应保持 denied（与真机一致）。
- 接入点是 `VirtualPermissionManager.checkPermission` 与 `PackageManagerProxy.handleCheckPermission`；接入前必须确认现有 `auto-grant` 分支的调用方（不能一次性替换）。
