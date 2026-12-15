# GlobalPackageConfigStore.kt

## 职责

- 负责：容器**全局**包配置 —— 宿主全局包名（`hostPackages`，实机采样、可手改）与全局白名单（`globalWhitelist`，允许普通跨容器调用，如 webview）。
- 不负责：每 guest 的白名单/虚拟包可见性（`PackageConfigStore`）、可见性判定（`PackageVisibilityPolicy`）。

## 函数

| 签名 | 作用 | 副作用 / 前提 |
| --- | --- | --- |
| `load(context): GlobalPackageConfig` | 读 `<container files>/packages-global.json`；不存在时自动生成模板 | 模板：`hostPackages` = `HostPackageQuery.installedApplicationPackages()`（原始 IPackageManager 实机采样）、`globalWhitelist` = `com.google.android.webview,com.android.webview`；1s 缓存 + mtime 失效；异常落空配置 |

`data class GlobalPackageConfig(hostPackages: Set<String>, globalWhitelist: Set<String>)`

## 偏差登记

| 偏差 | 原因 | 类型 | 观测 |
| --- | --- | --- | --- |
| `globalWhitelist` 默认只含 webview 两个包 | "允许普通的对容器外的调用（例如 webview）但不得超过 guest 配置" | 必要偏差（默认最小） | 文件内容 |
| `hostPackages` 实机采样而非写死 | 包名列表要真实 | 必要偏差 | 313 个包（2026-12-15 实测） |

## 约束与坑

- 文件位置 `<context.filesDir>/packages-global.json`（容器全局，一份）。
- 文件可被外部修改，≤1 s 生效（path + mtime 检查）。
- 纯 JVM 不可测（依赖 `Context`/`org.json`）。
