# LaunchIntentSpec（代码镜像）

> 路径：`core/virtualization/src/main/java/com/nextvm/core/virtualization/engine/LaunchIntentSpec.kt`
> 核实基准：容器 `baseline-v150` @ P2-3 块 2-b / 2026-12-11

## 职责

**启动 stub 时写进 Intent 的契约数据**（纯数据类）：5 个 extra 键的唯一来源 + 自检。

**不负责**：构造 `Intent`（在 `LaunchIntentBuilder`）、决定 stub 分配（`LaunchPlanner`）。

## 函数

| 签名 | 作用 | 关键点 |
| --- | --- | --- |
| `extras()` | 5 个键值对 | **唯一来源**；`LaunchIntentBuilder` 只负责填进 Intent |
| `isValid()` | stub / instance / package 均非空 | 空值等于"必然启动失败"，提前判 |

## 偏差登记

| 偏差 | 内容 | 判定 | 观测 |
| --- | --- | --- | --- |
| **`PROCESS_SLOT` 是 Int 而非 String** | guest 侧用 `getIntExtra` | **必要**（键名相同但类型错会静默拿 0 ⇒ 实例算到 slot 0） | `LaunchIntentSpecTest.S4` 固定 |
| **抽出的结构收益为负（+2 行）** | `Intent().apply{}` 9 行 → 参数展开 12 行 | 已知取舍：**换契约测试**（用户 2026-12-11 明确"测试价值一样重要，将来可能整合代码"） | 行数 2 706 → 2 708 |

## 约束与坑

1. **改 `VirtualIntentExtras` 的键时必须同时改 guest 侧读取处**（`VirtualIntentExtras` 在 `core:model`，两边共用常量）。
2. **`extras()` 的返回类型是 `Map<String, Any>`** → `LaunchIntentBuilder` 里按类型分发；新增类型要同步加分支（否则 `error(...)` 抛）。
3. **`isValid()` 不是万能校验**：它不检查 stub 类是否真的存在于 manifest（那是 `StubRegistry` 的事）。
4. **测试基线**：`LaunchIntentSpecTest.S1–S4`（纯 JVM，无 Android 依赖）。
