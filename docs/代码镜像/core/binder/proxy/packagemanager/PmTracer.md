# PmTracer.kt

## 职责

- 负责：PM 代理调用的只读追踪（PmTrace）—— 进入/离开各一行摘要（方法名、字符串/ComponentName/Intent 参数、flags、结果摘要或异常）；全局上限 `maxRecords`（默认 400）。
- 不负责：决定是否追踪（`PackageManagerProxy` 用 `callerResolver.isGuestProcess()` 判定后调用）、业务逻辑、日志通道选择（sink 可注入，默认 `Timber.tag("PmTrace").i`）。

## 函数

| 签名 | 作用 | 副作用 / 前提 |
| --- | --- | --- |
| `enter(methodName, args)` | 记录调用入口（`>> method str=... flags=0x...`） | 计数 +1；超过 `maxRecords` 后不再记录；sink 异常被吞 |
| `exit(methodName, args, result, error)` | 记录调用出口（`<< method ... -> 摘要` 或 `!Error: msg`） | 同上 |
| `summarizeResult(result): String`（companion, internal） | 结果摘要（null/int/long/bool/str(len)/cmp/PackageInfo(...)/List[n]/Array[n]/ParceledListSlice[n]） | 纯函数 |

构造参数：`sink: (String) -> Unit = { Timber.tag("PmTrace").i(it) }`、`maxRecords: Int = 400`。

## 偏差登记

| 偏差 | 原因 | 类型 | 观测 |
| --- | --- | --- | --- |
| 无行为变化（S4a 等价搬迁，对照 `_ref` 旧 `tracePmCall` / `summarizePmResult`） | 规则 10：搬运不改语义 | 等价 | `PmTracerTest`（6 条）；日志行文逐字一致 |
| 入口/出口由 `phase: Int` 改为两个方法 `enter`/`exit` | 去掉 magic number，便于纯 JVM 测试 | 中性偏差（内部接口） | 同上 |
| 原 `phase` 的 `error: Exception?` → `Throwable?` | 更宽但调用方只传 `Exception`，行文不变 | 中性偏差 | — |

## 约束与坑

- sink 抛异常必须被吞（`try/catch`）—— 追踪不能影响被代理的调用。
- `extractFlags(args, 1)` 在第 2 个起找首个 `Number` 转 int；与原先一致。
- `WV>` 前缀规则：首个 String 参数在 `WV_PACKAGES` 中，或方法名含 `WebView`。
- 纯 JVM 可测：`PmTracerTest` 覆盖入口/出口/`WV>`/错误/上限/sink 抛异常；Android 对象（`PackageInfo` 等）分支仅做类型判断未在单测构造。
