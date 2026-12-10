# InstanceRuntime（代码镜像）

> 路径：`core/virtualization/src/main/java/com/nextvm/core/virtualization/process/InstanceRuntime.kt`
> 核实基准：容器 `baseline-v150` @ `822e16a` + M3-1 / 2026-12-10
> 上游计划：`docs/计划/计划-第二阶段-进程与生命周期治理.md` §10.2 / §0.8

## 职责

**一个 guest 实例的运行时状态容器**：实例是谁（`instanceId` / `packageName`）、占哪个槽（`slot`）、活到哪一步（`state`）、占了哪些 stub（`stubs`）、首次绑定的系统 task（`taskId`）。

**不负责**：

- 不持有进程（进程级信息在 `ProcessRuntime`）；
- 不做分配/回收决策（决策在 `LaunchPlanner` / `SlotReconciler`，登记在 `InstanceRuntimeRegistry`）；
- 不碰磁盘持久化（`VirtualApp.processSlot` 仍是安装期字段，见「偏差登记」）；
- 不写日志（打点由调用方做，保持本类可纯 JVM 测试）。

## 函数

| 签名 | 作用 | 关键点 |
| --- | --- | --- |
| `InstanceRuntime(instanceId, packageName, slot, state, stubs, taskId)` | data class 构造 | `stubs` 默认 `LinkedHashSet`（按领取顺序，稳定输出） |
| `InstanceState` | `INSTALLED / LAUNCHED / RUNNING / STOPPED` | 状态机由调用方推进；本类不校验迁移合法性 |

## 偏差登记

| 偏差 | 内容 | 判定 | 观测 |
| --- | --- | --- | --- |
| **尚未接线**（M3-1 阶段） | 目前没有任何生产代码引用本类；五份旧状态仍各自为政 | **临时偏差**（M3-2 起影子双写，M3-4 切换） | `grep InstanceRuntime` 在生产代码中只命中 `process/` 包 |
| **`taskId` 只记一个** | 现有多窗口一个实例可占多个 task（`LAUNCH_NEW`），本类只留"首次绑定"的那个 | 临时偏差（M3-4 前不参与判断） | `SlotStatus.tasks` 仍以 `SlotStatusProbe` 为准 |
| `state` 允许任意赋值 | 没做迁移校验（如 `STOPPED → RUNNING` 需重新 attach） | 中性偏差 | 单测只固定"默认 INSTALLED" |

## 约束与坑

1. **`stubs` 是可变的**：`data class` 的 `equals` 会比较 `MutableSet` 内容 —— **不要用整体 `equals` 判断"同一实例"**，要比 `instanceId`。
2. **`slot` 不可变**：实例换槽 = 换一个 `InstanceRuntime`（`detach` + `attach`），不要原地改。
3. **线程安全不在本类**：所有并发保护在 `InstanceRuntimeRegistry`（`@Synchronized`）。
4. **不要在本类里调 `VirtualEngine` / `StubRegistry`**：那会让纯 JVM 测试失效（现在是零 Android 依赖）。
