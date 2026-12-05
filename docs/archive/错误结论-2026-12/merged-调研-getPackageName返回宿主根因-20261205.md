# 调研：`getPackageName()` 返回宿主的根因（2026-12-05，含修复方案）

- 触发：v198 实测 `env.identityReady=false`（`packageName=com.nextvm.app` 而期望 `com.sandbox.probe`）
- 结论：**不是"Activity context 没替换"的设计缺陷**，而是
  **`onActivityPreCreate` 在解析失败时提前 return，跳过了 `wrapActivityContext`**
- 影响范围：**只影响"非 stub 路径启动的 Activity"**（`LAUNCH_ACTIVITY` 直启、探针的 `ProbeActivity`）；
  **真实 guest 走 stub 路径，`getPackageName()` 是正确的**

## 一、代码路径（三处关键）

### 1.1 `LoadedApk.mPackageName` 被**故意** patch 成宿主

`VirtualApplicationManager.kt:715-727`：

```kotlin
// 注释原文："(system-facing identity)"
pkgField.set(loadedApk, hostPkg)
```

**原因**（`架构-进程名与包名身份模型.md` §一 硬约束 1）：
> 系统面身份**必须**保持宿主（否则 AppOps `checkPackage` 会 SecurityException）。

⇒ **这一步是正确的、必要的**，不是 bug。

### 1.2 `VirtualContext.getPackageName()` 返回 guest

`VirtualContext.kt:310`：

```kotlin
override fun getPackageName(): String = guestPackageName
```

注释："Keep `getPackageName()` virtual for guest code, but use the host identity for framework operations"。
配套：`getOpPackageName()` 返回宿主（`:317`）。

⇒ **设计是对的**：guest 代码应当通过 `VirtualContext` 拿到 guest 包名。

### 1.3 wrapping 的时机与早退

`ActivityThreadHook.callActivityOnCreate`（L1829-1861）：

```
onActivityPreCreate(activity)      ← L1834：在 super.callActivityOnCreate 之前
  └─ 解析 instanceId / apkPath / packageName（lastLaunch* + intent extras + ClassLoader registry）
  └─ L1467: if (instanceId == null || apkPath == null || packageName == null) { ...; return }   ← 早退
  └─ ...
  └─ L1550: engine.wrapActivityContext(activity, instanceId, packageName)   ← 被早退跳过就不执行
super.callActivityOnCreate(...)    ← 真正的 onCreate
```

## 二、实测证据（v198 探针 `ProbeActivity`）

breadcrumb（`breadcrumb-28300.log`）：

```
[+92ms]  instr callActivityOnCreate enter com.sandbox.probe.ProbeActivity
[+92ms]  preCreate enter com.sandbox.probe.ProbeActivity
[+124ms] instr callActivityOnCreate exit ok com.sandbox.probe.ProbeActivity
```

**`preCreate enter` 之后没有 `VirtualContext wrapped for activity`** ⇒ 走了 L1467 的 `return`。

因此 `mBase` 仍是 `ContextImpl`（其 `mPackageInfo.mPackageName` = 宿主）⇒ `getPackageName()` = `com.nextvm.app`。

### 2.1 为什么探针走不到 stub 路径

探针是容器自己的命令启动的：

```powershell
am broadcast -a com.nextvm.cmd.LAUNCH_ACTIVITY --es pkg com.sandbox.probe --es activity ...ProbeActivity
```

这条路径**不经过 stub 组件** ⇒ `handleLaunchActivityItem` 里的 stub 拦截不触发
⇒ `lastLaunchInstanceId/lastLaunchApkPath/lastLaunchPackageName` 保持 null
⇒ intent 里也没有 `INSTANCE_ID` extra
⇒ ClassLoader registry / `findAppByPackage` 也解析不出（`ProbeActivity` 是由宿主的 `ActivityThread` 直接实例化的，CL 是宿主的）
⇒ **L1467 早退**。

### 2.2 真实 guest（via）不受影响

