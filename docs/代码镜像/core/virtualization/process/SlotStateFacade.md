# SlotStateFacade（代码镜像）

> 路径：`core/virtualization/src/main/java/com/nextvm/core/virtualization/process/SlotStateFacade.kt`
> 核实基准：容器 `baseline-v150` @ P2-1 / 2026-12-11（**已接线**）
> 上游计划：`docs/计划/README.md` §1.0 **P1-1**

## 职责

**实例状态读写的唯一收口**：把"何时 attach/detach、怎么把 registry 与旧租约合并、按 slot 注销"从门面收拢到一处。

**不负责**：

- 不持有 `VirtualEngine` / `installedApps`（包名由调用方以 `packageNameOf` 传入）；
- 不做槽位分配决策（`LaunchPlanner` 的事）；
- 不写日志文件（通过 `onEvent` 回调把事件交给调用方，测试可捕获）；
- **已接线（P2-1）**：`VirtualEngine` 持有本类，状态读写全部经它。

## 函数

| 签名 | 作用 | 关键点 |
| --- | --- | --- |
| `attachState(instanceId, packageName, slot, stub, source)` | 登记实例 | 幂等；**slot 与既有记录不同 ⇒ 先 detach 再重建**（自愈），并打 `state-reattach` |
| `detachState(instanceId, source)` | 注销实例 | 幂等；返回被注销记录（null = 本来没有） |
| `leases(legacy)` | 租约视图 | registry 优先 + 旧租约兜底（按 instanceId 去重） |
| `legacyOnlyCount(legacy)` | 只存在于旧租约的实例数 | 判读"registry 覆盖不全" |
| `records(extraIds, packageNameOf)` | 实例记录 | registry ∪ `extraIds`；查不到包名的丢弃 |
| `detachSlot(slot)` | 注销该 slot 的全部实例 | `closeSlot` 兜底用；返回注销数 |
| `registrySize()` | registry 内实例数 | 打点用 |

## 偏差登记

| 偏差 | 内容 | 判定 | 观测 |
| --- | --- | --- | --- |
| **已接线** | 生产引用点 = `VirtualEngine`（1 处字段 + 若干调用） | 必要（P2-1 目标） | `grep SlotStateFacade` 命中门面 |
| **`leases()` 不合并 stub 集合** | registry 的 `stubs` 可能多个，但 `SlotLease.stubClassName` 只取第一个 | 中性（`SlotReconciler` 只用 instanceId/slot/时间） | 需要多 stub 时另加字段 |
| **`onEvent` 是普通函数而非日志 API** | 由调用方决定写 `checks.log` 还是丢弃 | 必要（保持纯 JVM 可测） | 测试里用 list 捕获 |

## 约束与坑

1. **`attachState` 的自愈顺序**：必须 `detach` → `attach`，不能只改字段（`InstanceRuntime.slot` 不可变）。
2. **`leases()` 的旧租约只做兜底**：若某实例 registry 有记录，旧租约里同 instanceId 的那条**被丢弃**（slot 以 registry 为准）。
3. **`records()` 的 `packageNameOf` 不能返回空串**：空串会被当作有效包名；查不到返回 `null`。
4. **接线时不要绕过 Facade**：Phase 3 要把门面里的 5 个 detach 点全部改为 `detachState(...)`，否则又出现"散落多处"。
5. **测试基线**：`SlotStateFacadeTest` R7–R10 是纯 JVM（无 Android 依赖），改本类必须先跑它。
