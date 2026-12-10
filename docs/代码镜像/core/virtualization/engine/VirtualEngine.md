# VirtualEngine（代码镜像）

> 路径：`core/virtualization/src/main/java/com/nextvm/core/virtualization/engine/VirtualEngine.kt`（**2958 行，74 个函数**）
> 核实基准：容器 `baseline-v150` @ **`552280b` + `bindEngineHooks()`** / 2026-12-10
> 行号口径（用户 2026-12-10）：**不要求每时每刻精确**，只在重要开发阶段核对；本文档的价值在**语义正确**。

## 职责

**容器引擎门面 + 初始化编排**：持有全部子系统，对外暴露"启动 / 停止 / 查询 / 安装"四类操作。

**不负责**：具体机制（代理、hook、路径翻译都在各自的类里）。本类只做**编排**和**状态汇总**。

**⚠️ 本文件不做全覆盖**：68 个函数只在此列「本轮改动过 + 改代码前必读」的 14 个。
其余函数读代码即可，不重复写文档（规则 8：代码注释最小化，细节在文档，但不必逐函数抄）。

## 初始化编排（`initialize()`，229 行 / 21 个 Step）

**顺序不能随便调，尤其是注入点**：

| Step | 内容 | 顺序陷阱 |
| --- | --- | --- |
| 1 | 绕过 hidden API | **必须最先** |
| 2 | 建虚拟目录 | — |
| 3 | `StubRegistry` / `SandboxManager` / `VirtualProcessManager` | **不要在这里注入 `ActivityManagerProxy`** —— `activeInstance` 还没设（见 Step 5.5） |
| 4 | 9 个 framework service | — |
| 5 | 35 个系统服务代理 | — |
| **5.5** | `BinderProxyManager.installAllProxies()` | **`ActivityManagerProxy.activeInstance` 在这一步才被 set** |
| **5.5 之后** | **`bindEngineHooks()`**：4 项一次绑完（`stubAllocator` / `onGuestStarted` / 2 × GMS router） | ✅ 唯一正确位置；放 Step 3 会静默失败（2026-12-10 实测，`§17.11`）。原 `Step 5.6 / 5.7` 已并入此处 |
| 6 | `ContentResolverProxy.install` | — |
| 7 | native PLT hooks | — |
| 8–14b | identity / anti-detection / lifecycle / resource / config / multi-process / window / network | — |
| 15 | `ActivityThreadHook.install()`（mH） | — |
| 15.5 | deferred proxy（`NotificationManager.sService` 常为 null） | — |
| 16 | `loadInstalledApps()` | — |

## 函数（只列关键 14 个）

### 启动

| 函数 | 行 | 作用 | 关键点 |
| --- | --- | --- | --- |
| `launchApp(instanceId, activityName?, forceNewSession)` | 784 | 启动 guest | **开头 `reconcileSlots()`**（L753 附近）⇒ 收养孤儿 + 回收 STALE。`forceNewSession=true` 时不传租约 ⇒ 必走 NEW_SESSION |
| `bringToFront(instanceId, taskId=0): Int` | 1560 | 切前台，返回实际 taskId | `taskId=0` 时按"最近使用"选；`candidates=[...]` 打点便于多窗口排查 |

### 停止 / 清理（**三层，语义不同**）

| 层 | 函数 | 行 | 语义 | 会杀进程？ |
| --- | --- | --- | --- | --- |
| **L1** | `closeWindow(taskId)` | 1414 | 关**一个窗口**（一个 AMS task） | ❌ |
| **L1** | `closeWindowsOfInstance(instanceId)` | 1474 | 关"**我的**窗口"（按 `baseIntent` 归属） | ❌ |
| **L1** | `closeWindowsOfSlot(slot)` | 1498 | 关"**这个进程里**的窗口"（按 `topComponent` 归属） | ❌ |
| **L2** | `closeSlot(slot)` | 1530 | 停整个 slot；无 instanceId 时兜底（清窗口+还 stub+释放槽位） | ✅（经 `stopApp`） |
| **L2** | `stopApp(instanceId)` | 1005 | **"我不想要这个 app"**：清窗口 + 杀进程 + 释放租约/stub | ✅ |
| **L3** | `uninstallApp(instanceId)` | 1095 | 卸装：删 APK/数据/元数据 + 释放 | ✅ **但实测 `killed=0/0`（不杀进程，D-3，未修）** |

**L1 与 L2 的区别不是粒度，是意图**：
- **L1 只清 task**，进程留着 ⇒ 下次 `LAUNCH` 复用（`REUSE_STUB`）
- **L2 杀进程** ⇒ 跨 guest 场景下，那个 task 里的对方 Activity 也会死（**必然代价**，不是缺陷）

