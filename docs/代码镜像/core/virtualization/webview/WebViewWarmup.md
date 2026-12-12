# WebViewWarmup（core/virtualization/webview/WebViewWarmup.kt）

> 2026-12-12 R-3：从 `lifecycle/` 移到 `webview/`（职责是 WebView provider，不属于 guest Application 生命周期）。

## 职责

**负责**：WebView provider **双注册崩溃**的主动修复 + 见证 —— 在 guest 启动早期预热 `WebViewFactory`，把 `LoadedApk` 的 dataDir 与其登记状态对齐，必要时清掉 provider 的进程级 registry 再重建。

**不负责**：WebView 的 MIME/资源问题（`patchFrameworkDataDir` / `patchActivityThreadApplication`）、栈转储与采样（`diag/`）、bind 编排（`GuestApplicationBinder`）。

## 函数

| 签名 | 作用 | 前提 / 副作用 |
| --- | --- | --- |
| `schedule(packageName, filesDir)` | 异步起预热线程（每进程一次） | 由 `GuestApplicationBinder.registerBreadcrumbCallbacks` 链上的 `GuestBindBackgroundTasks.scheduleObservers` 调 |
| `runWarmup(filesDir)`（private） | 预热主流程：探测 provider 状态 → 对齐 dataDir → 必要时清 registry → `getProvider()` | 全程 try/catch，只写 `webviewwarmup-<pid>.log` |
| `probeAndRepairDataDir` / `tryGetDataDir` / `readField` / `setFieldLogged` / `findFieldInHierarchy`（private） | 反射探测与修复 LoadedApk dataDir | 反射失败只记日志 |
| `providerState` / `callGetProvider` / `glueClassLoader` / `registryState` / `clearRegistry`（private） | 读 WebView provider 的进程级 registry 状态并清理 | `clearRegistry` 是**有副作用**的修复动作 |

## 偏差登记

| 偏差 | 为什么 | 类型 | 观测 |
| --- | --- | --- | --- |
| 包 `lifecycle` → `webview` | 原包把"guest Application 生命周期"和"WebView provider 修复"混在一起；移动后包名即职责 | 结构性偏差（等价，只改 package 与 import） | `check-imports` 229 文件通过；`kotlin-lint` 通过 |
| 与 `WebViewWatch` 同包后无需互相 import | 两者都在 `webview/` | 中性偏差 | — |

## 约束与坑

1. **`clearRegistry` 是"最后手段"**：它会抹掉 provider 的进程级 action 登记，只有在确认"双注册"时才调；清早了会让 WebView 初始化失败。
2. **必须在 `WebViewFactory` 首次 `getProvider()` 之前跑完**：预热一旦被 guest 抢先，dataDir 与 registry 都固化了（见 `GuestApplicationBinder` 的"顺序是契约"）。
3. **只写 `webviewwarmup-<pid>.log`**：新增日志文件名必须走 `diag_channels.tsv` 三件套（规则 20）。
