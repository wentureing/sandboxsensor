# WebViewDataDirSuffixPolicy.kt

## 职责

- 负责（骨架，未接线）：给 WebView 提供 guest 形状的 `dataDir`（`/data/user/0/<guest>`），让 `WebViewFactory.getDataDirectorySuffix()` 返回 guest 包名（Gaia 实测；容器 `null`）。
- 不负责：`VirtualContext.getDataDir`（已有合成）、路径重定向表。

## 函数

| 签名 | 作用 | 状态 |
| --- | --- | --- |
| `syntheticDataDir(packageName: String): String?` | 合成 dataDir | **骨架**：返回 null |

## 偏差登记

| 偏差 | 原因 | 类型 |
| --- | --- | --- |
| 骨架未接线（2026-12-17） | D11，先定接口；WebView 非紧急 | 待办 |

## 约束与坑

- 根因：`AppGlobals.getInitialApplication().getDataDir()` 在 guest 里返回容器路径 → 后缀解析 null；需在 WebView 取值处给合成路径（可随路径合成层做）。
- 验收：探针 `W33 WebViewFactory.getDataDirectorySuffix()` 从 `null` 变 `com.sandbox.probe`。
