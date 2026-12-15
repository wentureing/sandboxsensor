# AmTracer.kt

## 职责

- 负责：guest 进程里所有 `IActivityManager` 代理调用的**记录**：每个方法名前 `perMethodMax`（默认 20）次输出 `>> method <args>` / `<< method <args> -> result`（含异常），并维护每方法调用次数（`summary()`）。
- 不负责：拦截/改写行为；不负责 `BootTrace`（`ActivityManagerProxy` 内原有 12 个方法的专项追踪）。

## 函数

| 签名 | 作用 | 副作用 / 前提 |
| --- | --- | --- |
| `enter(methodName, args)` | 计数 +1；未超上限时输出入口行 | 无异常保证（sink 由默认 Timber tag `AmTrace`） |
| `exit(methodName, args, result, error)` | 未超上限时输出出口行（结果摘要或异常） | — |
| `summary(): String` | 每方法调用次数汇总（`method=n …`） | 只读 |
| `argsText(args)` / `resultText(result)`（companion, internal） | 参数/结果摘要 | 纯函数 |

## 偏差登记

| 偏差 | 原因 | 类型 | 观测 |
| --- | --- | --- | --- |
| 新增（2026-12-15） | 原 AMProxy 只 trace 12 个 `TRACE_METHODS`，其余方法（如 `getHistoricalProcessExitReasons`）没有记录；`SecurityException swallowed` 也没有参数 | 必要偏差 | `debug-trace.log` 的 `[AmTrace]` 行 |

## 约束与坑

- 只有 guest 进程调用（`ActivityManagerProxy.invoke` 里以 `VirtualCallerResolver.cachedSlotOrMinusOne() >= 0` 判定）才记录。
- 每个方法只前 20 次进明细，避免热方法（`getRunningAppProcesses` 等）淹没日志；总数在 `summary()`。
- 纯 JVM 可测：`AmTracerTest`（3 条）。
