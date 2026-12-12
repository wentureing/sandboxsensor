# ApplicationRegistry（core/virtualization/guestapp/ApplicationRegistry.kt）

> V-4 从 `VirtualApplicationManager` 拆出（2026-12-12）。原实现是门面里的
> `private val applications = ConcurrentHashMap<String, ApplicationRecord>()` + 6 个查询 +
> 4 个生命周期方法与 `terminateAll`。

## 职责

**负责**：`instanceId → ApplicationRecord` 的**唯一登记表**，以及登记记录上的**生命周期派发**（终止 / 配置变更 / 低内存 / trim）。

**不负责**：装配（`GuestApplicationBinder` / `GuestApplicationCreator` 负责）、`Application` 实例的创建与 attach、阶段推进的时机（由 binder 决定何时把 `state` 推到哪个值）。

## 函数

| 签名 | 作用 | 前提 / 副作用 |
| --- | --- | --- |
| `isReusable(state): Boolean`（companion，internal） | bind 入口判据：`state != TERMINATED` | 纯函数；`ApplicationRegistryTest.R1/R2` 固定 |
| `isRunning(state): Boolean`（companion，internal） | 生命周期派发判据：`state == RUNNING` | 纯函数；`ApplicationRegistryTest.R3/R4` 固定 |
| `get(instanceId): ApplicationRecord?` | 取记录 | — |
| `getByApplication(app): ApplicationRecord?` | 按 `Application` 实例反查（身份比较 `===`） | 供 `GuestDiagnosticsRegistration.existingRecord` 用 |
| `put(record)` | 登记（键取 `record.instanceId`） | 已存在则覆盖（原实现同） |
| `remove(instanceId): ApplicationRecord?` | 注销 | bind 失败路径用它回滚 |
| `size()` / `instanceIds()` | 计数 / 键快照（`instanceIds` 返回 `List`，便于边遍历边删） | — |
| `runningInstanceIds(): Set<String>` / `runningCount(): Int` | 只数 `RUNNING` | 与原 `getRunningInstanceIds` / `getRunningCount` 等价 |
| `terminate(instanceId)` | provider.shutdown → `Application.onTerminate()` → `state=TERMINATED` → `finally` 注销 | 任何异常只记日志不抛；记录不存在只 `w` 一行 |
| `onConfigurationChanged(instanceId, config)` | 转发给 `Application` | 非 `RUNNING` 直接返回 |
| `onLowMemory(instanceId)` / `onTrimMemory(instanceId, level)` | 同上 | 同上 |
| `terminateAll()` | 逐个 `terminate` | 先取键快照再遍历 |

## 偏差登记

| 偏差 | 为什么 | 类型 | 观测 |
| --- | --- | --- | --- |
| 三个阶段判据抽成 `isReusable` / `isRunning` | 原实现里 `state != TERMINATED` 出现 1 次、`state == RUNNING` 出现 4 次；拆文件后要跨类用，内联会变成两份 | 结构性偏差（等价） | `ApplicationRegistryTest` R1–R4；`check-refactor-equivalence` 反向还原后逐字相同 |
| `getRunningInstanceIds` / `getRunningCount` 改名 `runningInstanceIds` / `runningCount` | 门面里已无 `get` 前缀的必要（不再实现查询接口），沿用会读成"取某个 getter" | 中性偏差 | 无外部调用者（`grep` 全仓库 0 处） |
| `terminateAll` 不再先 `val instanceIds = applications.keys.toList()`，改用 `instanceIds()` | 同一动作，抽成方法后 `instanceIds()` 就是 `keys.toList()` | 结构性偏差（等价） | 同上 |
| 字段名 `applications` 保持 | 是"记录表"的本名；改名会让 `terminate` 等函数体的 diff 失去可比性 | 中性偏差 | — |

## 约束与坑

1. **`terminate` 必须先 provider.shutdown 再 `onTerminate`**：反过来会让 provider 在 `Application.onTerminate` 之后被销毁，AndroidX Startup / WorkManager 会先收到"Application 已死"。
2. **`terminate` 的 `finally` 一定注销**，即使 `onTerminate` 抛异常 —— 否则同 instanceId 再也 bind 不回来（`isReusable` 判 `TERMINATED` 只在 `state` 真被写到时成立）。
3. **`ConcurrentHashMap` 是刻意的**：bind 在 guest 进程的 `handleBindApplication` 线程，查询可能来自任何线程；不要换成 `HashMap`。
4. **纯 JVM 可测面只有两个 companion 判据**：`ApplicationRecord` 含 `Application` 字段，模块单测不引 Robolectric（`build.gradle.kts` 明示"纯 JVM 单测"），所以 map 增删与生命周期派发没有单测 —— 靠真机 `bind complete` / `onTerminate` 日志验证。
5. **本文件不写日志之外的诊断**：不要在这里加 `GuestBreadcrumb`（breadcrumb 属于 bind 链，`registerGuestRedirections` 等已在写入）。
