# 设计：实例 / 槽位 / task 三层模型（2026-12-03，待确认）

- 目的：把三个概念固化下来，并说明**当前实现与目标的差距**
- 状态：**仅设计，未编码**

## 一、定义（用户口径）

| 概念 | 定义 | 标识 |
| --- | --- | --- |
| **实例（instance）** | **安装的 APK**。装一次 = 一个实例。同包可装多份，互不相干 | `instanceId = <pkg>_<ts>` |
| **槽位（slot）** | **留给实例运行的虚拟空间**。属于实例；实例没运行就没有槽 | `:p0` … `:p9` |
| **task** | **实例运行起来的形态**，一个实例可对应多个 task | Android `taskId` |

**关系**

```
APK 安装 ──► 实例（1 个 APK 装一次 = 1 个实例，可同名多份）
                │
                │ 启动
                ▼
             槽位（实例占用的运行空间，0..1 个）
                │
                │ 承载
                ▼
             task（1..N 个，每实例上限 5）
```

三条规则（用户明确）：

1. 同一实例的所有 task 在 **process slots 窗口里聚合显示**；
2. **不同实例即使包名相同也不聚合**（`mark.via_1733` 与 `mark.via_1796` 是两个分组）；
3. **每个 task 可以单独管理**（单独结束 / 单独切前台 / 单独看状态）。

## 二、上限归属（回答"10 是槽位还是 task"）

**当前代码里 10 是「进程槽位」，不是 task。**

```kotlin
// core/model/.../ProcessSlot.kt
object VirtualConstants { const val MAX_PROCESS_SLOTS = 10 }

// core/virtualization/.../VirtualMultiProcessManager.kt:779
private fun allocateSlot(processKey: String): Int {   // processKey = "instanceId:processName"
    for ((slot, key) in slotAllocation) if (key == processKey) return slot
    for (i in 0 until MAX_PROCESS_SLOTS) if (!slotAllocation.containsKey(i)) { … return i }
    return -1
}
```

⚠️ **关键偏差**：`processKey = "instanceId:processName"` —— 槽位是**按"实例的每个进程"**分配的。
所以一个实例若同时有 `main` 和 `:remote` 两个进程，**会占两个槽**（10 个槽可能只装 5 个实例）。

按你的定义（"槽位 = 留给**实例**运行的虚拟空间"），应该是：

```
槽位 : 实例 = 1 : 1（实例运行期间占一个槽；实例内的所有进程/task 都在这个槽里）
```

即上限应读作：**最多 10 个实例同时运行**，而不是"最多 10 个进程"。

| 上限 | 现状 | 目标 |
| --- | --- | --- |
| **10** | 进程槽位（`instanceId:processName` 各占一个） | **实例槽位**（一个实例一个，进程在槽内） |
| **5** | 无此限制；`STUB_ACTIVITIES_STANDARD = 5` 只是**每槽 standard stub Activity 池大小** | **每实例 task 上限 5**（需要新约束 + 落到 stub 池） |

`STUB_ACTIVITIES_STANDARD = 5` 与"每实例 5 task"数量**恰好吻合**：每个 task 需要一个 stub Activity 实例承载，
所以"每槽 5 个 standard stub"天然支持"每实例 5 个 task"。这是可以复用的既有机制，不必新造池子。

## 三、现状 vs 目标（差距清单）

| # | 维度 | 现状 | 目标 | 影响 |
| --- | --- | --- | --- | --- |
| 1 | 槽位粒度 | 每进程一槽（`instanceId:processName`） | 每实例一槽 | 多进程实例浪费槽位；10 的上限被高估 |
| 2 | task 模型 | 只有 Android task（`taskAffinity`/`taskId`），**没有"实例的 task 集合"** | 实例 → task 一对多，且可枚举/管理 | 无法列"这个实例有几个 task"、无法单独结束某个 task |
| 3 | 每实例 task 上限 | 无约束（只有 stub 池大小间接限制） | 5 | 超出时行为未定义（新 task 起不来？挤掉旧的？） |
| 4 | UI 聚合 | `process slots` 窗口按槽显示 | 按**实例**聚合，同实例 task 聚在一起 | 需要实例 → task 的映射 |
| 5 | 同包多实例 | 聚合会混淆（都叫 `mark.via`） | 按 `instanceId` 分组，同名不合并 | 需要 UI 用 `instanceId` 而非包名作分组键 |
| 6 | 槽位释放 | `releaseSlot(slot)` 按槽删 | 实例停止 → 释放其槽；**task 全部结束才算实例停** | 与 `STOP` 契约相关（当前 `STOP` 实测未杀进程，见槽位缺陷记录） |

