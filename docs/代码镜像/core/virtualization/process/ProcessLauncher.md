# ProcessLauncher（代码镜像）

> 路径：`core/virtualization/src/main/java/com/nextvm/core/virtualization/process/ProcessLauncher.kt`
> 核实基准：容器 `baseline-v150` @ P1-2 / 2026-12-11
> 上游计划：`docs/计划/README.md` §1.0 **P1-2**、`计划-第二阶段` §10.2（句柄模型）

## 职责

**start/stop 的唯一入口契约**：外部只拿 [LaunchHandle]，不接触 `SlotTable` / `StubRegistry` / 租约。
配套三个类型：`LaunchHandle`（句柄）、`LaunchRequest`（外部语义的启动请求）、`StopScope`（停止粒度）。

**不负责**：

- 不实现槽位分配 / stub 选择 / 进程拉起（真实实现在 Phase 3 接线，见 P3-3）；
- 不做权限/身份判定；
- **当前未接线**：生产路径 0 引用。

## 函数

| 签名 | 作用 | 关键点 |
| --- | --- | --- |
| `start(LaunchRequest): LaunchHandle?` | 启动并返回句柄 | 失败返回 **null 不抛**；`forceNewSession=false` 时允许复用既有句柄 |
| `stop(LaunchHandle, StopScope): Boolean` | 按句柄停止 | 未知句柄返回 **false（幂等）**；`WINDOW` 只关窗口、句柄仍有效 |
| `handleOf(instanceId): LaunchHandle?` | 查询活句柄 | **无副作用**（读操作，不触发回收） |

| 类型 | 字段 / 取值 | 说明 |
| --- | --- | --- |
| `LaunchHandle` | `instanceId` / `slot` / `stubClass` / `taskId` | `slot` 是内部细节，外部**只当 token 传回** |
| `LaunchRequest` | `instanceId` / `packageName` / `activityName?` / `forceNewSession` / `launchMode` | **不含 slot/stub/租约** —— 让"分配"留在内部 |
| `StopScope` | `WINDOW` / `INSTANCE` / `SLOT` | 对应现有 L1/L2/L3 三层（`closeWindow` / `stopApp` / `closeSlot`） |

## 偏差登记

| 偏差 | 内容 | 判定 | 观测 |
| --- | --- | --- | --- |
| **未接线** | 生产路径 0 引用；真实现未写 | **临时**（P3-3） | `grep ProcessLauncher` 只命中本文件与测试 |
| **`LaunchRequest` 与 `LaunchInput` 并存** | `LaunchInput` 是内部决策输入（含 lease/status/stubCandidates）；`LaunchRequest` 是外部语义 | 必要偏差（两者职责不同，不合并） | — |
| **句柄暴露 `slot`** | 为了停止时能定位；但**外部不应读它** | 中性（用 KDoc 约束） | 后续可改为 `stubClass` 派生 |

## 约束与坑

1. **`stop` 的幂等**：未知句柄返回 false，不抛 —— 调用方（CmdReceiver/UI）不需要 try/catch。
2. **`WINDOW` 与 `INSTANCE` 的区别不是粒度，是意图**：WINDOW 关窗口后**句柄仍有效**（下次 `start` 复用）；INSTANCE 才清句柄（等价 `stopApp`）。
3. **`forceNewSession`** 对应"长按新开"：同一实例借新 stub、开新窗口；句柄不同但 `instanceId` 相同。
4. **契约测试基线**：`ProcessLauncherTest` L1–L5（纯 JVM，测试内 `FakeLauncher`）；改契约必须先跑它。
5. **接线时（P3-3）**：`VirtualEngine.launchApp` / `stopApp` 改为**委托** launcher；`SlotStateFacade` 负责状态，`ProcessLauncher` 负责动作，两者不互相调用（避免环）。
