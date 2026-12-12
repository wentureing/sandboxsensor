# 册：进程、slot 与跨应用调用（2026-12-11）

- **时效**：2026-12-11 复核。触发复核：① slot/租约实现变更 ② 多实例（M1–M8）启动 ③ 跨应用链路变更 ④ **`SlotStateFacade` / `InstanceState` 语义变更**
- **核实基准**：容器 `baseline-v150` @ `573fdf0` / 2026-12-11；真机 `10AFA8169Z0039G`（vc254，干净安装）
- **可信度**：A=实测 / B=代码级 / C=推测
- **替代**：集中 `架构/架构-slot租约与进程术语.md`、`架构/架构-进程名与包名身份模型.md`、`架构/架构-recents多任务与guest会话收尾.md`、
  `设计/设计-process-slot测试分层与matrix.md`、`计划/计划-第二阶段-进程与生命周期治理.md`（**取代** `计划-process-slot缺陷登记-20261127.md`、
  `计划-多实例支持缺口清单.md`，两者已被主计划吸收）
- 一句话：**一个 slot = 一个进程，进程名可被多个 guest 复用（argv0 变最后 bind 的那个）**；所以"某 guest 是否在跑"只能靠 STOP/记录，不能靠 `ps`

---

## 零、当前实现结构（2026-12-11，P1–P4 重构后）

> **一句话**：**`InstanceRuntimeRegistry` 是唯一真相**；`SlotStateFacade` 是唯一读写入口；
> `runningApps` / `slotLeases`（`SlotLeaseRegistry`）/ `processManager.allocateSlot` 都已退役或降级。

| 层 | 类 | 职责 |
| --- | --- | --- |
| **状态（唯一真相）** | `InstanceRuntimeRegistry` | 两索引（`byInstance` / `processes`）+ `InstanceRuntime(slot/stubs/taskId/state)` |
| **读写入口** | **`SlotStateFacade`** | `attachState`（含 `state` 参数）/ `detachState` / `leases()` / `leaseOf()` / `slotOf()` / `allocateSlot()` / `noteTaskId` / `releaseStubByClass` |
| 状态查询/回收 | `SlotStateService` | `slotStatus`（250ms TTL）/ `adoptOrphans`（防抖 2s）/ `reconcileSlots`（三阶段） |
| 窗口关闭 | `WindowCloser` | L1：`closeWindow` / `closeWindowsOfInstance` / `closeWindowsOfSlot` |
| 已安装实例 | `InstalledAppsRepository` | `_apps` StateFlow + `findApp*` / `update` / `upsert` / `remove` |
| LoadedApk 构造 | `FrameworkLoadedApkFactory` | `getOrCreateClassLoader` + `createFrameworkLoadedApk` |
| Intent 契约 | `LaunchIntentSpec` / `LaunchIntentBuilder` | 5 个 extra 键的唯一来源 |

**已退役**：`runningApps`（P3-1a 删除）、`SlotLeaseRegistry`（**P4-2 删除**，租约并入 registry）。
**降级**：`VirtualProcessManager` 只保留 **pid ↔ slot 映射**（`setSlotPid`/`getSlotForPid`），`allocateSlot` 标 `@deprecated`。

### 打点（判读入口，全部 `hookStage` 双写 checks.log + debug-trace.log）

| 打点 | 含义 |
| --- | --- |
| `state-attach src=launch|reuse|adopt|allocate instance=… slot=… stub=… claimed=…` | 谁登记了实例（`allocate` = 安装；其余 = 启动/收养） |
| `state-detach src=stop|uninstall|reclaim|close-slot-fallback instance=… was=…` | **谁释放了实例**（D9 的定位手段） |
| `state-reattach` | slot 变化导致的自愈重建 |
| `stub-claim-retry` | 并发抢占同一 stub（P3-2 原子领取的重试路径） |
| `slot-source registry=N legacyOnly=M total=T` | registry 与旧租约的覆盖差异（`legacyOnly>0` = 覆盖不全） |

### `InstanceState` 的语义（P4-2 修 D9 的关键）

| 值 | 何时写入 | reconcile 怎么处理 |
| --- | --- | --- |
| **`INSTALLED`** | `allocateSlot`（安装时） | **不当作运行租约** ⇒ 不会被判 STALE |
| `RUNNING` | `launchApp`（launch/reuse）/ `adoptOrphans` | 有租约；无进程 ⇒ STALE ⇒ 回收 |