## 四、简化后的模型（建议实现口径）

### 4.1 数据结构（概念，不是代码）

```
VirtualInstance
  instanceId      // <pkg>_<ts>
  packageName
  slotIndex       // -1 = 未运行
  tasks: List<TaskRef>   // ≤ 5
  state           // INSTALLED / RUNNING / STOPPED

TaskRef
  taskId          // Android taskId
  stubActivity    // 承载它的 stub（P0$Standard00…P0$Standard04）
  launchMode
```

### 4.2 不变式（invariants）

1. `slotIndex >= 0` ⟺ 实例正在运行（有 ≥1 个存活进程）；
2. `tasks.size <= 5`；满时**新 task 启动失败并给出明确错误**（不静默挤掉，避免用户丢数据）；
3. 一个槽只属于一个实例；实例内所有进程/task 共享该槽（进程名 `:pN` 由槽号决定）；
4. UI 分组键 = `instanceId`（不是 `packageName`）；
5. 实例 STOP = 杀掉其所有进程 + 清空 `tasks`；槽位释放。

### 4.3 与既有机制的对齐

| 既有 | 复用方式 |
| --- | --- |
| `StubMapping`（每槽 5 standard + 2 singleTop + 2 singleTask + 1 singleInstance） | task 上限 5 直接映射到 5 个 standard stub；超出模式的 task 占用对应模式的 stub |
| `VirtualIntentExtras.INSTANCE_ID` | UI 分组键就用它（已存在，不需新增字段） |
| `slotAllocation`（`Map<slot, processKey>`） | 键从 `instanceId:processName` 改为 `instanceId`；进程表单独存 `Map<instanceId, Set<processName>>` |

## 五、对当前缺陷的直接影响

| 缺陷 | 与本设计的关系 |
| --- | --- |
| **槽位管理混乱 / 路由错误**（`记录-20261203-槽位与路由缺陷.md`） | 根因之一：槽位粒度是"进程"而非"实例"，导致 `LAUNCH_ACTIVITY` 找不到"这个实例的槽"，复用了别人的 `P0` |
| **P0 对外启动拦不住** | 同一链路的另一头：目标包→实例→槽 解析失败时没有"拒绝"分支，直接落到宿主 |
| `STOP` 未杀进程 | 与不变式 5 冲突：STOP 应释放槽，实测槽未释放 |

⇒ **这条设计澄清是修上述三个缺陷的前置**：先定"槽位属于实例"，才能写出正确的分配/释放/路由逻辑。

## 六、这个体系对"通知发不出去"的危害（2026-12-06 新增）

> 用户问："APK/instance/task/slot 这个体系对于当前发不了通知的危害"。
> **答案：`instance` 是通知隔离的唯一键，它失效会让"通知能发出去"之后立刻变成"跨 guest 互相覆盖"。**

### 6.1 先分清"直接原因"和"本体系的危害"

| 类别 | 内容 | 状态 |
| --- | --- | --- |
| **直接原因** | `isVirtualPackage()` 永远 false（`virtualPackages` 从没被填）⇒ 通知的 `pkg` 没被改写成宿主 ⇒ 系统报 `Caller com.nextvm.app:10408 cannot post for pkg com.sandbox.probe` ⇒ 通知被丢 | ✅ 已修（`d0f49ed`） |
| **本体系的危害** | `instance` 失效 ⇒ 通知的 **tag / channel id 前缀**退化成同一个 `v_` ⇒ **一旦 `pkg` 修好、通知真的进系统，不同 guest 的通知会互相覆盖** | ❌ **未修** |

**⇒ 关键：`d0f49ed` 修好 `pkg` 之后，本体系的缺陷才**真正暴露**（修之前通知根本进不去，谈不上覆盖）。**

### 6.2 `instance` 的危害（最严重）

代码（`SystemServiceProxyManager`）：

```kotlin
// handleEnqueueNotification
if (args.size > 2 && args[2] is String?) {
    val instanceId = manager.getInstanceForPid(android.os.Process.myPid())   // ← 永远 null
    newArgs[2] = "${instanceId ?: "v"}_$originalTag"                          // ← 退化成 "v_xxx"
}
```

`getInstanceForPid` 读的是 `pidToInstance`，而该表**从未被任何代码写**（见
`架构-进程名与包名身份模型.md` §5.1）。

