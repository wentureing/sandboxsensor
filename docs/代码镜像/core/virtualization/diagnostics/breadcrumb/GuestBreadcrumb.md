# GuestBreadcrumb（core/virtualization/diagnostics/breadcrumb/GuestBreadcrumb.kt）

> 2026-12-12 R-3：从 `lifecycle/` 下沉到 `diag/breadcrumb/`（它是**诊断证据通道**，不是 guest 生命周期的一部分；
> 下沉后 `diag/*` 对 `lifecycle.GuestBreadcrumb` 的反向依赖消失）。上游原有 199 处埋点不变。

## 职责

**负责**：guest 进程的**有序、带时间戳、文件持久化**事件日志 —— 专为"静默失败"设计（无崩溃、无栈、无日志时，靠它回放"最后走到哪一步"）。

**不负责**：主进程事件（会污染 golden 契约的"两次逐行相等"）、结构化自检结果（走 `DiagnosticsHolder.check`）、栈转储（`diag/dump`）。

## 函数

| 签名 | 作用 | 前提 / 副作用 |
| --- | --- | --- |
| `begin(packageName)` | 开一个 session：记 `t0`、清 buffer、解绑文件 | **进程内幂等**：第二次调用只打 `(already active, kept)`，不清 buffer、不摘文件 |
| `attachFile(filesDir)` | 把日志指向 guest `files/`，并 flush buffer | 未 `begin` 直接返回；同时 `DiagOutput.setDir(filesDir)` |
| `log(event)` | 追加一行 `[+Nms] [thread] event` | 文件未 attach 时进 buffer（上限 4000 行）；另镜像到 `checks.log` 的 `crumb` stage（上限 200 条，开关 `debug.nextvm.crumbToDiag`） |
| `filesDir(): File?` | 当前日志所在目录 | 供 v126 之后的诊断定位 |
| `logThrowable(event, t)` | 事件 + **完整栈** | 就是"反吞异常"那条通道 |

## 偏差登记

| 偏差 | 为什么 | 类型 | 观测 |
| --- | --- | --- | --- |
| 包 `lifecycle` → `diag.breadcrumb` | 它是诊断通道；且 `diag/*` 里 9 个文件都要用它，留在 `lifecycle` 会让 `diag → lifecycle` 成为反向依赖 | 结构性偏差（等价，只改 package 与 import） | `check-imports` 229 文件通过；golden 契约 C1–C12 仍按行首前缀断言，不受包名影响 |
| golden 资源里的栈帧仍写 `lifecycle.*` | 那是 2026-11 真机采集的原始证据，改了就变成"伪造采集现场" | 中性偏差 | `breadcrumb-golden/*.log` 无改动（`git diff` 可证） |

## 约束与坑

1. **`begin` 幂等是硬契约**：launch hook 在 LoadedApk 手术前调一次，`bindApplication` 入口又调一次；第二次若清 buffer 会丢掉 hook 阶段的事件。
2. **`attachFile` 之前的事件只进内存 buffer**（≤4000 行）：所以 bind 早期崩溃仍能看到 `bind start`。
3. **不要在容器主进程调 `log`**：它绑当前进程的 `filesDir`，主进程写会破坏 golden 的 C11（同一路径两次启动逐行一致）。
4. **`[+Nms]` 是相对 `begin` 的时间**，`wall=` 那行是对齐 logcat 用的绝对时间（v76）。
5. **新日志文件名必须走 `diag_channels.tsv` 三件套**：`DiagFiles.breadcrumb(pid)` 已登记，别在代码里硬写文件名。
