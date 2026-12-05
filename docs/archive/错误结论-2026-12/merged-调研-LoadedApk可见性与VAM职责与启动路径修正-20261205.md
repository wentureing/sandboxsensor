# 调研：`LoadedApk.mPackageName` 的可见性 + VAM 设计目的 + "非 stub 路径"说法的修正（2026-12-05）

- 触发：用户三问 ① `LoadedApk.mPackageName` 对 guest 是否可见 ② VAM 的设计目的/当前功能/未接入项 ③ "非 stub 路径"是否重要、要不要让 stub 成为默认主路径
- **重要修正**：`LAUNCH_ACTIVITY` **确实走 stub 路径**（见 §三），此前"非 stub 路径"的说法**不成立**

## 一、`LoadedApk.mPackageName` 对 guest **可见**（已知检测面）

### 1.1 三条读取路径

| 路径 | 是否被容器改写 | guest 看到的 |
| --- | --- | --- |
| `context.getPackageName()`（走 `ContextWrapper`→`VirtualContext`） | ✅ 被 `VirtualContext` 覆盖 | **guest 包名** |
| `application.getPackageName()`（同上） | ✅ | **guest 包名** |
| **反射 `ContextImpl.mPackageInfo.mPackageName`**（即 `LoadedApk`） | ❌ **不改写**（故意的） | **`com.nextvm.app`（宿主）** |

`LoadedApkApplicationPatch` 的镜像文档已经记录了这个设计：

> **这是"给绕过 ContextWrapper 的代码兜底"**：框架内部直接 `ContextImpl.getApplicationContext()`
> 时返回的是 `LoadedApk.getApplication()`，不打这个补丁就会拿到**宿主** Application。

**⇒ `LoadedApk.mPackageName` 是一个"穿透层"**：只要 guest 代码反射到 `LoadedApk`，就能看到宿主身份。

### 1.2 为什么不能改

`架构-进程名与包名身份模型.md` §一 硬约束 1：

> 系统面身份**必须**保持宿主（否则 AppOps `checkPackage` 会 SecurityException）。

**⇒ 这是"必要偏差"**（不是 bug）：框架/系统用它做包归属校验，改成 guest 会让 `addView`、`setTheme`、
`bindService` 等系统调用被拒（历史上有实证：`v149` 的 `fillLegacySignatures` 注释也提到过这类）。

### 1.3 影响：这是一个**可检测面**，不是功能缺陷

| 检测手段 | 可行性 | 说明 |
| --- | --- | --- |
| 反射 `LoadedApk.mPackageName` | **容易** | 两次反射即可（`ActivityThread.mBoundApplication.info.mPackageName`） |
| 对比 `getPackageName()` 与 `getApplicationInfo().packageName` | 难 | 后者容器有改写（`VirtualContext.getApplicationInfo` 返回副本） |
| 读 `ActivityThread.mBoundApplication.processName` | 难 | 被 `rewriteBoundProcessName` 改写 |

**建议**：在"改机讨论"文档里登记这个检测面；若将来要消除，只能走
"给 `LoadedApk` 做动态代理"（风险高，会让框架自身调用也看到 guest 包名 → 破坏系统面）。

## 二、VAM（`VirtualApplicationManager`）的设计目的、当前功能、未接入项

### 2.1 设计目的（文档依据）

`架构-两条bind路径的由来.md` §二 引上游 `40d5f88` 原文：

> framework 分支用 `ContextImpl.createAppContext(loadedApk)` + `LoadedApk.makeApplication()` 实例化并 attach
> guest Application —— **取代 legacy 路径**（反射创建 Application 再 attach 到"宿主 LoadedApk + 打补丁字段"的 VirtualContext）。
> 失败回退 legacy。

三条动机：
1. **消除"合成对象图"**（legacy 的 Application 是反射造的，属可检测面）
2. **让加固壳的 stub Application 真的跑起来**（`ApplicationInfo.className` 必须来自安装解析）
3. **两条路径并存**（framework 为主、legacy 为 fallback，`DebugFlags.FRAMEWORK_BIND` 可强制 legacy）

**⇒ VAM 的职责是"guest Application 的装配与绑定编排"**：把 `LoadedApk` / `ContextImpl` / guest CL /
guest Application / guest PM 记录串起来，让 guest 的 Application 像真实安装一样跑起来。

### 2.2 当前实现的功能（按 bind 步骤）

| 阶段 | 做什么 |
| --- | --- |
| 前置 | `setupLibAllow`（G3 下发）、`disableCheckJniForGuest`、`swapInStockInstrumentation` |
| **framework 路径** | `ContextImpl.createAppContext(loadedApk)` → patch `LoadedApk.mPackageName`=宿主 → `makeApplication()` → `patchFrameworkDataDir` → `registerBreadcrumbCallbacks` → `ContainerEvidence.writeOnce` |
| legacy 路径 | 反射 `new` Application → `attachBaseContext(VirtualContext)` → `LoadedApkApplicationPatch` → 同样收尾 |
| 公共收尾 | `scheduleGuestStackDumps` / `scheduleHijackTrace` / `GuestBindBackgroundTasks` |

