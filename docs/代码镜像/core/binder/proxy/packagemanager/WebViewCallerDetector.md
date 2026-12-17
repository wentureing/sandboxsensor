# WebViewCallerDetector.kt

## 职责

- 负责：判断当前调用是否来自 WebView（Chromium），供 `PackageManagerProxy` 的「容器包名（`com.nextvm.app`）查询只对 WebView 放行」用。
- 不负责：包可见性策略、guest 映射。

## 函数

| 签名 | 作用 | 说明 |
| --- | --- | --- |
| `isWebViewCaller(): Boolean` | **ClassLoader 判据（2026-12-17，默认开）**：取栈中**最内层非框架帧**，其类由 WebView 的 ClassLoader（`WebViewFactory.getWebViewClassLoader()` 或已加载 `BuildInfo` 的 CL）实际加载（`Class.forName(name,false,webViewCl).classLoader === webViewCl`）→ true | 开关 `debug.nextvm.webviewCl`（`DebugFlags.WEBVIEW_CL`，默认 true）；CL 不可得 / 开关 0 / release 构建 → 回退 `isWebViewStack` |
| `isWebViewStack(frames)` | 全栈 `org.chromium.base.BuildInfo`（S1 兜底） | 纯函数，保留原单测 |

**运行时开关**（`adb shell setprop`）：
- `debug.nextvm.webviewCl`（默认 1）：0 → 回退全栈 BuildInfo 判据（S1）；
- `debug.nextvm.hideHostPkg`（默认 1）：0 → **S5 回退**：不隐藏 host 包（容器包查询直接 `invokeOriginal`，WebView 用真实 host PackageInfo，不崩）。

## 偏差登记

| 偏差 | 原因 | 类型 | 观测 |
| --- | --- | --- | --- |
| 全栈 BuildInfo（2026-12-16 深夜，S1） | 8 帧/紧邻帧都漏掉 BuildInfo → `NoClassDefFoundError: WV.db` | 修复 | via/probe 恢复；但探针（WebView 回调栈含 BuildInfo 帧）误映射 `PKGINFO container=pkg:…` |
| 紧邻帧（2026-12-17，已回退） | 只认 `ApplicationPackageManager.getPackageInfo` 之后第一个非框架帧 = BuildInfo | —— | via 真实栈不匹配 → `BuildInfo.<init>` `getPackageInfo` null → 崩；yespdf 不用 WebView 故正常 |
| **ClassLoader 判据（2026-12-17，默认开）** | 紧邻帧失败 → 改用 CL 身份：最内层非框架帧的类属 WebView CL 才放行 | 修复（按 CL 身份） | 期望：via/probe 不崩（BuildInfo 帧 CL=WebView CL）；探针 `PKGINFO container` 回到 `EX`（探针最内非框架帧是 `com.sandbox.probe.*`，不是 WebView CL） |

## 约束与坑

- 只判「最内层非框架帧」（调用直接者）→ 避免全栈误判（WebView 回调栈里更深处有 BuildInfo 帧不会算）。
- `Class.forName(name, false, webViewCl)`：WebView CL 的父是 boot（框架类互相可见，app 类不可见，官方 how-does-loading-work 说明）→ guest 类解析失败 → false。
- 框架前缀跳过：`android.`/`androidx.`/`java.`/`javax.`/`dalvik.`/`kotlin.`/`com.nextvm.`（我们的代理帧）。
- 若某路径失败 → 全栈 BuildInfo 兜底（可通过 `webviewCl=0` 强制走 S1；`hideHostPkg=0` 强制走 S5）。