### 状态查询 / 维护

| 函数 | 行 | 作用 | 关键点 |
| --- | --- | --- | --- |
| `slotStatus(force=false)` | 1237 | 汇总每个 slot 的状态 | `force=true` 会重读 `/proc` + AMS task 列表（**别在 Binder 热路径调**） |
| `reconcileSlots(): Int` | 1358 | **先 `adoptOrphans()` 再回收 STALE** | 顺序不能反：收养后 `ORPHAN → RUNNING`，避免被当可回收对象 |
| `adoptOrphans(): Int` | 1296 | 收养"活孤儿" | **只补租约这一维**。两类：有 task（`topComponent` 非空）⇒ `adopted orphan`；无 task ⇒ `orphan-remains taskStub=-`，按设计留给 `closeSlot` |

### 打点（**双写**）

| 函数 | 行 | 行为 |
| --- | --- | --- |
| `hookStage(msg)` | 1342 | **同时**写 `Timber`（→ `debug-trace.log`，跨进程）与 `DiagnosticsHolder.stage`（→ `checks.log`，仅装了 sink 的进程） |
| `hookError(msg, cause)` | 1347 | 同上，error 级 |

### 钩子绑定（**唯一入口**）

| 函数 | 行 | 作用 | 关键点 |
| --- | --- | --- | --- |
| `bindEngineHooks()` | 1320 | 把本引擎的回调/路由挂到其它对象上（**4 项**） | 必须晚于 Step 5.5；每次绑定打 `bind-*` 双写点；静态守卫 `tools/lint/check-injection-points.mjs` |

## 偏差登记

| 偏差 | 内容 | 判定 | 观测 |
| --- | --- | --- | --- |
| **`adoptOrphans` 只补租约，不改 task 归属** | 三维归属要求三个维度分开记 | 必要偏差 | `adopted orphan slot=N instance=… stub=…` |
| **`uninstallApp` 不 SIGKILL** | 旧进程活到容器重启（`killed=0/0`） | **待修偏差**（用户定"不紧急"，`§17.5` D-3） | `released stubs slot=N killed=0/0` |
| **`hookStage` 双写** | 只有 `Timber` 才能跨进程 | 必要偏差 | `debug-trace.log` 与 `checks.log` 都有 |
| **`reconcileSlots` 先收养后回收** | 顺序反了会把已能收养的孤儿当 STALE 回收 | 必要偏差 | `adopted orphan` 在 `reclaimed stale` 之前 |
| **4 个注入点仍留在 `initialize()` 原位**（未收进 `bindEngineHooks()`） | `DiagnosticsHolder.install`（必须最早）/ `ActivityBinderWrap.install`（须在 AMS 注入前）/ `contentResolverProxy.install`（Step 6）/ `ActivityThreadHook.install`（Step 15，须最晚）—— 一次搬完会破坏"最早/最晚"时序 | 必要偏差 | 三项 `S hook bind-*` 可见；这 4 项各自的原有 Step 打点仍在 |

## 约束与坑

1. **注入点必须在 Step 5.5 之后**：`ActivityManagerProxy.activeInstance` 由 `installAllProxies()` 创建的实例在 `init {}` 里设置；更早注入时 `?.let` 会静默跳过。**8 个注入点里只有 4 个**能收进 `bindEngineHooks()`，另 4 个的 Step 约束见「偏差登记」。
2. **`slotStatus(force=true)` 是重操作**：读 `/proc` + AMS task 列表。Binder 热路径（`onGuestStarted`）里必须**异步 + 防抖**（现为 2s）。
3. **`@Synchronized` 的可重入性**：`reconcileSlots` / `adoptOrphans` / `slotStatus` 都是 `@Synchronized`，同线程嵌套调用安全，但**跨线程持锁做 I/O 会阻塞**。
4. **`hookStage` 不能替代 `GuestBreadcrumb`**：后者绑当前进程 filesDir 并进 golden 契约，本类事件不该污染 C1–C12。
5. **`closeSlot` 与 `closeWindow` 不要互相调用**：L1 组内部可互相调（`closeWindowsOfX` → `closeWindow`），但 **L2 不应回调 L1 之外的层**，否则会出现"停实例顺手卸载"。
6. **68 个函数里有些是历史遗留**：改代码前先用 `grep` 确认调用方，不要凭函数名猜语义（例如 `closeWindowsOfSlot` 与 `closeWindowsOfInstance` 在跨 guest 场景下结果**不同**）。
