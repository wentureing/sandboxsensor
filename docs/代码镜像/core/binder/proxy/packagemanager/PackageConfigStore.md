# PackageConfigStore.kt

## 职责

- 负责：每个 guest 的 `package-config.json` 生命周期 —— 不存在时生成模板、读取、按 path + mtime 失效的 1s 缓存。
- 不负责：宿主全局包名/全局白名单（`GlobalPackageConfigStore`）、可见性判定（`PackageVisibilityPolicy`）。

## 数据

`data class PackageConfig(visibleHostPackages: Set<String>, hiddenHostPackages: Set<String>, hiddenVirtualPackages: Set<String>)`

- `visibleHostPackages`：guest 级可调用（并可见）的宿主包白名单；
- `hiddenHostPackages`：guest 级隐藏（**压过全局白名单**）；
- `hiddenVirtualPackages`：对其他 guest（容器内部包）的可见性 —— 默认全部可见，列出则隐藏。

模板：三个空数组。旧文件里的 `hostPackages` 字段读取时忽略（已迁到 `GlobalPackageConfigStore`）。
**旧结构文件不迁移**（2026-12-15 口径）：缺 `hiddenHostPackages` / `hiddenVirtualPackages` 的文件被直接重写为新空模板，旧内容（含旧 `visibleHostPackages`）丢弃。

## 函数

| 签名 | 作用 | 副作用 / 前提 |
| --- | --- | --- |
| `load(context, instanceId): PackageConfig` | 读取该 guest 的配置；缺失时生成模板 | 写 `<container filesDir>/virtual/data/<instanceId>/files/package-config.json`；`instanceId` 为空返回空配置；异常回落空配置 |

## 偏差登记

| 偏差 | 原因 | 类型 | 观测 |
| --- | --- | --- | --- |
| `hostPackages` 字段迁到全局文件 | 2026-12-15 四层模型：宿主全局包名容器一份、每 guest 只留差异配置 | 必要偏差（设计变更） | 文件内容 |
| 新增 `hiddenHostPackages` / `hiddenVirtualPackages` | guest 级可见性可调；全局白名单不得超过 guest 配置 | 必要偏差 | W45 / 真机 |

## 约束与坑

- 文件可被外部修改，≤1 s 生效（mtime 变化立即失效；1s 内复用缓存）。
- 纯 JVM 不可测（依赖 `Context.filesDir`、`org.json`）。
