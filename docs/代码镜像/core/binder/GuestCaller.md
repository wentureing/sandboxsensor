# GuestCaller.kt

## 职责

- 负责：guest 判定**单一来源**（骨架）：`cachedSlot()`、`currentProcessName()`、`isGuestProcess()`、`currentPackage()`。
- 不负责：pid/instanceId 映射（仍由 `VirtualCallerResolver` 实例提供），调用方接线（下一步）。

## 函数

| 签名 | 作用 | 副作用 / 前提 |
| --- | --- | --- |
| `cachedSlot(): Int` | `VirtualCallerResolver.cachedSlotOrMinusOne()` | 静态 |
| `currentProcessName(): String?` | API 28+ `Application.getProcessName()`，否则反射 `ActivityThread` | runCatching |
| `isGuestProcess(): Boolean` | slot >= 0 或进程名非宿主/宿主子进程 | 纯读 |
| `currentPackage(): String?` | 改名后进程名即 guest 包名 | 纯读 |

## 偏差登记

| 偏差 | 原因 | 类型 | 观测 |
| --- | --- | --- | --- |
| 新类（骨架） | 收拢四套 guest 判定（`BaseServiceProxy` myPid / `VirtualCallerResolver` 实例+静态 / `currentGuestPackage()` / 空 `pidToInstance`） | 设计选择 | 接线后回归 |

## 约束与坑

- 骨架阶段尚无调用者；**不要**把 `isGuestProcess()` 当成「调用者 pid 判定」用（那是跨进程场景，需要 pid→instance 表）。