### 2.3 未接入项（明确清单）

| 项 | 状态 | 为什么 |
| --- | --- | --- |
| **`VirtualProcessManager`** | ❌ **未注入** | VAM 构造只有 `resourceManager` + `sandboxManager`；slot 查询因此没有可靠通道（`ContainerEvidence` 只能从进程名解析 → 必然 `-1`） |
| **`VirtualCallerResolver.processSlot()`** | ⚠️ private | `isGuestProcess()` / `currentInstanceId()` 是公开的，但拿不到具体 slot 值 |
| **`pendingContextWraps`（map）** | ⚠️ **有但未用于 preCreate 的 instanceId 解析** | `onActivityPreCreate` 用的是单值 `lastLaunch*`（L1389-1391），而 `handleLaunchActivityItem` 往 map 里写（L694）—— **两套记账方式**，单值那个在多 Activity 场景会被覆盖 |
| `ContainerEvidence` 的 slot | ❌ 未接线 | 同上 |

**⇒ 结论**：VAM 的"Application 装配"是完整的；**"Activity 侧的 context 装配"依赖 `ActivityThreadHook`，
而那里用了单值 `lastLaunch*` + 早退（L1467），两者叠加造成了 v198 的 `identityReady=false`。**

## 三、**修正**：`LAUNCH_ACTIVITY` 走的**就是 stub 路径**

### 3.1 代码证据

```
CmdReceiver:  ACTION_LAUNCH_ACTIVITY → engine.launchAppByPackage(pkg, activity)
  → VirtualEngine.launchAppByPackage → launch(instanceId, activityName)
     → L784: serviceManager.activityManager.startActivity(..., stubClassName = stubClass, ...)
     → L828: context.startActivity(intent)      // intent 指向 stub 组件
```

**⇒ `LAUNCH_ACTIVITY` 与 `LAUNCH` 走同一条路径**，只是多了 `activityName` 参数（L658）。

### 3.2 那为什么探针的 `preCreate` 解析失败

**不是"非 stub 路径"**，而是以下两者之一（**待实测**）：

| 假设 | 验证方法 |
| --- | --- |
| **H1**：`handleLaunchActivityItem` 拦截到了、`lastLaunch*` 也设置了，但 `preCreate` 执行时已被 `L1581` 的清空逻辑置空（同一方法的后段 `lastLaunchInstanceId = null`，若 launch 与 preCreate 不在同一次调用里就会读到 null） | 看 `Timber` 的 "Intercepted stub launch → swapping to ..." 与 `preCreate` 的先后 |
| **H2**：`handleLaunchActivityItem` 的 stub 匹配失败（`intent.getStringExtra(TARGET_PACKAGE)` 为 null）→ 直接 `return false` → `lastLaunch*` 从未设置 | 看有无 "Intercepted stub launch" 日志 |

**⇒ 之前的"A 方案（让 LAUNCH_ACTIVITY 设置 lastLaunch*）"前提错了**：它本来就会设置。
真正的修复应该是：
- **改用 `pendingContextWraps`（map）解析**，而不是单值 `lastLaunch*`
- 或者把 `lastLaunch*` 的清空时机移到 `preCreate` 之后（它现在在 `onActivityPreCreate` 内部末尾清空，逻辑上没问题，但要确认跨 Activity 时不被覆盖）

## 四、"要不要让 stub 成为默认的主要路径"

**答：它已经是。**

| 场景 | 走的路径 |
| --- | --- |
| 容器 UI 点击启动 | `engine.launch` → stub ✓ |
| `CmdReceiver LAUNCH` | 同上 ✓ |
| `CmdReceiver LAUNCH_ACTIVITY` | 同上 ✓（只是多了 activityName） |
| **探针的 `ProbeActivity`** | 同上 ✓ |

**所以"让 stub 成为主路径"不是待办，而是现状。** 问题在 stub 之后的"Activity context 装配"，
不在启动方式。

## 五、修正后的待办

| # | 事项 | 说明 |
| --- | --- | --- |
| 1 | **查 H1/H2**（stub 拦截是否发生、`lastLaunch*` 何时被清） | 决定修复方式 |
| 2 | `onActivityPreCreate` 改用 `pendingContextWraps` 解析 instanceId | 更可靠（map 不会被覆盖） |
| 3 | `ContainerEvidence` 的 slot 改 `VirtualCallerResolver`（需加 `fun currentSlot(): Int`） | 消除 `slot=-1` |
| 4 | `container-evidence` 时机按 C（指向 `debug-trace.log` 的 `hook stats`） | 零额外写盘 |
| 5 | 在改机讨论里登记 `LoadedApk.mPackageName` 检测面 | 已知、必要偏差 |

**用户已批准 A+C**，但按本文 §三，A 的形态要改成"改用 map 解析"。
