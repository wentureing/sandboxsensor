# SlotUsage

> 代码：`core/virtualization/src/main/java/com/nextvm/core/virtualization/process/SlotUsage.kt`
> 来源：2026-11-27 设置页计数从 `SettingsViewModel` 内联 filter 抽出（用户实测：计数与列表页对不上）

## 职责

**只回答一个问题：当前占用了几个 process slot。**

- 负责：给定 `List<SlotStatus>`，算"有进程占着的 slot 数"。
- **不负责**：怎么判定状态（`SlotReconciler`）、怎么展示（`SettingsScreen` / `ProcessSlotsScreen`）。

## 函数

| 签名 | 作用 | 关键前提 |
| --- | --- | --- |
| `countInUse(statuses): Int` | `RUNNING` + `ORPHAN` 的 slot **去重**计数 | 输入只应是 `reconcile().statuses`（已按 slot 排序）；`FREE` 不会出现 |

口径表：

| 状态 | 计入？ | 理由 |
| --- | --- | --- |
| `RUNNING` | ✅ | 有进程占着 |
| `ORPHAN` | ✅ | **有进程占着**（只是容器丢了租约）——用户看到的就是它在跑 |
| `STALE` | ❌ | 进程已不在，槽实际空着（等待回收） |
| `CONFLICT` | ❌（不单独计） | 它总与同 slot 的 `RUNNING`/`ORPHAN` 并存，`distinctBy(slot)` 已去重 |
| `FREE` | ❌ | 不输出 |

## 偏差登记

| 偏差 | 内容 | 类型 | 观测 |
| --- | --- | --- | --- |
| 把 ORPHAN 计入占用 | 旧实现（`apps.count { isRunning }`）只数"安装表里标记运行"的实例 | **必要偏差**（用户实测：列表有 ORPHAN，顶部却是 0/1） | `SlotUsageTest` U1 / U2 |
| 去重按 slot | 同一 slot 可能有 `CONFLICT` + `RUNNING` 两行 | 中性偏差 | U3 |
| 从 ViewModel 抽成纯函数 | 原来在 `SettingsViewModel.loadSettings` 里内联 | 必要偏差（可测性 + 唯一口径） | U1–U5 |

## 约束与坑

- **计数口径只能有这一处**：设置页、列表页标题、以后的悬浮窗都必须调 `SlotUsage.countInUse`，不许再写第二份 filter。
- 不要按 `taskCount` 求和当计数：用户实测"同一 guest 点 5 次 = 1 个孤儿 + 5 个 task"，按 task 加会得到 5，与"几个 slot 被占用"语义冲突。
- `distinctBy(slot)` 保留首次出现的顺序，不影响计数；若将来要显示"哪几个 slot"，用 `statuses.map { it.slot }.distinct()`。
- 纯 Kotlin，不引 Android import（`SlotUsageTest` 在 `:core:virtualization` 的普通 JUnit 环境跑）。