| # | 危害 | 机制 | 严重性 |
| --- | --- | --- | --- |
| **1** | **通知 tag 跨 guest 冲突** | 所有 guest 的 tag 都是 `v_<原始tag>`；`pkg` 修好后都是 `com.nextvm.app` ⇒ **系统视为同一条通知的不同 tag** ⇒ **A guest 发 `v_download` 会覆盖 B guest 的 `v_download`** | **高** |
| **2** | **取消通知误伤** | `handleCancelNotification` 用同一 tag 规则 ⇒ **A guest 取消 `v_x` 可能取消掉 B guest 的同名通知** | **高** |
| **3** | **通知渠道冲突** | `handleCreateNotificationChannels` 的前缀同样是 `instanceId ?: "v"` ⇒ 所有 guest 的 channel 都落在 `v_xxx` ⇒ 同名 channel 合并，**一个 guest 改 importance 会影响另一个** | 中 |
| 4 | 无法按实例聚合/管理通知 | 没有 instanceId ⇒ 做不到"列这个实例的通知"（这也是 `task` 抽象缺失的一部分） | 中 |

**⇒ 结论：`instance` 不是"可有可无的抽象"，它是**通知隔离的唯一键**。
`instanceId` 为 null 就等于"所有 guest 的通知共用同一个命名空间"。**

### 6.3 `slot` 的危害（间接，但卡住验证）

| # | 危害 | 机制 |
| --- | --- | --- |
| 1 | **`STOP` 后 `LAUNCH` 起不来** | 槽位按"进程"分配（`instanceId:processName`），`STOP` 只杀进程不释放槽 ⇒ 下次 `LAUNCH` 找不到可用槽（`记录-20261203-槽位与路由缺陷.md`） |
| 2 | **通知验证要反复重启容器** | 因为 1，每次改完想重跑探针/yespdf 都可能要重启容器 ⇒ **通知这条链路的迭代效率被显著拖慢**（本会话已发生 3 次） |

**⇒ `slot` 对通知的危害不是功能性的，而是**"验证成本"**：它让"修通知"这件事变成"每次都要重启容器"。**

### 6.4 `task` 的危害（未来）

`task` **当前完全没有容器侧抽象**（只有 Android 的 `taskId`）。对通知的影响：

| 场景 | 现状 |
| --- | --- |
| **点通知回到正确的 guest 页面** | `PendingIntent` 被置空（用户 2026-12-06 决定**不做修复**）⇒ **通知点了没反应** |
| 若要"点了能打开" | 需要 `PendingIntent` 指向 **stub Activity + instanceId** ⇒ **依赖 instance** |

**⇒ `task` 目前不构成危害（因为点击功能本来就不做）；将来要做时才依赖 `instance`。**

### 6.5 `APK` 的危害

**无。** APK 是文件实体，与通知链路无关。

### 6.6 修复顺序（受这个分析约束）

**必须先做 `架构-进程名与包名身份模型.md` §5.4 的第 1 步**（25 处 `getInstanceForPid(Process.myPid())`
→ `VirtualCallerResolver.currentInstanceId()`），**再做 `d0f49ed` 的验证**。

**否则**：`d0f49ed` 让通知真的进系统之后，
**两个 guest 的同 tag 通知会互相覆盖** —— 从"发不出去"变成"发出去但串了"。

| 序 | 动作 | 依赖 |
| --- | --- | --- |
| **1** | 25 处 `getInstanceForPid` 改用 `VirtualCallerResolver.currentInstanceId()` | 无（纯收束） |
| 2 | 验证 `d0f49ed`（`dumpsys notification` 出现 `pkg=com.nextvm.app`） | 1 |
| 3 | 验证 tag 不串（两个 guest 发同 tag 通知，互不覆盖） | 1 + 2 |
| 4 | 槽位缺陷（`STOP`→`LAUNCH`） | 独立 |
| 5 | `待你确认` 的 4 个点（§六 原文） | — |

---

## 七、待你确认（4 个点）

1. **10 的口径**：确认改为"最多 10 个**实例**同时运行"（当前是"最多 10 个进程"）？
   - 若是，多进程实例（`main` + `:remote`）只占 1 槽，进程表单独维护。
2. **每实例 5 task 满时的行为**：拒绝新 task（推荐，不丢数据）/ 挤掉最旧的 / 允许超限但告警？
3. **task 管理粒度**：需要哪些操作？「结束单个 task」「切到前台」「看它的 Activity 栈」「复制 URL/Intent」—— 请给最小集。
4. **同包多实例的 UI 命名**：`mark.via (1)` / `mark.via (2)`，还是显示安装时间 `mark.via · 12-03 21:28`？
