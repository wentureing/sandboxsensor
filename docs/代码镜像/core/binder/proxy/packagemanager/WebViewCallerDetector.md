# WebViewCallerDetector.kt

## 职责

- 负责：判断当前调用是否来自 **WebView（Chromium）**——供 `PackageManagerProxy` 的「容器包名（`com.nextvm.app`）查询只对 WebView 放行」用。纯函数。
- 不负责：包可见性策略（`PackageVisibilityPolicy`）、guest 映射（`PackageManagerProxy`）。

## 函数

| 签名 | 作用 | 副作用 / 前提 |
| --- | --- | --- |
| `isWebViewStack(frames: Array<StackTraceElement>): Boolean` | **只取近栈顶 `MAX_DEPTH=8` 帧**：`className` 以 `org.chromium.` / `com.android.webview.` / `com.android.org.chromium.` / `com.google.android.webview.` 开头 → true | 纯函数；帧数组 `[0]` 为调用点最近帧 |

## 偏差登记

| 偏差 | 原因 | 类型 | 观测 |
| --- | --- | --- | --- |
| 新文件（2026-12-16，用户口径） | 「隐藏 `com.nextvm.app` 导致 WebView `BuildInfo.getAll` `ExceptionInInitializerError`」；用户要求**限制谁知道容器包存在**，而不是 `getPackageInfo` 一律成功 → 只对 WebView 调用方把容器包名映射为 guest 自己 | 修复（缩窄放行面） | `WebViewCallerDetectorTest`；容器 trace 的 `Mapping container PackageInfo … (webview caller)` 日志 |
| 去掉线程名判据、只认近栈顶 8 帧（2026-12-16 晚） | 实测：探针（普通 app 代码）在 WebView 回调线程里执行时被 `isWebViewThread` 判为 WebView → `getPackageInfo("com.nextvm.app")` 被映射成 guest（`PKGINFO container=pkg:com.sandbox.probe`），等于「谁在 WebView 线程里都能知道映射」；改为只看近栈顶 8 帧的 Chromium 帧（`BuildInfo.getAll` 离栈顶 ≤8 帧） | 收紧（按实测修正） | 探针 `PKGINFO container` 应回到 `EX`/`null`；`WebViewCallerDetectorTest` 的 `only top frames count` |

## 约束与坑

- **只在「查容器包名」这一少见分支上抓栈**（`Thread.currentThread().stackTrace`），不在每次 `getPackageInfo` 抓栈 → 开销可忽略。
- 栈/线程名是**启发式**：混淆的 WebView 栈里仍有 `org.chromium.` 帧（如 `ChildProcessLauncherHelperImpl`）或线程名 `Chrome_*`；若某条 WebView 调用路径两样都不满足 → 会退回隐藏（`null`）→ WebView 可能再崩（需观察）。
- 放行结果仍是 **guest 自己的 PackageInfo/ApplicationInfo**（不暴露容器信息）。
