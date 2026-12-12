# VirtualApplicationManager（core/virtualization/guestapp/VirtualApplicationManager.kt）

> 最近变更：**2026-12-12 — V-4**：实现拆成 `guestapp/` 三个类，本文件只剩门面（1342 → 118 行）。
> 契约（构造签名 + public API）保持，`core:virtualization` 内的调用点无需改动。

## 职责

**负责**：guest Application 生命周期的**门面与装配点** —— 持有 `ApplicationRegistry` / `GuestApplicationCreator` / `GuestApplicationBinder`，把 public API 转发给它们。

**不负责**：bind 的步骤顺序（`GuestApplicationBinder`）、`Application` 的创建与 attach（`GuestApplicationCreator`）、记录表与生命周期派发（`ApplicationRegistry`）。

## 函数

| 签名 | 作用 | 转发到 |
| --- | --- | --- |
| `initialize(context)` | 幂等初始化（只打一行日志） | — |
| `bindApplication(instanceId, packageName, applicationClassName, apkPath, classLoader, virtualContext, providerNames, providerAuthorities, providerMetaData, frameworkLoadedApk): Application?` | 镜像 `ActivityThread.handleBindApplication()` | `GuestApplicationBinder.bindApplication` |
| `terminateApplication(instanceId)` | 终止（provider.shutdown → onTerminate → 注销） | `ApplicationRegistry.terminate` |
| `onConfigurationChanged` / `onLowMemory` / `onTrimMemory` | 生命周期派发 | `ApplicationRegistry` 同名方法 |
| `getApplication` / `getApplicationRecord` / `isApplicationRunning` / `getRunningInstanceIds` / `getRunningCount` | 查询 | `ApplicationRegistry` |
| `terminateAll()` | 全量终止 | `ApplicationRegistry.terminateAll` |

## 偏差登记

| 偏差 | 为什么 | 类型 | 观测 |
| --- | --- | --- | --- |
| 删掉 `private lateinit var appContext` | 原实现只在 `initialize` 里赋值、**从未被读取**（0 处读取） | 中性偏差（等价） | `detekt-deadcode`（此前就该报）；grep 确认 0 处读 |
| 删掉 `createApplication` / `initContentProviders` 两个 public 转发 | 搬到 `GuestApplicationCreator` 且收为 `internal`；全仓库 0 处外部调用 | 结构性偏差（等价，API 面收窄） | `check-imports` 通过 |
| `ApplicationRecord` / `ApplicationState` 移到 `guestapp/ApplicationRecord.kt` | 三个新类都要用；嵌套类型让外部写 `VirtualApplicationManager.ApplicationRecord` | 结构性偏差（等价） | 两处 import 已改（`GuestDiagnosticsRegistration` / `PluginProbes`） |
| 构造参数不再存为 `private val`（直接传给 binder） | 门面不再自己做装配动作，留着字段只会诱导"再往里塞逻辑"（规则 24） | 中性偏差 | — |

## 约束与坑

1. **门面只做转发**：新增逻辑要放进 `guestapp/` 对应类（bind 顺序 → binder，实例装配 → creator，状态 → registry），门面不再涨行数（规则 24）。
2. **`@Singleton` + `@Inject` 必须留着**：`AppModule.provideVirtualApplicationManager` 手工 `new`（三参构造），`VirtualEngine` 也注入它 —— 构造签名是跨模块契约。
3. **`initialize` 的 `context` 参数现在不再保存**：调用方仍传（`NextVmApplication` 初始化链），签名不动。
4. **别把 `ApplicationRegistry` 暴露出去**：外部要查记录走 `getApplicationRecord`，否则会出现"绕过门面直接改 state"的第二条路径。
