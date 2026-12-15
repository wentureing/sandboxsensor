# PackageConfigStore.kt

## 职责

- 负责：每个 guest 的 `package-config.json` 生命周期 —— 不存在时生成模板（`visibleHostPackages: []` + `hostPackages` 快照）、读取、按 path + mtime 失效的 1s 缓存。
- 不负责：可见性判定（`PackageVisibilityPolicy`）、宿主包查询本身（`HostPackageQuery`）。

## 函数

| 签名 | 作用 | 副作用 / 前提 |
| --- | --- | --- |
| `load(context: Context, instanceId: String?): PackageConfig` | 读取该 guest 的配置；缺失时生成模板 | 写 `<container filesDir>/virtual/data/<instanceId>/files/package-config.json`（目录自动 mkdirs）；`instanceId` 为空返回空配置；任何异常回落空配置 |

数据类：`PackageConfig(visibleHostPackages: Set<String>, hostPackages: List<String>)`。

## 偏差登记

| 偏差 | 原因 | 类型 | 观测 |
| --- | --- | --- | --- |
| `hostPackages` 用 `HostPackageQuery`（原始 IPackageManager）而不是 `AppGlobals` | hidden API 不可编译；guest 进程 `mInitialApplication` 已替换 | 必要偏差 | 文件内容 |
| 静态单缓存（只缓存「最后一个读取的 guest」） | 主进程代理遍历多 guest 时会有抖动，仅多一次读文件 | 待优化偏差 | 高频 PM 查询时读文件次数 |

## 约束与坑

- 文件可被容器外修改（`adb`/`run-as`），改后 ≤1s 生效（mtime 变化立即失效）。
- 纯 JVM 不可测：依赖 `Context.filesDir`、`org.json`；没有 `*Test.kt`，验证走真机探针（W45）。
- 只在 `load` 读取；`visibleHostPackages` 之外字段（`hostPackages`）只是快照，不参与判定。
