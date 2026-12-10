# SlotReconciler

> 代码：`core/virtualization/src/main/java/com/nextvm/core/virtualization/process/SlotReconciler.kt`
> 来源：2026-11-27 process slot 会话复用（Step 0a，纯新增）
> **核实基准**：容器 `baseline-v150` @ `2e05104` / 2026-12-10（三维归属改动后复核）

## 职责

**只回答一个问题：给定租约、系统进程、系统任务、实例记录，每个 slot 现在是什么状态、该清理谁。**

- 负责：stub 类名 / 进程名 → slot 的解析；各态判定（`RUNNING / STALE / ORPHAN / CONFLICT`，`FREE` 不输出）；产出清理计划。
- **不负责**：取系统数据（`SlotStatusProbe`）、执行清理（`VirtualEngine`）、UI 渲染（`ProcessSlotsScreen`）。

## 函数

| 签名 | 作用 | 关键前提 |
| --- | --- | --- |
| `parseSlotFromStubClass(className: String?): Int?` | `com.nextvm.app.stub.P3$Standard01` → `3`；非 stub → null | 前缀取自 `VirtualConstants.STUB_PREFIX`；`P` 后必须紧跟数字且下一个字符是 `$` |
| `parseSlotFromProcessName(hostPackage: String, processName: String?): Int?` | `com.nextvm.app:p3` → `3`；主进程 / 别的包 → null | 主进程名是 `com.nextvm.app`（无 `:p`），必须返回 null |
| `reconcile(leases, procs, tasks, records, maxSlots): ReconcilePlan` | 各态判定 + 清理计划 | **纯函数**：不读系统、不写状态、幂等（同一输入两次结果相等） |

判定规则（顺序即优先级）：

| 条件 | 状态 | `note` | 动作 |
| --- | --- | --- | --- |
| 无租约 + 无进程 | `FREE` | — | 不输出 |
| 无租约 + 有进程 | `ORPHAN` | `orphan: process without lease` | 只进 `orphans`，**不清理** |
| 有租约 + 无进程 | `STALE` | `stale: no process` | 进 `releaseLeases` / `releaseStubsForSlots` / `markNotRunning` |
| 同 slot 多租约 | 最近的判 `RUNNING`，其余 `CONFLICT` | `conflict: preempted by <inst>` | 只报告 |
| 有租约 + 有进程 + **无任务** | `RUNNING` | `no-task` | 无（下次用原 stub 重开 Activity） |
| 有租约 + 有进程 + **任务 `instanceId` 与租约不同** | **`RUNNING`** | **`shared: task built by <A>, top is <B>`** | 无（**三维归属**：跨 guest 跳转的正常形态） |
| 有租约 + 有进程 + 任务归属一致 | `RUNNING` | `""` | 无 |

### 2026-12-10 行为变更：`任务归属不符` 不再是 `CONFLICT`

**AOSP 依据**（`ActivityStarter.computeTargetTask`，android15-release）：

```java
if (resultTo == null && NEW_TASK) return null;                     // ① 新建
else if (mSourceRecord != null) return mSourceRecord.getTask();    // ② 进源 task ← 跨 guest 必走这条
else { rootTask = getOrCreateRootTask(...); if (top != null) 复用 }  // ③
```

**⇒ 从 A 的 Activity 发起、目标是另一个 guest 时，目标 Activity 必然落进 A 的 task**
⇒ task 的 `baseIntent` 是 A、栈顶（进程）是 B —— **这是 AOSP 的正常形态，不是异常**。
**⇒ `CONFLICT` 只保留给"同一 slot 多租约"这种真异常。**

`ActivityRecord.handleAppDied()` 的注释也印证：*"The process may be gone, but the activity lives on!"* ——
AOSP 从不问"task 属于谁"，`TaskRecord.affinity` / `ActivityRecord.packageName` / `ActivityRecord.app` 各管一段。

**测试**：`S8` 已从"判 `CONFLICT`"改写为"判 `RUNNING` 并标注 `shared`"（按规则 18.1 写明语义变更理由）。

## 偏差登记

| 偏差 | 内容 | 类型 | 观测 |
| --- | --- | --- | --- |
| `numActivities <= 0` 的任务被忽略 | 系统可能在最后一个 Activity finish 后留一个空 task（ROM 差异） | 必要偏差（避免把空 task 当成"有界面"） | `S3` / `S13` |
| 同 slot 多租约"最近者为准" | 原实现根本没有租约概念；`L2` 现场需要可诊断而不是静默 | 必要偏差（可观测性） | `S5` |
| `ORPHAN` 不清理 | 用户可能正在用那个进程（变更文档 §3.4.1） | 必要偏差（安全优先） | `S4` 断言"不进任何清理清单" |
| **任务归属不符判 `RUNNING` 而非 `CONFLICT`** | 跨 guest 跳转时 task 归 A、进程归 B 是 AOSP 正常形态（见上节 AOSP 依据） | **必要偏差**（若判 `CONFLICT`，跨 guest 场景会常态报警） | `S8`（已按新语义改写）+ golden 契约 `task.shared-note` |

## 约束与坑

- **`reconcile` 必须是纯函数**：任何 `System.currentTimeMillis()` / `ActivityManager` 调用都不许进来，否则 S10（幂等）失效，也无法在没有设备的 CI 里跑。
- `markNotRunning` 里给的是 `instanceId`，不是 slot：同一实例多 slot（不该发生）时也不会重复。
- `CONFLICT` 的 `pid` 取该 slot 的进程 pid（可能属于另一个实例）——UI 上必须配合 `note` 解释，不要把 pid 当成"这条记录的进程"。
- `maxSlots` 之外的租约/进程**一律忽略**（`S9`）：`MAX_PROCESS_SLOTS = 10` 与 manifest 的 `P0–P9` 必须一致，改常量要同时改 manifest。
- 解析函数刻意不用正则（避免 Kotlin 字符串里 `$` 的转义歧义），改用 `startsWith` + 数字前缀 + 分隔符判断；改动时保持"非 stub 一律 null"的严格性。
- **`note` 现在有三种取值**（`""` / `no-task` / `shared: ...`），UI 与探针**不要只判 `CONFLICT`**：跨 guest 跳转的常态是 `RUNNING + shared`，把它当异常会让 `TASKS` 常年报警。
- **`taskOwner` 取自 `task.instanceId`**（即 `baseIntent` 里的 `INSTANCE_ID`），不是"当前栈顶属于谁"。栈顶归属由 `SlotStatusProbe` 按 `topComponent → slot` 单独算（三维归属）。