**为什么必须区分**：不区分时，容器启动后 `reconcileSlots` 会把"已安装未启动"的实例全判成 STALE ⇒ 回收 + SIGKILL（`killed=1/1`，D9）。

---



## 一、现行结论

| # | 结论 | 等级 | 证据 |
| --- | --- | --- | --- |
| **R-n** | **`InstanceRuntimeRegistry` 是唯一真相**（P1–P4 重构后）：`runningApps` 已删、`SlotLeaseRegistry` 已删、`processManager` 只留 pid 映射。读写统一经 `SlotStateFacade` | A | §零；`573fdf0` |
| **R-o** | **`InstanceState` 必须区分 `INSTALLED`（安装）与 `RUNNING`（启动）**：`leases()` 只把 RUNNING 当运行租约，否则容器启动时 `reconcile` 会误杀已安装实例（D9） | A | §零；`573fdf0` |
| **R-a** | 身份三层：系统面进程名 `com.nextvm.app:pN`（不能改）/ 管理面 `$pkg:p$slot`（不进 guest 可见 API）/ **guest 可见 = 纯包名** | A | `架构-进程名与包名身份模型.md` |
| **R-b** | 顺序契约：`cacheProcessSlotFromCurrentName()` 必须**早于** `setArgv0`（改名不可逆） | A | 同上 |
| **R-c** | `slot` 0–9，一个 slot 一个进程；租约（lease）是"占槽凭证"，不是会话清单 | A | `架构-slot租约与进程术语.md` |
| **R-d** | 点 guest 复用原进程（pid 不变）；`STOP` 归还 stub（池可循环）；`STALE` 自动回收；按 **task** 逐个关闭（不杀进程） | A | `变更/20261127-process-slots-…` |
| **R-e** | `STOP` = 逻辑终止 + `SIGKILL`（`GuestProcessStopper`）；旧的 `killProcess` 只改记录不杀进程 | A | 同上 |
| **R-f** | 设置页计数 = 真实占用 slot 数（含 ORPHAN）；列表按 slot 一行、可展开 task | A | 同上 |
| **R-g** | **跨 guest `startActivity` 能被 VAMS 解析并派发到 stub**（`X1.cross_guest_start` = `dispatched`） | A | 探针 X1 |
| **R-h** | **派发成功 ≠ 目标进程活着**：`checks.log` 出现 `S slot released stubs slot=1 killed=1/1` 时，Activity 未进 `onCreate` | A | W-ext 首次失败（复现 2 次） |
| **R-i** | `bin.mt.plus` 崩溃点在 legacy `bindApplication` Step 2（`VAM.createApplication`） | A | logcat 原文 |
| **R-j** | **三维归属**：`task` 归属（`baseIntent` 的 `instanceId`）/ 进程归属（`topComponent → slot`）/ 栈顶归属（`topComponent`）**三者分开记，不做二选一**。跨 guest 跳转时 task 归 A、进程与栈顶归 B，这是 AOSP 正常形态（`ActivityStarter.computeTargetTask` 走 `mSourceRecord.getTask()`） | A | `TASKS` 实测 `note=shared: task built by <A>, top is <B>`；`记录-20261203` §十六 |
| **R-k** | **`taskMismatch` 不再是 `CONFLICT`**：降级为 `RUNNING` + `note=shared`；`CONFLICT` 只留给"同一 slot 多租约" | A | 同上；golden 契约 `task.shared-note` |
| **R-l** | **孤儿两类**：有 task 的（`topComponent` 非空）→ `adoptOrphans` 补租约成功（`adopted orphan slot=N instance=…`）；**无 task 的空闲进程** → `orphan-remains taskStub=-`，按设计留给 `closeSlot` 手动兜底。**不是缺口，是设计边界** | A | `hook adopt-scan orphans=[slot=0:pm=…,slot=1:pm=…]`；`记录-20261203` §17.6 |
| **R-m** | 收养的触发点：`reconcileSlots()` 开头（`launchApp` L753 会调）+ **跨 guest 启动成功后的 `onGuestStarted` 回调**（防抖 2s 异步） | A | 同上；`记录-20261203` §17.11 |

---

## 一之二、跨 guest 启动的**预期生命周期**（2026-12-11 定，回答"以前那些奇怪现象的预期是什么"）

