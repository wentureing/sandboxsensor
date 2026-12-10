# 变更计划：M3 —— `InstanceRuntime` 收敛五份状态

> 日期：2026-12-10 ／ 状态：**计划已就绪，等确认后按步实施**
> 上游：`docs/计划/计划-第二阶段-进程与生命周期治理.md` §10.2（包边界）/ §13.2 象限四 / §0.8（执行对照）
> 依据规则：AGENTS.md「大量精确修改前必须落盘修改计划」；`规则 13`（一批最多两个职责）+ `规则 9`（三件套）

---

## 一、目标

一句话：**把"哪个实例占哪个 slot / 哪些 stub / 哪些 task / 活不活"从五份互相推断的状态，收敛成 `InstanceRuntime` + `ProcessRuntime` 两个对象，外部只拿句柄。**

现状（五份真相，2026-12-10 实测）：

| # | 状态 | 位置 | 谁写 | 谁读 |
| --- | --- | --- | --- | --- |
| 1 | `VirtualApp.processSlot` | **磁盘**（`installed.apps` JSON） | 安装时写，运行时**不改** | `launchApp` 构造 `LaunchInput` |
| 2 | `VirtualProcessManager.slots[]` | 内存，10 个预建对象 | `allocateSlot` / `releaseSlot` | `getSlotForInstance`（少数） |
| 3 | `SlotLeaseRegistry`（3 张索引） | 内存 | `acquire` / `release` / `releaseStub` | `slotStatus` / `adoptOrphans` / `bringToFront` |
| 4 | `StubRegistry.inUseStubs` | 内存 `Set` | `markInUse` / `releaseStub` | `candidatesFor` |
| 5 | `runningApps: Map<instanceId, slot>` | 内存 | `launchApp` / `stopApp` | `slotStatus` / 计数 |

**它们之间没有任何一致性校验**，`orphan`/`conflict`/`slot-mismatch` 都是这份分裂的症状。

**目标形态**（§10.2）：

```
core/virtualization/process/
  InstanceRuntime.kt          ← 新增：一个实例的运行时（唯一真相）
  ProcessRuntime.kt           ← 新增：一个 slot 的运行时 + 承载的实例集合（引用计数）
  InstanceRuntimeRegistry.kt  ← 新增：两个索引 + 原子 claimStub
  SlotLeaseRegistry.kt        ← 保留为内部实现，不再对外
  SlotReconciler.kt           ← 判据改为读 registry
  LaunchPlanner.kt            ← 不动（纯函数）
```

---

## 二、影响范围（分 5 步，**每步独立可提交、可回退**）

| 步 | 内容 | 文件 | 行数量级 | 行为变化 |
| --- | --- | --- | --- | --- |
| **M3-1** | 新增三个类 + 单测 + 镜像文档（**零接线**） | `process/{InstanceRuntime,ProcessRuntime,InstanceRuntimeRegistry}.kt` + `src/test/.../*Test.kt` + `docs/代码镜像/.../*.md` | ~350 | **无** |
| **M3-2** | 影子双写：旧状态照写，同时写 registry；**读还是旧状态** | `VirtualEngine.kt`（5 处调用点）+ registry 快照打点 | ~80 | **无** |
| **M3-3** | 读切换：`slotStatus` / `TASKS` / `adoptOrphans` 改读 registry | `VirtualEngine.kt` + `SlotReconciler.kt` | ~120 | 输出应逐字不变 |
| **M3-4** | 写切换：`launchApp`/`stopApp`/`closeSlot`/`uninstallApp` 只写 registry；`VirtualApp.processSlot` 退化为"安装期提示值" | `VirtualEngine.kt` | ~150 | **有**（见 §四） |
| **M3-5** | `claimStub` 原子领取（`candidatesFor` + `markInUse` 合一，解决 `§17.10` D-6 竞态） | `InstanceRuntimeRegistry.kt` + `StubRegistry` 调用点 | ~60 | 竞态窗口消失 |

---

## 三、M3-1 的 diff 预览（骨架，真实可编译）

### 3.1 `process/InstanceRuntime.kt`

```kotlin
package com.nextvm.core.virtualization.process

/**
 * 一个 guest 实例的运行时状态（唯一真相）。
 *
 * 镜像文档：`docs/代码镜像/core/virtualization/process/InstanceRuntime.md`
 */
data class InstanceRuntime(
    val instanceId: String,
    val packageName: String,
    val slot: Int,
    var state: InstanceState = InstanceState.INSTALLED,
    val stubs: MutableSet<String> = LinkedHashSet(),
    var taskId: Int = 0,
)

/** 实例状态机：INSTALLED → LAUNCHED → RUNNING → STOPPED。 */
enum class InstanceState { INSTALLED, LAUNCHED, RUNNING, STOPPED }
```

### 3.2 `process/ProcessRuntime.kt`

```kotlin
package com.nextvm.core.virtualization.process

/**
 * 一个宿主进程位（`:pN`）的运行时：承载哪些实例（引用计数）。
 *
 * 镜像文档：`docs/代码镜像/core/virtualization/process/ProcessRuntime.md`
 */
data class ProcessRuntime(
    val slot: Int,
    val processName: String,
    val instances: MutableSet<String> = LinkedHashSet(),
) {
    val isEmpty: Boolean get() = instances.isEmpty()
}
```

### 3.3 `process/InstanceRuntimeRegistry.kt`

