# SessionReusePolicy

> 代码：`core/virtualization/src/main/java/com/nextvm/core/virtualization/process/SessionReusePolicy.kt`
> 来源：2026-11-27 Step 2 的判定从 `VirtualEngine.launchApp` 内联块抽出（行为等价）

## 职责

**只回答一个问题：这次"打开 guest"，该切前台、该沿用原 stub、还是该开新会话。**

- 负责：`开关 + 租约 + 当前 slot 状态` → `SessionDecision`；切前台失败的降级决策；是否该丢弃租约。
- **不负责**：怎么探测状态（`SlotStatusProbe` + `SlotReconciler`）、怎么切前台（`VirtualEngine.bringTaskToFront`）、
  怎么分配 stub（`StubRegistry`）。

## 函数

| 签名 | 作用 | 关键前提 |
| --- | --- | --- |
| `decide(enabled, lease, status): SessionDecision` | 四路判定：开关关/无租约/无状态/非 RUNNING → `NEW_SESSION`；RUNNING 且有 task → `BRING_TO_FRONT`；RUNNING 无 task → `REUSE_STUB` | 纯函数；`status` 必须是**该实例在该 slot 上**的状态 |
| `failedBringDecision(): SessionDecision` | 切前台失败的降级 = `REUSE_STUB` | 不能降级成 `NEW_SESSION`：那会分配新 stub → 新 affinity → 新 Task（正是本轮要修的现象） |
| `shouldDropLease(decision, status): Boolean` | 只有 `NEW_SESSION` **且**状态不是 `RUNNING` 时才丢租约 | 开关关闭时状态可能是 RUNNING，此时丢租约等于把活会话忘了 |

## 偏差登记

| 偏差 | 内容 | 类型 | 观测 |
| --- | --- | --- | --- |
| 从 engine 内联块抽成 object | 原为 `if (DebugFlags.isOn(...)) { val lease = ...; val st = ... }` 的一串 if/else | **必要偏差**（可测性），语义逐条对应 | `SessionReusePolicyTest` R1–R8 |
| `failedBringDecision` 显式化 | 原来靠"if 失败就落到下面的 reusedStub 赋值"隐式表达 | 中性偏差 | R7 |
| `shouldDropLease` 显式化 | 原来在 else 分支里 `slotLeases.release(instanceId)` | 中性偏差 | R8 |

## 约束与坑

- **`BRING_TO_FRONT` 不是终态**：engine 若 `bringTaskToFront` 返回 false，必须走 `REUSE_STUB`，不能新分配 stub。
- `decide` 不会因为 `status.instanceId` 与 `lease.instanceId` 不一致而返回 NEW：那种情况由 `SlotReconciler` 标
  `CONFLICT`（状态不是 RUNNING）→ 这里自然落到 `NEW_SESSION`。调用方传状态时要按 `slot + instanceId` 过滤。
- 不要在 `decide` 里读 `DebugFlags`/时序/系统 API：它是纯函数，`SessionReusePolicyTest` 因此不需要 Android 环境。
- 与 `SlotUsage` 的分工：本文件管"要不要复用"，`SlotUsage` 管"算几个占用"。