> 场景：guest A 里 `startActivity` 唤起 guest B（如 探针 → `mark.via/mark.via.Shell`）。
> 这是本项目历史上"最奇怪"的一条链路（Activity 不执行、进程被杀、task 折叠都出在这里）。

### 预期序列（7 步，每步都有判据打点）

| # | 步骤 | 代码位置 | 预期判据（`checks.log` / `debug-trace.log`） |
| --- | --- | --- | --- |
| 1 | A 发起 `startActivity` | `ActivityBinderWrap` / `ActivityManagerProxy.handleStartActivity` | `start REWRITTEN: ComponentInfo{B/…} -> …P<n>$StandardNN` |
| 2 | 改写：target→stub、写 `INSTANCE_ID`、**保留 `resultTo`** | `rewriteGuestStartIntent` | 同上的 `resultTo=true`、`instance=B_<ts>`、`slot=n` |
| 3 | 系统启动 stub | AMS | `Start proc …:pN` / 无（进程已在） |
| 4 | **B 已在跑 ⇒ 复用原进程**（不重建、**不杀**） | — | `pid` 不变；**不得出现** `killed=N/N` |
| 5 | 回调：`onGuestStarted` → `adoptOrphans`（防抖 2s） | `VirtualEngine.bindEngineHooks` | `hook guest-started stub=…` + `guest-start-result cb=true` |
| 6 | 若 B 无租约（跨 guest 不经 `launchApp`）⇒ 收养 | `SlotStateService.adoptOrphans` | `adopt-scan orphans=[…]` →（**有 task 时**）`adopted orphan slot=n instance=B_… via=intent` |
| 7 | B 的 Activity 进 `onCreate`/`onResume` | 框架 | B 的 `breadcrumb-<pid>.log` 出现 `cb onActivityResumed` |

### 预期**不**发生的事（这才是"奇怪现象"的判据）

| 不该发生 | 为什么 | 若出现 ⇒ 说明 |
| --- | --- | --- |
| **`released stubs slot=n killed=1/1`** | 跨 guest 启动**只启动**，不停止任何实例 | 有代码路径误调了 `stopApp`/`closeSlot`（**D9 的待定位项**） |
| B 的进程被重建（pid 变化） | 已在跑就复用 | 进程被误杀 |
| 同一 stub 被两个实例占用 | `claim` 原子领取（P3-2） | 领取路径绕过 `claim` |
| `TASKS` 出现 `state=CONFLICT` | `taskMismatch` 已降级为 `RUNNING + note=shared`（R-k） | 真的多租约同槽 |

### 预期**是正常**但看起来像 bug 的事

| 现象 | 原因 | 结论 |
| --- | --- | --- |
| `TASKS` 显示 `note=shared: task built by A, top is B` | **三维归属**：task 归 A、进程与栈顶归 B，这是 AOSP `ActivityStarter.computeTargetTask` 的正常形态（R-j） | **不是 bug** |
| `adopt-scan` 报了孤儿但没 `adopted orphan` | 无 task 的孤儿（`taskStub=-`）**按设计不收养**，留给 `closeSlot` 手动兜底（R-l） | **不是缺口** |
| B 的 task 与 A 的 task 在 `TASKS` 里分属不同 slot | 跨 slot 跳转（§三.3 待确认） | 待验证 |

### 现状达成度（2026-12-11，容器 `5d5a3fd`）

| 步骤 | 状态 | 证据 |
| --- | --- | --- |
| 1–2 改写 | ✅ | `X3c`/`X1` 的 `start REWRITTEN` |
| 4 复用进程 | ✅（本次未见 `killed`） | 本次 X1/X3 后 `pid` 未变 |
| 5–6 收养 | ✅（`adopt-scan` 有；`adopted orphan` 需"有 task 的孤儿"，不可稳定制造） | `证据-golden-5d5a3fd.txt` |
| 7 Activity 执行 | ✅ | `X3c cb ok … echoOk=true` |
| **"不得 `killed=1/1`"** | ✅ **根因已修（`573fdf0`）**：`state-detach src=reclaim` 说明是 `reconcileSlots` 误判 STALE。验证判据：容器启动后跑 X1，**不应出现** `state-detach src=reclaim` 与 `killed=1/1` | §D9 |

---

## 二、已知缺陷

