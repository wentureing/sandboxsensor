# InstanceRuntimeRegistry（代码镜像）

> 路径：`core/virtualization/src/main/java/com/nextvm/core/virtualization/process/InstanceRuntimeRegistry.kt`
> 核实基准：容器 `baseline-v150` @ `822e16a` + M3-1 / 2026-12-10
> 上游计划：`docs/计划/计划-第二阶段-进程与生命周期治理.md` §10.2 / §13.2 象限四（M3）/ §0.8

## 职责

**实例与进程运行时的唯一入口**：两张索引（`instanceId → InstanceRuntime`、`slot → ProcessRuntime`）+ **原子领取 stub**（选与标记同一把锁）。

**不负责**：

- 不选槽（`LaunchPlanner` / `LaunchDecision` 决定 slot，之后 `attach`）；
- 不判 STALE/ORPHAN（`SlotReconciler` 的判据，用来喂 `detach`）；
- 不碰 `SlotLeaseRegistry` / `StubRegistry` / `runningApps`（M3-1 是纯新增，M3-2 才影子双写）；
- 不写日志。

## 函数

| 签名 | 作用 | 关键点 |
| --- | --- | --- |
| `InstanceRuntimeRegistry(maxSlots)` | 构造 | `maxSlots <= 0` 直接 `require` 失败（早暴露配置错误） |
| `attach(instanceId, packageName, slot)` | 登记实例 + 加入该 slot 的 `ProcessRuntime.instances` | **同实例幂等**：已存在则原样返回，不覆盖 slot / stubs |
| `detach(instanceId)` | 注销实例并从进程集合移除 | **进程记录保留**（`isEmpty` 留给调用方判） |
| `byInstance(instanceId)` / `processOf(slot)` | 两个方向的查询 | 返回内部对象（可变）；调用方不要缓存 |
| `claimStub(instanceId, candidates)` | 从候选里取第一个未被任何实例占用的 stub 并登记 | 选+标记同一锁内 ⇒ 竞态收敛点（`§17.10` D-6）；`null` = 池空或实例未登记 |
| `releaseStub(instanceId, stubClassName)` | 归还单个 stub | 不碰实例本身 |
| `stubsOfInstance(instanceId)` | 该实例占用的 stub（领取顺序） | 供按实例归还 / 诊断 |
| `snapshot()` / `occupiedSlots()` | 全量快照 / 有实例的槽（升序） | 输出顺序稳定，可直接进日志 |
| `clear()` | 清空两索引 | **不触发任何归还**（容器侧状态全丢时用） |

## 偏差登记

| 偏差 | 内容 | 判定 | 观测 |
| --- | --- | --- | --- |
| **stub 归属单一** | `claimStub` 保证一个 stub 类同时只属于一个实例；旧 `StubRegistry` 允许 `markInUse` 重复标记（幂等但无归属） | 必要偏差（这正是收敛目的） | 单测 R3/R5 |
| **不校验 slot 范围** | `attach` 允许 `slot` 超出 `0 until maxSlots`（`maxSlots` 只做常量校验） | 临时偏差（M3-4 接入后再加校验，避免现在误伤旧数据） | `occupiedSlots()` 会暴露异常值 |
| **不产生诊断打点** | M3-1 零接线；打点在 M3-2 由 `VirtualEngine` 加 | 临时偏差 | `grep InstanceRuntimeRegistry` 生产调用点为 0 |

## 约束与坑

1. **所有方法 `@Synchronized`**：同线程可重入；**不要跨线程持锁做 I/O**（会阻塞 Binder 热路径）。
2. **`claimStub` 依赖"全局视图"**：它扫所有实例的 `stubs` 判断占用。实例数上到几十时仍是 O(n)，但这在 `candidatesFor` 之后（5 个候选），可接受；**不要在这里读 `StubRegistry`**（会引入第二个真相）。
3. **`detach` 不释放槽位**：调用方必须自己判 `processOf(slot)?.isEmpty` 再 `releaseSlot`，否则槽位永久泄漏（P0-1 就是漏了这一步）。
4. **`attach` 的幂等边界**：同 `instanceId` 换 slot **不会**生效 —— 需要先 `detach`。这是刻意的：静默换槽会让旧 `ProcessRuntime.instances` 残留脏数据。
5. **测试基线**：`InstanceRuntimeRegistryTest` 的 R1–R6 是纯 JVM（无 Android 依赖），改动本类必须先跑它。
