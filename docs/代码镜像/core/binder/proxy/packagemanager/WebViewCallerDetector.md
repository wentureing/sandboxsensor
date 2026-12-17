# WebViewCallerDetector.kt

## 职责

- 负责：判断当前调用是否来自 **WebView 的 `BuildInfo`**（Chromium 查宿主包名 `com.nextvm.app` 的入口；`BuildInfo.getAll()` 内 `pm.getPackageInfo(packageName, 0)`，packageName 取自 `ContextUtils.getApplicationContext().getPackageName()`）。纯函数。
- 不负责：包可见性策略（`PackageVisibilityPolicy`）、guest 映射（`PackageManagerProxy`）。

## 函数

| 签名 | 作用 | 副作用 / 前提 |
| --- | --- | --- |
| `isWebViewStack(frames: Array<StackTraceElement>): Boolean` | **紧邻帧判据**（2026-12-17）：找到 `android.app.ApplicationPackageManager` 的 `getPackageInfo` 帧 → 往后跳过框架帧（`android.`/`java.`/`javax.`/`dalvik.`/`com.nextvm.`）→ 第一个非框架帧必须以 `org.chromium.base.BuildInfo` 开头 | 纯函数；帧数组 `[0]` 为调用点最近帧 |

## 偏差登记

| 偏差 | 原因 | 类型 | 观测 |
| --- | --- | --- | --- |
| 新文件（2026-12-16，用户口径） | 「隐藏 `com.nextvm.app` 导致 WebView `BuildInfo.getAll` `ExceptionInInitializerError`」；用户要求**限制谁知道容器包存在** → 只对 WebView 调用方把容器包名映射为 guest 自己 | 修复（缩窄放行面） | `WebViewCallerDetectorTest`；`Mapping container PackageInfo … (webview caller)` 日志 |
| 去线程名、只认近栈顶 8 帧（2026-12-16 晚，被推翻） | 探针（app 代码）在 WebView 回调线程里被线程名判据误判 | —— | 见下一行 |
| 全栈 + 只认 `org.chromium.base.BuildInfo`（2026-12-16 深夜） | 8 帧限制漏掉 `BuildInfo.getAll`（距栈顶 >10 帧）→ `getPackageInfo(com.nextvm.app)` null → `NoClassDefFoundError: WV.db`（probe 18:40 / via 18:41） | 修复 | via/probe 恢复 |
| **紧邻帧判据**（2026-12-17，D6 缓解） | 全栈判据被探针（WebView 回调栈里含 `BuildInfo` 帧）误中 → `PKGINFO container=pkg:com.sandbox.probe`（Gaia 是 `EX=NameNotFoundException`）；用户口径「WebView 非紧急 → 先缓解」：只认 `BuildInfo` 紧邻在 `ApplicationPackageManager.getPackageInfo` 之后 | 缓解（精确到调用点） | 单测 4 条；探针 `PKGINFO container` 应回到 `EX`；via/probe WebView 仍不崩 |
| **紧邻帧失败 → 回退到全栈 `BuildInfo`**（2026-12-17，容器 `1c2a86e`） | 实测「严重故障」：via / probe 启动即崩 `ExceptionInInitializerError` ← `BuildInfo.<init>` NPE（`getPackageInfo("com.nextvm.app")` 得 null）——via 的真实调用栈里 `ApplicationPackageManager.getPackageInfo` 之后第一个非框架帧不是 `org.chromium.base.BuildInfo`，紧邻帧判据判 false → 返回 null → 崩；**yespdf 不用 WebView 所以能启动** | 回退（保启动） | via/probe 恢复；探针 `PKGINFO container=pkg:<guest>` 误映射回归（D6 待 ClassLoader 判据解决）；D1/D2/D3/D5 待新 build 验证 |

## 约束与坑

- 只在「查容器包名」这一少见分支抓栈，开销可忽略。
- **不能限深度**（此前的 8 帧教训）：`BuildInfo.getAll` → `ApplicationPackageManager.getPackageInfo` → proxy，帧顺序是「`ApplicationPackageManager` 之后第一个非框架帧 = BuildInfo」，与其深度无关。
- **不能按线程名**（WebView 回调线程里的 app 代码会误判）。
- **不能按 `org.chromium.` 宽前缀**（WebView 回调链里本来就有 `org.chromium.*` 帧）。
- 若 Chromium 换 API（不再经 `ApplicationPackageManager.getPackageInfo`）→ 判据会退回 false → WebView 可能再崩；届时考虑 ClassLoader 判据（`StackWalker`）或 guest 身份 Context。