via 从容器 UI 启动 → 走 stub 组件 → `handleLaunchActivityItem` 拦截 → 三个 `lastLaunch*` 被赋值
→ `preCreate` 能解析 → `wrapActivityContext` 执行 → `getPackageName()` = guest。

## 三、修正此前的结论

| 此前的判断（2026-12-05 记录） | 修正 |
| --- | --- |
| "容器缺陷：`getPackageName()` 未替换" | ❌ **不准确**。替换机制存在且对真实 guest 生效 |
| "所有在 guest 里调 `getPackageName()` 的 app 都会拿到宿主" | ❌ 过宽。只有**非 stub 启动的 Activity** 会 |
| "假 ok 影响 `J26/J27/J28/J29/J31`、`N13/N14/N15`" | ✅ 仍成立（探针自己就属于非 stub 路径） |

## 四、修复方案（三选一）

### A. 让 `LAUNCH_ACTIVITY` 也设置 `lastLaunch*`（推荐）

在 `CmdReceiver` 处理 `LAUNCH_ACTIVITY` 时，通过 engine 记录"本次要启动的 instanceId/apkPath/packageName"，
等价于 stub 路径做的事。

- **优点**：从源头补齐，所有走 `LAUNCH_ACTIVITY` 的 Activity 都能正确 wrap
- **缺点**：需要改 `CmdReceiver` + engine 的一个 setter；要处理"多个 LAUNCH_ACTIVITY 并发"的竞态
  （现有 `lastLaunch*` 是单值字段，本身就有并发隐患）

### B. `onActivityPreCreate` 的早退之前先尝试 wrap

只要能拿到 `packageName`（哪怕没有 `instanceId`）就先 wrap：

```kotlin
if (packageName != null && instanceId != null) {
    engine.wrapActivityContext(activity, instanceId, packageName)   // 提前
}
if (instanceId == null || apkPath == null || packageName == null) {
    ...; return
}
...
// 原来的 L1550 变成"已包装则跳过"（wrapActivityContext 内部已有 don't-double-wrap 检查）
```

- **优点**：改动集中在一个函数
- **缺点**：早退时 `packageName` 也可能为 null → 仍然包不了；只覆盖"部分字段缺失"的情况

### C. 探针改用 stub 路径启动

探针的 `ProbeActivity` 改成通过容器的正常启动流程（stub 组件）拉起。

- **优点**：探针与真实 app 走同一条路径（**更真实**）
- **缺点**：探针要声明一个 stub 兼容的 Activity；可能改变探针的其它判定

**推荐 A + C**：A 修容器的能力缺口；C 让探针的测试更贴近真实 app。

## 五、附带问题：`slot` 解析机制与未启用功能

### 5.1 当前 slot 解析的 4 条通道

| 通道 | 实现 | 数据来源 | 现状 |
| --- | --- | --- | --- |
| `VirtualProcessManager.getSlotForInstance(instanceId)` | `slots.indexOfFirst { it.assignedInstanceId == instanceId }` | 内存表 | ✅ **最可靠**，但 VAM 没注入它 |
| `VirtualProcessManager.getSlotForPid(pid)` | `slots.indexOfFirst { it.pid == pid }` | 内存表 | ✅ 可用 |
| `SlotReconciler.parseSlotFromProcessName(hostPkg, name)` | 从 `com.nextvm.app:pN` 解析 | **AMS 记录名** | ✅ 探测侧用（不受改名影响） |
| `VirtualCallerResolver.cacheProcessSlotFromCurrentName()` | 改名**前**缓存 `:pN` 的 N | 进程名（一次） | ✅ binder 调用者推导用 |

### 5.2 我用的第 5 条（错的那条）

`ContainerEvidence.currentSlot()` 从 `Application.getProcessName()` 解析 `:pN` ——
但**进程名改名后就是纯 `com.sandbox.probe`**（无 `:pN`）⇒ **必然返回 -1**。

**修法**：改用 `VirtualCallerResolver`（`core:virtualization` 已依赖 `core:binder`），
但它当前的 slot getter 是 `private`，需要加一个 `fun currentSlot(): Int`。

