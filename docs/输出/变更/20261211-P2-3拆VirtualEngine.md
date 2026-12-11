# 变更：P2-3 拆 `VirtualEngine`（4 块，两批提交）

- 日期：2026-12-11
- 上游计划：`docs/计划/README.md` §1.0 **P2-3**
- 前置：P2-1 已把状态读写收进 `SlotStateFacade`（门面 3 012 行）
- 用户口径：**一次两块提交 CI，整体完成后 `container-build` 发包**

---

## 一、目标

把 `VirtualEngine`（3 012 行 / 43 个公开函数）按**职责**拆成 4 个协作类 + 门面：

| 新类 | 职责 | 从门面搬走 |
| --- | --- | --- |
| `InstalledAppsRepository` | 安装 / 卸载 / 列表 / 查询 | `installApp`(569–746)、`uninstallApp`(1066–1145)、`loadInstalledApps`、`findApp*`、`_installedApps` |
| `SlotStateService` | 状态查询与回收（无副作用优先） | `slotStatus`(1209–1243)、`adoptOrphans`(1276–1342)、`reconcileSlots`(1423–1478) |
| `LaunchOrchestrator` | 启动 | `launchApp`(747–974)、`bringToFront`(1627–1654) |
| `StopOrchestrator` | 三层停止/清理 | `stopApp`(975–1065)、`closeWindow`(1479–1537)、`closeWindowsOf*`、`closeSlot`(1595–1625) |

**门面保留**：`initialize` 编排、`bindEngineHooks`、`hookStage/hookError`、框架 bind（`getOrCreateClassLoader` / `createFrameworkLoadedApk` / `loadedApkWitness` / `mPackagesWitness`）、`selfCheck`、`deliverFcm*`、`getGmsManager` 等。

**不搬**：框架 bind 那 320 行属于 lifecycle/startup 范畴（R1 已拆过一部分），与本次"职责分割"不同目标，避免一次动两层。

---

## 二、两批提交

### 批 1（低耦合，先做）

| 块 | 行数量级 | 依赖 |
| --- | --- | --- |
| `InstalledAppsRepository` | ~400 | `SandboxManager`、`ApkParser`、`NativeLibManager`、`serviceManager.packageManager`、`ProcessSlot` |
| `SlotStateService` | ~160 | `SlotStateFacade`、`SlotReconciler`、`SlotStatusProbe`、`processManager`、`slotLeases` |

**验收**：`module-test` 绿 + `kotlin-lint` / `check-imports` + **真机 `TASKS`/`LIST` 不变**（这两块是只读/管理路径）。

### 批 2（动作，后做）

| 块 | 行数量级 | 依赖 |
| --- | --- | --- |
| `LaunchOrchestrator` | ~260 | `LaunchPlanner`、`StubRegistry`、`SlotLeaseRegistry`、`ActivityManagerProxy`、`SandboxManager`、`SlotStateFacade` |
| `StopOrchestrator` | ~230 | `SlotLeaseRegistry`、`StubRegistry`、`GuestProcessStopper`、VAMS、`SlotStateFacade` |

**验收**：`module-test` 绿 + **真机 X1/X2/X3 + `TASKS` + golden 12/12**（动作路径）。

### 整体完成

一次 `container-build`（`ref=baseline-v150`）→ 装包 → 全量真机验收（X1/X2/X3 + 状态链 + golden）→ 发包。

---

## 三、拆分的技术约束

| # | 约束 | 说明 |
| --- | --- | --- |
| 1 | **门面委托，不复制** | 门面保留同名公开方法，内部 `return installedApps.installApp(path)`；调用方（`CmdReceiver`/UI）**零改动** |
| 2 | **共享状态只能有一份** | `runningApps` / `classLoaders` / `_installedApps` 等由**哪一块**持有必须明确；跨块通过构造注入（不复制字段） |
| 3 | **不引入新环** | `SlotStateService` 可依赖 `SlotStateFacade`，但**不得**依赖 `LaunchOrchestrator`；`Launch/Stop` 可依赖 `SlotStateFacade` 与 `InstalledAppsRepository` |
| 4 | **`@Synchronized` 语义保留** | 被搬方法的锁粒度不变（原来锁门面，现在锁新类实例；因为门面单例，等价） |
| 5 | **Konsist 断言扩展** | 加一条：`engine` 包内 `Launch*`/`Stop*` 不得依赖 `InstalledAppsRepository` 的**私有**状态（只经公开方法） |

---

## 四、风险与回退

| 风险 | 缓解 |
| --- | --- |
| 跨块共享状态复制成两份（本项目踩过"两套真相"） | 每块只持有自己的字段；共享的通过构造注入，**禁止 copy 字段** |
| `@Synchronized` 搬走后锁粒度变化 | 每块实例由门面持有（单例），锁对象从"门面"变为"块实例"，行为等价；真机 X1/X2/X3 验证 |
| `loadInstalledApps` 在 `initialize` 的 Step 16 被调用 | 门面保留调用顺序，只把实现委托出去 |
| 拆完 golden 变红 | 每批独立提交，`git revert` 即可；两批之间重采一次 golden 作过程证据 |

---

## 五、执行顺序

1. 批 1：`InstalledAppsRepository` + `SlotStateService` → 提交 → `module-test`
2. 批 1 真机：`TASKS`/`LIST`/`RECONCILE`
3. 批 2：`LaunchOrchestrator` + `StopOrchestrator` → 提交 → `module-test`
4. 批 2 真机：X1/X2/X3 + golden
5. 整体 `container-build` + 全量验收 + 发包
