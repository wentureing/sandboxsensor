# WebViewCallerDetector.kt

## 职责

- 负责：判断当前调用是否来自 **WebView 的 `BuildInfo`**（Chromium 查宿主包名 `com.nextvm.app` 的唯一入口；`BuildInfo.getAll()` 内 `pm.getPackageInfo(packageName, 0)`，packageName 取自 `ContextUtils.getApplicationContext().getPackageName()`）。纯函数。
- 不负责：包可见性策略（`PackageVisibilityPolicy`）、guest 映射（`PackageManagerProxy`）。

## 函数

| 签名 | 作用 | 副作用 / 前提 |
| --- | --- | --- |
| `isWebViewStack(frames: Array<StackTraceElement>): Boolean` | **全栈**查找：任一帧 `className` 以 `org.chromium.base.BuildInfo` 开头 → true | 纯函数；帧数组 `[0]` 为调用点最近帧 |

## 偏差登记

| 偏差 | 原因 | 类型 | 观测 |
| --- | --- | --- | --- |
| 新文件（2026-12-16，用户口径） | 「隐藏 `com.nextvm.app` 导致 WebView `BuildInfo.getAll` `ExceptionInInitializerError`」；用户要求**限制谁知道容器包存在** → 只对 WebView 调用方把容器包名映射为 guest 自己 | 修复（缩窄放行面） | `WebViewCallerDetectorTest`；`Mapping container PackageInfo … (webview caller)` 日志 |
| 去线程名、只认近栈顶 8 帧（2026-12-16 晚，随后被推翻） | 探针（app 代码）在 WebView 回调线程里被线程名判据误判 → `PKGINFO container=pkg:com.sandbox.probe` | —— | 已被下一行取代 |
| **全栈 + 只认 `org.chromium.base.BuildInfo`**（2026-12-16 深夜） | 8 帧限制把 `BuildInfo.getAll` 漏掉（距栈顶 >10 帧）→ `getPackageInfo(com.nextvm.app)` 返回 null → `ExceptionInInitializerError` → **`NoClassDefFoundError: WV.db`**（probe 18:40:03、via 18:40:10 native SIGTRAP 复现）；同时保持「不知道容器包存在」：app 代码（含 WebView 回调线程）栈里没有 `BuildInfo` 帧 → 仍 null | 修复（按实测修正判据） | `WebViewCallerDetectorTest`（`build info deep in stack still counts` / `other chromium frames are not webview`）；via/probe 不再崩、探针 `PKGINFO container=EX` |

## 约束与坑

- 只在「查容器包名」这一少见分支抓栈，开销可忽略。
- **不能限深度**：`BuildInfo.getAll` → `ApplicationPackageManager.getPackageInfo` → 代理 → 反射 invoke，距栈顶可达 10+ 帧。
- **不能按线程名**：Chromium 线程上跑的 app 回调（如 WebView 的 `evaluateJavascript` 回调）会被误判成 WebView。
- **不能按 `org.chromium.` 宽前缀**：WebView 回调链里本来就有 `org.chromium.*` 帧（`ChildProcessLauncherHelperImpl` 等）；只有 `BuildInfo` 才会用宿主包名查 `getPackageInfo`。
- 混淆的 `WV.db`（`BuildInfo` 调用方）不是判据；崩栈中 `BuildInfo.getAll` 类名保留。
