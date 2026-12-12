# MainThreadStallWatchdog（core/virtualization/diagnostics/MainThreadStallWatchdog.kt）

> 2026-12-12：从 `GuestApplicationBinder` 抽出（原 `startWatchdog()` + 4 个实例字段，约 70 行）。
> 抽出理由：它是**主线程卡顿采样**（诊断），与 bind 编排无耦合，只是通过 `registerBreadcrumbCallbacks(startWatchdog = …)` 挂载。

## 职责

**负责**：主线程卡顿的**自采证** —— 主线程 Looper 上放一个 1s 心跳，另起 daemon 线程每秒比一次；超过 3s 没心跳就把主线程栈写进 breadcrumb，恢复时补一条 `RECOVERED`。

**不负责**：ANR 的判定与上报（那是系统的事）、主线程之外的卡顿、栈转储（`diagnostics/dump/`）。

## 函数

| 签名 | 作用 | 前提 / 副作用 |
| --- | --- | --- |
| `start()` | 启动采样（幂等：每进程一次） | 依赖主线程 Looper 已就绪；任何异常吞掉，绝不影响 bind |
| `topFrames(mainLooper)`（private） | 主线程前 25 帧拼成 `a.b \| c.d …` 一行 | 取不到栈返回 `<no stack>` |

## 偏差登记

| 偏差 | 为什么 | 类型 | 观测 |
| --- | --- | --- | --- |
| 从 binder 的实例字段改为 object 的私有字段 | 原来状态跟着 binder 实例走（门面持有一个 binder，语义上等价）；抽成 object 后"每进程一次"更直观 | 结构性偏差（等价） | 日志仍是 `v130-watchdog started` / `STUCK` / `RECOVERED` |
| 阈值等常量提为具名常量 | 原来散落 `1000L` / `3000L` / `20` / `25` | 中性偏差 | 数值不变 |
| `top` 的拼接抽成 `topFrames()` | 原代码在循环体内联 5 行 | 结构性偏差（等价） | 输出格式未变 |

## 约束与坑

1. **不能用 `Thread.getAllStackTraces()`**：那会 suspend 全部线程（曾让 guest SIGABRT）；这里只读 `mainLooper.thread.stackTrace`。
2. **每进程只启一次**：`started` 是 object 字段；多实例（多 guest）共用同一个 watchdog，这是刻意的 —— 卡顿是进程级现象。
3. **输出上限 20 次**：`MAX_STALLS_PER_PROCESS` 防刷屏；`RECOVERED` 不计入上限。
4. **纯 JVM 不可测**：依赖 `Looper` / `Handler` / `SystemClock`，模块单测不引 Robolectric —— 只能靠真机日志验证（`v130-watchdog STUCK` 出现即生效）。
5. **典型价值**：launch157 的 ANR 在这台设备上拿不到系统栈（DropBox 无新条目、`/data/anr` 不可读），所以只能自己采。