```kotlin
package com.nextvm.core.virtualization.process

/**
 * 实例/进程运行时的唯一入口：两索引 + 原子领取 stub。
 *
 * 镜像文档：`docs/代码镜像/core/virtualization/process/InstanceRuntimeRegistry.md`
 */
class InstanceRuntimeRegistry(private val maxSlots: Int) {
    private val byInstance = LinkedHashMap<String, InstanceRuntime>()
    private val processes = LinkedHashMap<Int, ProcessRuntime>()

    @Synchronized
    fun attach(instanceId: String, packageName: String, slot: Int): InstanceRuntime

    @Synchronized
    fun detach(instanceId: String): InstanceRuntime?          // 同时从 ProcessRuntime.instances 移除

    @Synchronized
    fun byInstance(instanceId: String): InstanceRuntime?

    @Synchronized
    fun processOf(slot: Int): ProcessRuntime?

    /** 原子领取：选一个空闲 stub 并标记，返回 null = 池子空。 */
    @Synchronized
    fun claimStub(instanceId: String, candidates: List<String>): String?

    @Synchronized
    fun releaseStub(instanceId: String, stubClassName: String)

    @Synchronized
    fun snapshot(): List<InstanceRuntime>
}
```

### 3.4 单测（`InstanceRuntimeRegistryTest.kt`，纯 JVM）

| 用例 | 固定什么行为 |
| --- | --- |
| R1 | `attach` 同实例幂等，不重复占 slot |
| R2 | `detach` 后 `processOf(slot).instances` 不含该实例；空进程仍存在（供后续释放） |
| R3 | `claimStub` 连续两次拿到不同 stub；池空返回 null |
| R4 | `releaseStub` 后该 stub 可被再次领取 |
| R5 | 并发 `claimStub`（2 线程 × 10 次）不出现同一 stub 被两人拿到 |

---

## 四、风险

| 风险 | 说明 | 缓解 |
| --- | --- | --- |
| **`breadcrumb` golden C4/C5/C10 过期** | M3-3/M3-4 改 `slotStatus` 与启动/停止主流程，`bind start` / `bind complete` / `cb onActivityResumed` 的**顺序**可能变 | 每步后重采 golden；C1–C12 八样本必须全绿；顺序变化就回退 |
| **`LAUNCH` 语义变化** | 现在 `LaunchInput.slot = app.processSlot`（磁盘旧值），M3-4 改为 registry 的 slot ⇒ 重启后可能选到不同 slot | 保留"磁盘值优先、registry 校验"的过渡（M3-4 里 `slot-mismatch` 打点转成 `slot-adopted`） |
| **`VirtualApp.processSlot` 删除牵连持久化** | JSON 里有该字段，删了旧安装数据读回会丢 | **M3-4 不删字段**，只标记 `@Deprecated` + 不参与运行时判断；删除留到 M3-6（另立） |
| **多进程/多实例** | `ProcessRuntime.instances` 天然支持多实例，但现在不走那条路 | 只留结构，不接线（§12 不紧急） |
| **一步做完的风险** | 5 份状态同时切，出错难定位 | **强制分 5 步**，每步一次 `module-test` + 真机 |

---

## 五、回退

| 步 | 回退 |
| --- | --- |
| 每步 | 独立 commit；`git -C _ref/ShitJumpingVM revert <sha>` |
| M3-1 | 纯新增，`git rm` 三个文件即可（无人引用） |
| M3-4 | 恢复 `launchApp`/`stopApp` 里对旧状态的两行写 |
| 全局 | 分支 `feature/m3-instance-runtime` 上做，`main` 不动；全绿后 squash 合入 |

---

## 六、验证（每步都跑）

| 层 | 命令 | 判据 |
| --- | --- | --- |
| T0 | `node tools/lint/kotlin-lint.mjs <目录>` / `check-imports.mjs _ref/ShitJumpingVM/core _ref/ShitJumpingVM/app _ref/ShitJumpingVM/feature` | 退出码 0 |
| T1 | 纯新增批：`check-refactor-equivalence.mjs`（搬移的函数）；M3-2/3 批：新旧状态快照比对 | 等价 ✓ 或偏差已登记 |
| T2 | `module-test`（`:core:virtualization`）一次 | 绿 + `tests>0` |
| T3 | 镜像文档四节（三个新文件各一份） | 同提交 |
| T4 | 真机：`P0-1`/`P0-2` 重验 + `X1`/`X2` + `TASKS` 逐字对照 | 通过 |
| T5 | golden：重采后 `check-golden-contract` 12 条 + C1–C12 八样本 | 全绿 |

**M3 完成的判据（与 §0.8.3 一致）**：跑完 `X1`/`X2`/`X3`，`TASKS` 里**不再出现 `ORPHAN`** ⇒ D-4 自然关闭。

---

## 七、明确不做

| 项 | 原因 |
| --- | --- |
| 新建 Gradle 模块 `core:slot` | 阶段二之后再看（§四：现在会造成 `virtualization → enginehooks → virtualization` 循环） |
| 多进程接线（`VirtualMultiProcessManager`） | 用户定不紧急；`ProcessRuntime` 只留结构 |
| 删除 `VirtualApp.processSlot` 字段 | 持久化兼容，另立 M3-6 |
| 改名 `Slot*` → `Process*` | 与多进程一起做（§12.6） |
| 改 `native-hook.cpp` | 与本阶段无关 |