| # | 缺陷 | 状态 |
| --- | --- | --- |
| **D9** | 起第二个 guest Activity 时 slot 进程被"释放+杀"（`killed=1/1`）⇒ Activity 不执行 | ✅ **根因已定位（2026-12-11，`573fdf0`）**：P4-1b 让 `allocateSlot` 走 registry 后，「已安装未启动」的实例也被 `facade.leases()` 当成运行租约 ⇒ `reconcileSlots` 判 STALE ⇒ 回收 + `GuestProcessStopper` SIGKILL。修法：`InstanceState` 区分 INSTALLED/RUNNING，`leases()` 过滤 INSTALLED。✅ **已验证（2026-12-12，vc255）**：启动后 + 跑 X1 均**无新的 `state-detach src=reclaim`、无 `killed=1/1`**，`X1 dispatched` 成功 |
| L2 | 两实例共用 slot | 多实例缺口 M4（暂缓） |
| L11 | `Standard00` 与 guest 内部固定名重叠 | 已登记 |
| — | `candidatesFor` 曾未过滤已占用 stub（"New instance" 永远拿 `Standard00`） | 已修（`c0394e8`） |
| — | 进程名改写曾误伤主进程 | 已修（`4b01d3d`） |
| — | **`releaseAllStubsForSlot` 从未执行**（守卫在 `runningApps.remove` 之前判） | 已修（`be1e022`，三阶段顺序） |
| — | **`uninstallApp` 不 SIGKILL**，旧进程活到容器重启（`killed=0/0`）；`oat/` 缓存不回收 | **未修**（用户定"不紧急"，`记录-20261203` §17.5 D-3） |
| — | **`candidatesFor` + `markInUse` 有窄竞态**（并发跨 guest 启动可能选同一 stub） | **未修**，留阶段二 `claimStub` 原子领取（`§17.10` D-6） |

---

## 三、待确认 / 可能错

| # | 事项 |
| --- | --- |
| 1 | D9 的触发条件是否只有"先跑 ProbeActivity 再起 WebViewProbeActivity"，还是更普遍的"同 guest 第二个 Activity" |
| 2 | ~~`slot released stubs slot=1 killed=1/1` 是谁触发的~~ | ✅ **已定位（2026-12-11）**：`state-detach src=reclaim`（`reconcileSlots` 把已安装未启动的实例判 STALE）。另有 `src=stop` 来自显式 `STOP`。见 §D9 |
| 3 | 跨应用（A→B）在**不同 slot** 时，task 归属与栈行为（只验证了派发） |
| 4 | 多实例 M1–M8 的代价（VPMS/代理按 instanceId 改键、合成路径带 instanceId）未量化 |

---

## 四、术语（避免混用）

```
guest        包名（com.sandbox.probe）
instance     <pkg>_<ts>（一次安装一个实例）
slot         0–9，一槽一进程
process      com.nextvm.app:pN（系统面）/ <pkg>:pN（管理面）
lease        占槽凭证（不是会话）
session      = task（一个 guest 可有多 task）
```

表述统一 `key=value`：`guest=… instance=… slot=… pid=… task=… tasks=… state=…`（不引入 `@`/`#`）。

---

## 五、取数

```powershell
# 谁在跑 / 占了几槽
adb shell am broadcast -n com.nextvm.app/.CmdReceiver -a com.nextvm.cmd.LIST
adb shell run-as com.nextvm.app grep -a '^S slot' files/checks.log | tail
# 跨应用派发（探针）
adb shell run-as com.nextvm.app cat files/virtual/data/<probe实例>/files/probe-report.json
```

---

## 六、原始文档索引

| 文档 | 用途 |
| --- | --- |
| `架构/架构-slot租约与进程术语.md` | **术语权威**（首选） |
| `架构/架构-进程名与包名身份模型.md` | 三层身份与顺序契约 |
| `架构/架构-recents多任务与guest会话收尾.md` | recents/多任务收尾 |
| `设计/设计-process-slot测试分层与matrix.md` | 测试分层 |
| `输出/变更/20261127-process-slots-会话复用与UI解绑.md` | 会话复用实现与实测（40 KB，证据最全） |
| `计划/计划-process-slot缺陷登记-20261127.md` | 缺陷登记 |
| `计划/计划-多实例支持缺口清单.md` | M1–M8（暂缓） |
