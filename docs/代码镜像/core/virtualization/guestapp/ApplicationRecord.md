# ApplicationRecord / ApplicationState（core/virtualization/guestapp/ApplicationRecord.kt）

## 职责

**负责**：一个活着的 guest `Application` 的**数据形状** —— 实例 id、包名、`Application`、类加载器、provider 列表、装配阶段。

**不负责**：记录的存储与派发（`ApplicationRegistry`）、装配动作（`GuestApplicationBinder` / `GuestApplicationCreator`）。

## 函数

本文件只有声明，没有函数。

| 声明 | 说明 |
| --- | --- |
| `ApplicationRecord(instanceId, packageName, application, classLoader, applicationClassName, contentProviders, startTime, state)` | `data class`；`contentProviders` 可变（装配过程往里加），`state` 可变（阶段推进） |
| `ApplicationState.CREATED / ATTACHED / PROVIDERS_INSTALLED / RUNNING / TERMINATED` | 装配阶段；`TERMINATED` 之后同 instanceId 可重新 bind |

## 偏差登记

| 偏差 | 为什么 | 类型 | 观测 |
| --- | --- | --- | --- |
| 从 `VirtualApplicationManager` 的**嵌套类**提升为**顶层类** | V-4 拆分后有三个类要用这个类型；嵌套写法逼外部写 `VirtualApplicationManager.ApplicationRecord`，且 `check-imports` 曾把这种写法判为错误 | 结构性偏差（等价） | `check-imports.mjs` 通过；两处外部 import 已改 |

## 约束与坑

1. **`startTime` 是构造时刻**（`System.currentTimeMillis()`），不是 `Application.onCreate` 时刻 —— 目前无人读，别当启动耗时用。
2. **`state` 是唯一进度源**：判断"能不能复用"只允许走 `ApplicationRegistry.isReusable`，不要自己比 `state`。
3. 字段都是 `val` 除了 `contentProviders` / `state`，加字段前先问"这是不是该进 registry"。
