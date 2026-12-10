# ProcessRuntime（代码镜像）

> 路径：`core/virtualization/src/main/java/com/nextvm/core/virtualization/process/ProcessRuntime.kt`
> 核实基准：容器 `baseline-v150` @ `822e16a` + M3-1 / 2026-12-10
> 上游计划：`docs/计划/计划-第二阶段-进程与生命周期治理.md` §10.2 / §14.5（引用计数）

## 职责

**一个宿主进程位（`:pN`）的运行时**：编号、进程名、以及**它当前承载哪些实例**。

引用计数的用途（§14.5）：关一个实例 ≠ 停一个进程 —— 只有 `instances` 归零才该 `releaseSlot`。

**不负责**：

- 不持有 pid（进程存活靠 `pidof` / `/proc` 探测，不缓存在这里）；
- 不做槽位分配（`allocateSlot` 在 registry / 未来的 `SlotTable`）；
- 不决定何时杀进程（`stopApp` / `GuestProcessStopper`）。

## 函数

| 签名 | 作用 | 关键点 |
| --- | --- | --- |
| `ProcessRuntime(slot, processName, instances)` | data class 构造 | `processName` 由 registry 按 `:p$slot` 生成 |
| `isEmpty` | 该进程是否已无实例 | **唯一**的释放槽位判据；不要用 `instances.size` 直接判 |

## 偏差登记

| 偏差 | 内容 | 判定 | 观测 |
| --- | --- | --- | --- |
| **未接 `pid` / `isRunning`** | 真实进程是否活着不在本类；旧 `ProcessSlot.pid` 本来就 0 调用（§8.2 实测） | 中性偏差 | `pidof com.<guest>` / `slotStatus(force=true)` |
| **一进程多实例尚未启用** | `instances` 支持多实例，但当前上线路径一个实例一个进程 | 必要偏差（多进程/多实例定"不紧急"） | `instances.size` 恒为 0 或 1 |

## 约束与坑

1. **空 `ProcessRuntime` 不要立刻删**：`detach` 后进程记录保留，供调用方判 `isEmpty` 再释放槽位；提前删会丢掉"这个 slot 曾经属于谁"。
2. **进程名不许带包名**：`processName` 只用于日志/展示；guest 可见面必须是纯包名（`架构-进程名与包名身份模型.md` §二）。
3. **不要在这里做 `releaseSlot`**：本类无副作用，释放动作留给 `stopApp` / `reconcileSlots`，否则测试无法断言顺序。
