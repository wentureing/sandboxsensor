# WindowCloser（代码镜像）

> 路径：`core/virtualization/src/main/java/com/nextvm/core/virtualization/engine/WindowCloser.kt`
> 核实基准：容器 `baseline-v150` @ P2-3 / 2026-12-11
> 上游计划：`docs/计划/README.md` §1.0 **P2-3 块 2-a**

## 职责

**L1 窗口关闭层**：关 task（`finishAndRemoveTask`）、归还已无 task 指向的 stub、按实例/按槽关窗口。

**不负责**：杀进程、释放槽位、清租约（那是 `stopApp` / `SlotStateService` 的职责）。

## 函数

| 签名 | 作用 | 关键点 |
| --- | --- | --- |
| `closeWindow(taskId)` | 关一个 task | 关前先记下它的 `topComponent`（关后查不到）；成功后归还该 stub |
| `releaseStubIfUnused(stub)` | 归还无 task 指向的 stub | **必须成对**：`stubRegistry.releaseStub` + `slotLeases.releaseStub` |
| `closeWindowsOfInstance(instanceId)` | 关该实例全部窗口 | 判据是 `INSTANCE_ID`（不是 slot/类名） |
| `closeWindowsOfSlot(slot)` | 按 slot 关窗口 | 先按 instanceId；清到 0 个时**退回按 taskRefs**（CONFLICT 兜底） |

## 偏差登记

| 偏差 | 内容 | 判定 | 观测 |
| --- | --- | --- | --- |
| **`closeWindowsOfInstance` / `closeWindowsOfSlot` 不再是 `VirtualEngine` 公开方法** | 调用方改为直连：门面内部 `stopApp` 用 `windowCloser.…`；`SlotStateService` 的回调绑定 `windowCloser::closeWindowsOfSlot` | **必要**（避免门面变成传声筒 — `encapsulation.mjs` 转发率从 19% 回落到 15%） | `grep fun closeWindowsOf` 在门面 = 0 |
| **`closeWindow` 仍保留在门面** | UI（`ProcessSlotsScreen`/`ProcessSlotsViewModel`）通过 `VirtualEngine` 调用 | 临时（UI 入口统一经门面；将来可注入 `WindowCloser`） | 1 个转发 |

## 约束与坑

1. **`closeWindow` 必须"先记 stub 再关"**：`finishAndRemoveTask` 之后 `SlotStatusProbe.appTasks` 就查不到该 task 的 `topComponent`。
2. **`releaseStubIfUnused` 必须成对清**：只归还 stub 不作废租约 ⇒ 租约指向一个可能被别的会话借走的 stub ⇒ 同 `taskAffinity` ⇒ AMS 折叠同一 task。
3. **`closeWindowsOfSlot` 的 fallback 不能删**：`CONFLICT` 场景下 task 的 `baseIntent` 被后来者覆盖，按 instanceId 匹配不到 → 必须退回按 `taskRefs` 清，否则残留 task 让下次 `LAUNCH` 拿到 `code=3`。
4. **只关窗口不杀进程**：`stopApp` 才是"清 AMS task → SIGKILL → 释放槽/租约/stub"。
5. **测试基线**：本类依赖 Android `ActivityManager` 与 `SlotStatusProbe`，纯 JVM 只能测"参数校验与 provider 缺省"；真机判据是 `TASKS` 变化 + `released stub=…` 打点。
