# InstalledAppsRepository（代码镜像）

> 路径：`core/virtualization/src/main/java/com/nextvm/core/virtualization/engine/InstalledAppsRepository.kt`
> 核实基准：容器 `baseline-v150` @ P2-3 / 2026-12-11
> 上游计划：`docs/计划/README.md` §1.0 **P2-3 块 1**

## 职责

**已安装实例的状态持有与查询**：`_apps` 的 StateFlow、按 instanceId/包名/ClassLoader 查、就地更新、增删、整体替换。

**不负责**：

- 安装/卸载流程本身（`installApp` / `uninstallApp` 仍留在门面：它们依赖 20+ 协作者，搬迁风险大于收益）；
- 持久化（`saveVirtualApp` / `loadInstalledApps` 的扫描逻辑仍在门面，只把"发布结果"交给本类）；
- 槽位/租约状态（那是 `SlotStateFacade`）。

## 函数

| 签名 | 作用 | 关键点 |
| --- | --- | --- |
| `apps: StateFlow<List<VirtualApp>>` | UI 订阅入口 | 门面 `installedApps` 直接转发它 |
| `list()` | 当前快照 | 与 `apps.value` 等价 |
| `findApp(instanceId)` | 按实例查 | — |
| `findAppByPackage(packageName)` | 按包名查 | 多实例时返回第一个 |
| `findAppByClassLoader(cl)` | 按 ClassLoader 查 | 用 `===` 比引用（ClassLoader 无合理 equals） |
| `update(instanceId, transform)` | 就地替换 | 找不到返回 false（不抛） |
| `upsert(app)` | 新增或按 instanceId 覆盖 | 安装时用 |
| `remove(instanceId)` | 移除 | 卸载时用；返回是否命中 |
| `replaceAll(list)` | 整体替换 | `loadInstalledApps` 扫码完成后一次性发布 |

## 偏差登记

| 偏差 | 内容 | 判定 | 观测 |
| --- | --- | --- | --- |
| **只搬状态与查询，不搬 install 流程** | `installApp`/`uninstallApp` 仍留门面 | **临时**（若将来拆 `InstallOrchestrator` 再迁） | 门面行数只降 9 行；本类 80 行 |
| **`findAppByClassLoader` 用引用比较** | 原实现也是 `firstOrNull { it.classLoader == classLoader }` 的语义 | 中性 | — |

## 约束与坑

1. **`_apps` 变更必须整体替换列表**（`toMutableList()` 后赋值）：`StateFlow` 靠引用变化通知订阅者，就地 `current[index] = x` 再赋值即可。
2. **`update` 与 `upsert` 的区别**：`update` 只在已存在时生效（避免"更新一个不存在的实例"造出幽灵）；`upsert` 用于安装。
3. **不要在 Repository 里做 `saveVirtualApp`**：持久化失败要能被安装流程感知，留在门面。
4. **`replaceAll` 只在 `loadInstalledApps` 末尾调用一次**：中途逐条 `upsert` 会让 UI 看到半成品列表。
5. **测试基线**：纯 JVM 可测（无 Android 依赖）；真机判据是 `LIST` 输出条数与 UI 列表一致。
