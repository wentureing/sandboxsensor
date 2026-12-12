# GuestApplicationBinder（core/virtualization/guestapp/GuestApplicationBinder.kt）

> V-4 从 `VirtualApplicationManager` 拆出（2026-12-12），承载原文件的
> `bindApplication` / `bindViaFrameworkLoadedApk` 与 9 个私有步骤。

## 职责

**负责**：guest 进程里的 **bind 编排** —— 镜像 `ActivityThread.handleBindApplication()` 的步骤顺序，含两条路径（framework `LoadedApk.makeApplication` / legacy 反射装配）与 bind 之后的诊断装配、路径重定向注册、dataDir 注入、watchdog。

**不负责**：造 `Application` 与 attach 细节（`GuestApplicationCreator`）、记录登记与生命周期派发（`ApplicationRegistry`）、这些步骤的**触发时机**的上游（`VirtualEngine` 决定何时 fork / 何时 bind）。

## 函数

| 签名 | 作用 | 前提 / 副作用 |
| --- | --- | --- |
| `bindApplication(instanceId, packageName, applicationClassName, apkPath, classLoader, virtualContext, providerNames, providerAuthorities, providerMetaData, frameworkLoadedApk): Application?` | bind 主流程：已绑定则复用 → framework 路径 → legacy 路径 | 进入即 `DebugFlags.init(virtualContext)` + `GuestBreadcrumb.begin`；任何异常 → 记 breadcrumb + `registry.remove` + 返回 `null` |
| `bindViaFrameworkLoadedApk(...)`（private） | 用 guest 的 framework `LoadedApk` 让框架自己 `makeApplication` | 失败返回 `null`，主流程落到 legacy；**先**把 `LoadedApk.mPackageName` 改成宿主包名 |
| `registerBreadcrumbCallbacks(app)`（private） | 装诊断与生命周期回调 | 委托 `startup/GuestDiagnosticsRegistration.kt`，并把 `registry.getByApplication` 作为反查入口 |
| `scheduleGuestStackDumps` / `scheduleHijackTrace`（private） | 栈转储 / 壳追踪的延时采样 | 委托 `diag/dump/GuestStackDumps.kt`、`diag/trace/HijackTrace.kt` |
| `registerGuestRedirections(app, instanceId, guestPkg)`（private） | 在 guest 进程注册本实例的路径重定向 + 库级白名单 + 诊断前缀 | 开关 `debug.nextvm.guestRedirect`；同时把 `lib-allow.json` 落进 guest `files/` 供探针 H2 比对 |
| `patchFrameworkDataDir(app, guestPkg)`（private） | 把 LoadedApk 的 `dataDir`/`mDataDir` 注入为合成路径 | 开关 `debug.nextvm.webviewDataDirFake`；白名单目前只有 `com.sandbox.probe` |
| `addToAllApplications(app, instanceId)`（private） | legacy 路径把 guest Application 补进 `ActivityThread.mAllApplications` | 框架路径不需要（AOSP 已 add） |
| `patchActivityThreadApplication(app, instanceId, packageName)`（private） | 让 `currentApplication()` 返回 guest，并把 `mBase` 换成 `VirtualContext` | 必须早于 `registerBreadcrumbCallbacks`（WebViewWarmup 会固化 context） |
| `swapInStockInstrumentation` / `restoreInstrumentation`（private） | v35 实验：bind 早期窗口换成 stock `Instrumentation` | `STOCK_INIT_ENABLED=false`（v36 起默认关）；只对 `com.sinovatech.unicom.ui` 生效 |
| `startWatchdog()`（private） | v130 主线程卡顿采样（>3s 打一次栈，最多 20 次） | 每进程只启动一次；只读观测，不改 guest 行为 |
| `loadedApkWitness(loadedApk)`（file-private） | v52 诊断：LoadedApk 身份摘要 | 永不抛 |

## 偏差登记

| 偏差 | 为什么 | 类型 | 观测 |
| --- | --- | --- | --- |
| `applications[instanceId]` → `registry.get(instanceId)`、`applications[instanceId] = record` → `registry.put(record)`、`applications.remove(...)` → `registry.remove(...)` | 登记表搬到 `ApplicationRegistry`（V-4 目标） | 结构性偏差（等价） | `check-refactor-equivalence` 反向还原后逐字相同 |
| `existing.state != ApplicationState.TERMINATED` → `ApplicationRegistry.isReusable(existing.state)` | 判据要跨类复用 | 结构性偏差（等价） | 同上 + `ApplicationRegistryTest.R1/R2` |
| `existingRecord = { applications.values.firstOrNull { ... } }` → `{ registry.getByApplication(target) }` | 反查动作归 registry | 结构性偏差（等价） | 同上 |
| `initContentProviders(...)` / `createApplication(...)` / `attachBaseContext(...)` / `callApplicationOnCreate(...)` / `buildApplicationInfo(...)` / `patchLoadedApkApplication(...)` / `disableCheckJniForGuest()` 前加 `creator.` | 这些动作搬到 `GuestApplicationCreator` | 结构性偏差（等价） | 同上 |
| 全限定名（`com.nextvm.core.common.DebugFlags` 等）改为 import 短名 | 原文件是把 import 全删后靠 FQN 调用，迁移时统一成 import | 中性偏差 | 归一化折叠 FQN 后逐字相同 |
| v35 / v52 / v130 的历史长注释原样保留 | 这些注释承载"为什么默认关""为什么绑这个包名"的实测结论，删掉会丢失依据（规则 18.2：不为了好看妥协） | 中性偏差 | — |

## 约束与坑

1. **顺序是契约**：`patchActivityThreadApplication` + `registerGuestRedirections` + `ensureAppDirsReady` + `patchFrameworkDataDir` 都必须在 `registerBreadcrumbCallbacks` **之前**（那里会 `WebViewWarmup` 预热 `WebViewFactory`，context 一旦被 provider 拿到就固化）。两条路径（framework / legacy）都是这个顺序，改动时两处一起改。
2. **framework 路径失败必须能落回 legacy**：`bindViaFrameworkLoadedApk` 返回 `null` 时**不要**提前 `return`，要让控制流走到 legacy 段；它自己已经 `registry.remove` 过，legacy 段会重新 `put`。
3. **`mPackageName` 先改成宿主**：这关系到系统面身份（`AppOpsManager.checkPackage`），改成 guest 会 `SecurityException`。见 `架构-进程名与包名身份模型`。
4. **`swapInStockInstrumentation` 只对联通包生效且默认关**：它是已结论的判别实验（v34/v35 都证伪），不要顺手打开。
5. **watchdog 线程是 daemon 且只启一次**：`watchdogStarted` 是实例字段，拆类后它跟着 binder 走（门面持有一个 binder 实例），语义不变。
6. **本类不含 ContentProvider / `onCreate` 的实现**：那些在 `GuestApplicationCreator`，这里只负责"什么时候调"。
