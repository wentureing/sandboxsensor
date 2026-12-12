# GuestApplicationCreator（core/virtualization/guestapp/GuestApplicationCreator.kt）

> V-4 从 `VirtualApplicationManager` 拆出（2026-12-12），对应原文件的
> `createApplication` / `attachBaseContext` / `disableCheckJniForGuest` /
> `buildApplicationInfo` / `initContentProviders` / `callApplicationOnCreate`
> 与 4 个单行委托（packer 修正、路径注入、LoadedApk 补丁）。

## 职责

**负责**：**造一个可用的 guest `Application`** —— 反射实例化、`attachBaseContext`、ContentProvider 安装、`onCreate` 调用，以及 attach 前必须做的三件事（关 CheckJNI、壳字段修正、`Runtime.load0` caller 修正）。

**不负责**：何时调用这些步骤（`GuestApplicationBinder` 决定顺序）、记录登记（`ApplicationRegistry`）、bind 之后的重定向注册 / 诊断装配（binder）。

## 函数

| 签名 | 作用 | 前提 / 副作用 |
| --- | --- | --- |
| `createApplication(instanceId, packageName, applicationClassName, classLoader, virtualContext, appInfo): Application?` | 用 guest ClassLoader 反射 new；类名 `null` 回退 `android.app.Application` | 失败返回 `null`（不抛）；`instanceId` / `virtualContext` / `appInfo` 当前未用，保留是为不改调用点 |
| `attachBaseContext(application, virtualContext)` | `Application.attach(context)` → `attachBaseContext` → 直接写 `mBase`，逐级降级 | 内部先 `injectGuestPathsIntoLoadedApk`；全失败抛 `RuntimeException` |
| `disableCheckJniForGuest()` | API < 35 时关 CheckJNI | 反射 `dalvik.system.VMRuntime`；API ≥ 35 直接跳过（方法已不存在） |
| `initContentProviders(instanceId, providers, authorities, classLoader, virtualContext, application, providerMetaData)` | 装 ContentProvider（必须在 `onCreate` 之前） | 通过 `registry.get(instanceId)?.contentProviders` 把已装实例挂到记录上 |
| `callApplicationOnCreate(application)` | `Instrumentation.callApplicationOnCreate` 的等价物 | Shizuku provider 的 `SecurityException` 会被吞，见 `startup/ApplicationOnCreateInvoker.kt` |
| `buildApplicationInfo(packageName, apkPath, virtualContext)` | guest 的 `ApplicationInfo` | 委托 `startup/ApplicationInfoFactory.kt` |
| `patchLoadedApkApplication(virtualContext, guestApplication)` | 让 `ContextImpl.getApplicationContext()` 返回 guest | 委托 `startup/LoadedApkApplicationPatch.kt` |
| `patchJiaguStubBeforeAttach` / `installRuntimeLoadCallerFix`（private） | 壳（Jiagu/SecNeo）attach 前修正 | 委托 `startup/PackerAttachFixes.kt` |
| `injectGuestPathsIntoLoadedApk`（private） | 把 guest 路径写进宿主 LoadedApk | 委托 `startup/GuestLoadedApkPathInjection.kt` |

## 偏差登记

| 偏差 | 为什么 | 类型 | 观测 |
| --- | --- | --- | --- |
| `createApplication` / `initContentProviders` 从 `public` 收为 `internal` | 原门面里它们是 public，但全仓库 **0 处外部调用**（只有 binder 用）；拆文件后继续 public 会让"谁在用"更难判 | 结构性偏差（等价，API 面收窄） | `check-imports` 通过；`VirtualEngine` / `AppModule` 只用门面 |
| `disableCheckJniForGuest` 收为 `internal` 且由 binder 通过 `creator.` 调用 | framework 路径也要用它，但归属仍是"准备 guest 进程"，放 creator 比复制一份好 | 结构性偏差（等价） | `check-refactor-equivalence` 反向还原后逐字相同 |
| 构造参数只有 `registry` | 本类不需要 `nativeHookBridge` / `sandboxManager` / `resourceManager`（资源注入在 binder 的 framework 路径里做） | 中性偏差 | — |

## 约束与坑

1. **`attachBaseContext` 的三步 FIX 顺序不可调换**：路径注入 → 关 CheckJNI → 壳修正。壳 stub 读 native 库路径，必须在 `attach` 之前。
2. **`initContentProviders` 必须在 `callApplicationOnCreate` 之前**（AOSP `installContentProviders` 早于 `callApplicationOnCreate`）；AndroidX Startup / WorkManager / Firebase 靠这个顺序初始化。
3. **`createApplication` 未使用的三个参数不要删**：`bindApplication` 用命名参数调用，删了要改签名且和 AOSP 的调用形状脱节。
4. **`disableCheckJniForGuest` 在 API ≥ 35 是空操作**：`VMRuntime.setCheckJni` 已移除，真正的修复是 native `Runtime.nativeLoad` hook（`NativeHookBridge.hookRuntimeNativeLoad`）。
5. **本类不登记记录**：`registry.put` 由 binder 做，因为登记时机要与 framework/legacy 两条路径的阶段推进对齐。