### 5.3 "哪些功能实际未启用"（明确清单）

| 项 | 状态 | 依据 |
| --- | --- | --- |
| `getSlotForInstance` 在 `ContainerEvidence` 里 | ❌ **未接线** | VAM 未注入 `VirtualProcessManager` |
| `VirtualCallerResolver` 的 slot 值 | ⚠️ **仅内部使用** | `processSlot()` 是 private |
| 非 stub 路径的 Activity wrapping | ❌ **未覆盖** | 本文 §二 |
| G3（`libAllow=libjavacore`） | ❌ **默认关**（已回退） | `LibAllowDefaults.LIB_ALLOW=emptyList()` |
| `javaIo`（Java 层 I/O hook） | ❌ **默认关** | `DebugFlags.JAVA_IO to false` |
| `rmdir` 的 patch | ❌ **不在白名单** | `SYM_ALLOW` 没有 `rmdir` |
| `P28` 的探针自判 | ❌ 判据在探针外 | `native_probe.cpp:338` 注释 |

## 六、`container-evidence` 写入时机（详解）

### 6.1 当前时机

`VirtualApplicationManager` 的两条 bind 路径，**`bind complete` 之后立刻写**（各一次）：

```
bindViaFrameworkLoadedApk:  ... → bind complete → hook stats → ContainerEvidence.writeOnce(...)
legacy 路径:                ... → bind complete → hook stats → ContainerEvidence.writeOnce(...)
```

### 6.2 这个时机能观测到什么、观测不到什么

| 能观测 | 观测不到 |
| --- | --- |
| bind 那一刻的开关快照（`flags`） | **guest 的 `.so` 何时被 `dlopen`** |
| bind 那一刻的 `applied/slots` | 探针跑完后的 `sync_patch`（实测 bind 时 0 → 跑完后 10） |
| `instanceId` / `processName` / `filesDir` | Activity 是否被 wrap（那时还没 launch） |
| 证据文件清单 | `/proc` spoof 的实际调用次数（那时还是 0） |

### 6.3 实测差异（v198）

| 时刻 | `applied` | `slots` | `sync_patch` | `late_passes` |
| --- | --- | --- | --- | --- |
| `container-evidence`（bind 后） | **2** | **17** | **0** | 1 |
| `hook stats`（探针跑完后） | 3 | 29 | 10 | 19 |

**⇒ 证据"过早"**：bind 时的快照不能代表 guest 运行后的状态。

### 6.4 三个改进选项

| 选项 | 做法 | 优点 | 缺点 |
| --- | --- | --- | --- |
| **A** | 保留 bind 快照 + **再加一次"late 快照"**（如首次 Activity resume 后） | 两个时刻都有 | 违反"少次多量"（变两次写） |
| **B** | 把 `writeOnce` 移到**首次 Activity resume 之后** | 只写一次且在更晚的时点 | 若 guest 没有 Activity（纯 service 包）就永远不写 |
| **C** | 保持 bind 快照，但在 `evidence[]` 里**指向 `debug-trace.log` 的最后一条 `hook stats`** | 零额外写入；外部脚本自己去读最新值 | 需要脚本解析 `debug-trace.log` 的格式 |

**推荐 C**：`container-evidence` 定位为"**bind 时刻的身份与配置快照**"，
运行期状态由 `debug-trace.log` 提供（它本来就有 `hook stats(...)` 的定期输出）。
这样职责清晰、零额外写盘、符合"少次多量"。

## 七、待决策

| # | 问题 | 建议 |
| --- | --- | --- |
| 1 | `getPackageName()` 的修复走 A / B / C？ | **A + C**（容器补 `LAUNCH_ACTIVITY` 的 `lastLaunch*`；探针改走 stub 路径） |
| 2 | `ContainerEvidence` 的 slot 改用 `VirtualCallerResolver`？ | ✅ 是（加一个 `fun currentSlot(): Int`） |
| 3 | `container-evidence` 时机按 C 收敛？ | ✅ 是 |
