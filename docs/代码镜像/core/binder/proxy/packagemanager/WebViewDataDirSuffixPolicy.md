# WebViewDataDirSuffixPolicy.kt

## 职责

- 负责（骨架，未接线）：给 guest 进程设置 WebView 的数据目录后缀（`WebView.setDataDirectorySuffix(guestPkg)` 或写 `WebViewFactory.sDataDirectorySuffix`），使 `WebViewFactory.getDataDirectorySuffix()` 返回 guest 包名（对齐 Gaia 的 `com.sandbox.probe`；容器现在 `null`）。
- 不负责：`getDataDir` 合成（**不是**根因，见记录 §十九）。

## 函数

| 签名 | 作用 | 状态 |
| --- | --- | --- |
| `syntheticDataDir(packageName): String?`（旧签名，待改） | 原假设「合成 dataDir」 | **作废**（假设错：AOSP 字段默认 null，不做路径解析） |
| 计划改为 `applyDataDirectorySuffix(packageName: String): Boolean` | 早期（WebView 初始化前）设置 suffix = packageName | 待实现 |

## 约束与坑

- **时机**：必须在 WebView 初始化前（`sProviderInstance != null` 时 `setDataDirectorySuffix` 抛 `IllegalStateException`）；suffix 不能含 `/`。
- 设置后 WebView 数据目录会变成 `app_webview_<suffix>`（旧 `app_webview` 数据不自动迁移）。
- 与「file:// 读取」无关（`file://` 由 app 进程的 `AndroidProtocolHandler` 读，用 app uid 权限；见记录 §十九 19.2）。
