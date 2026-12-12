# SlotStateService（代码镜像）

> 路径：`core/virtualization/src/main/java/com/nextvm/core/virtualization/engine/SlotStateService.kt`
> 核实基准：容器 `baseline-v150` @ P2-3 / 2026-12-11（`e62bf23`）
> 上游计划：`docs/计划/README.md` §1.0 **P2-3 块 2**

## 职责

槽位状态的**查询与回收**：`slotStatus`（只读快照，250ms TTL）、`adoptOrphans`（收养活孤儿）、`reconcileSlots`（三阶段回收）。

**不负责**：启动/停止（`LaunchOrchestrator`/`StopOrchestrator`）、安装卸载（`InstalledAppsRepository`）、状态写入策略（`SlotStateFacade`）。

## 函数

| 签名 | 作用 | 关键点 |
| --- | --- | --- |
| `slotStatus(force)` | 各 slot 的真实状态 | `force=false` 时 250ms 内复用上次结果；异常退化为空表并记 `E slot` |
| `adoptOrphans()` | 收养「无租约 + 有进程 + 有 task」的实例 | instanceId 回退链 `pm → task.baseIntent`；`stub` 或 `instanceId` 缺失时只打 `orphan-remains` |
| `reconcileSlots()` | 全量惰性回收 | **必须先收养再回收**；三阶段顺序：清 task → 释放租约/内存 → 归还 stub + 释放槽 |

## 偏差登记

| 偏差 | 内容 | 判定 | 观测 |
| --- | --- | --- | --- |
| **类放 `engine/` 而非 `process/`** | 它依赖 `engine.StubRegistry` / `engine.VirtualProcessManager` | **必要**（放 `process/` 会违反 Konsist A1） | `ArchitectureTest` A1 通过 |
| **依赖用回调注入** | `processManagerProvider` / `stubRegistryProvider` / `findApp` / `updateAppState` / `closeWindowsOfSlot` / `onStage` | 必要（避免与门面成环；`lateinit` 未初始化用 `provider()` 返回 null 表达） | 单测可传假实现 |
| **TTL 缓存随类搬走** | `lastSlotStatus` / `lastSlotStatusAtMs` / `SLOT_STATUS_TTL_MS` 从门面搬入 | 必要（缓存属于状态查询职责） | 与门面行为等价 |

## 约束与坑

1. **`reconcileSlots` 的三阶段顺序不能改**（注释已随代码搬入）：清 task 必须最先（`SlotReconciler` 靠租约判 STALE）；释放租约必须在归还 stub 之前，否则 `runningApps.values.any { it == slot }` 守卫永不成立。
2. **`adoptOrphans` 不能处理无 task 的孤儿**：`TaskSnapshot` 按 `topComponent` 解析，`taskStub=-` 时构造不出快照 ⇒ 只能 `orphan-remains`（真边界，见 `记录-20261211-M3-3实测`）。
3. **`onStage` 走门面的 `hookStage`**（双写 `checks.log` + `debug-trace.log`）：因为 `adoptOrphans` 可能在 guest 进程执行。
4. **`closeWindowsOfSlot` 是回调**（实现在门面/StopOrchestrator）：不要在 service 里自己关 task。
5. **测试基线**：本类依赖 Android `Context` 与系统探测，纯 JVM 只能测"缓存/TTL 与 provider 缺省"分支；真机判据是 `TASKS` / `RECONCILE`。
