# DiagSuspendGate（core/virtualization/diagnostics/DiagSuspendGate.kt）

> 2026-12-12 R-3：从 `lifecycle/StateProbe.kt` 内抽成独立文件（原定义在 `object StateProbe` 之前，
> 移动 `StateProbe` 到 `diag/probe/` 后，`diag/dump/GuestMemoryDump` 会变成依赖 `diag/probe` 的同级耦合）。

## 职责

**负责**：诊断线程栈转储的**串行闸**。`Thread.getAllStackTraces()` 会 suspend 全部线程，并发调用曾让 guest SIGABRT，所以 `diag/dump` 与 `diag/probe` 共用同一把锁。

**不负责**：转储本身（`GuestMemoryDump` / `MapsSnapshot` / `StateProbe`）、调度节奏（各自 `schedule`）。

## 函数

| 声明 | 作用 | 前提 |
| --- | --- | --- |
| `object DiagSuspendGate` | 仅暴露 `val lock: Any` | 用 `synchronized(DiagSuspendGate.lock) { ... }` 包住 `getAllStackTraces()` 调用 |

## 偏差登记

| 偏差 | 为什么 | 类型 | 观测 |
| --- | --- | --- | --- |
| 从 `StateProbe.kt` 抽成独立文件，包从 `lifecycle` → `diag` | 两个以上子包要用同一把锁，留在任何一个子包里都会造成 `diag.dump ↔ diag.probe` 同级依赖 | 结构性偏差（等价，代码原样搬） | `check-imports` 通过；`GuestMemoryDump` / `StateProbe` 各加一行 import |

## 约束与坑

1. **只有在真的调 `Thread.getAllStackTraces()` / `getAllStackTraces` 类似 API 时才需要这把锁**：走 root ThreadGroup 枚举的采样**不要**加锁（那本身就规避了 suspend）。
2. **锁是进程级**：容器与 guest 同进程，跨 guest 共用一个闸；串行化最长等待=一次转储耗时（毫秒级到几十毫秒）。
3. **不要拿它做业务同步**：它的唯一用途是"诊断别互相踩"。
