# WebViewWatch（core/virtualization/webview/WebViewWatch.kt）

> 2026-12-12 R-3：从 `lifecycle/` 移到 `webview/`（职责是 WebView 见证，不属于 guest Application 生命周期）。

## 职责

**负责**：WebView provider 双注册崩溃的**只读见证** —— 在 bind 入口起一个 daemon 线程，周期性记录 provider 状态到 `webviewwatch-<pid>.log`，供事后判断"崩溃发生在哪一步之前"。

**不负责**：修复（`WebViewWarmup` 负责）、guest 生命周期事件（`GuestBreadcrumb`）。

## 函数

| 签名 | 作用 | 前提 / 副作用 |
| --- | --- | --- |
| `schedule(packageName, filesDir)` | 起见证线程（每进程一次） | 由 `GuestApplicationBinder.bindApplication` 在 **bind 入口**调用（v47 的修正：v46 放在 bind complete 太晚，漏掉 guest 启动早期那段） |
| `runWatch(filesDir)`（private） | 周期采样并追加写 `webviewwatch-<pid>.log` | 只读；不调 `Thread.getAllStackTraces`（避免 suspend） |

## 偏差登记

| 偏差 | 为什么 | 类型 | 观测 |
| --- | --- | --- | --- |
| 包 `lifecycle` → `webview` | 与 `WebViewWarmup` 同一对象（WebView provider），同包便于一起演进 | 结构性偏差（等价，只改 package 与 import） | `check-imports` 通过 |

## 约束与坑

1. **启动点只能是 bind 入口**：v46 在 bind complete 启动，实测漏掉 fork+1.3s 的早期 WebView touch（`WebViewWarmup.schedule()` 同在 bind 入口）。
2. **不要改成 `Thread.getAllStackTraces`**：它会 suspend 全部线程，与 `diag/dump` 并发时曾让 guest SIGABRT（见 `DiagSuspendGate`）。
