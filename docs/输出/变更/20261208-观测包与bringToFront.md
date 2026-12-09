# 20261208-观测包与 bringToFront

## 目标

1. **P2-1 观测包**：在决定"L2（`resultTo == null` 时保留 `NEW_TASK`）"之前，先看清现状 —— **只打点、不改 flags**
2. **`BRING_TO_FRONT` 底层化**：支持可选 `taskId`、返回实际切到的窗口，并接入命令与 UI

## 影响范围

| 文件 | 改动 |
| --- | --- |
| `core/binder/.../proxy/ActivityBinderWrap.kt` | 修改（`not rewritten` 路径补 8 个字段） |
| `core/virtualization/.../engine/VirtualEngine.kt` | 修改（`bringToFront` 签名与打点） |
| `app/src/main/java/com/nextvm/app/CmdReceiver.kt` | 修改（+`BRING_TO_FRONT`） |
| `feature/settings/.../ui/ProcessSlotsViewModel.kt` | 修改（`> 0` + 文案） |

## ① 观测包：一次打点看清 `computeTargetTask()` 的输入

### 为什么必须"先观测"

上一轮我依据源码断言"L2 会让 v78 场景回归"，后来**源码分析自己推翻了一次**（§十一 → §十二 的更正）。所以这一批**不碰 flags**，只让现场可读。

### 补的是哪条路径

```kotlin
if (rewritten == null) { ... }   // ← VirtualEngine 启动 guest 时走这条（cmp 已是容器 stub）
```

**这条路径此前只打印 `cmp` / `proxyPresent` / `apps`**，完全看不到 `resultTo` / `flags` —— 而它们正是 `computeTargetTask()` 的判据。

### 新增字段与 AOSP 分支的对应

| 字段 | 对应 `ActivityStarter.computeTargetTask()` |
| --- | --- |
| `resultTo=null` + `newTask=true` | ① `return null` ⇒ **新建 task** ⇒ `START_SUCCESS` |
| `resultTo=true` | ② `mSourceRecord.getTask()` ⇒ **复用源 task** ⇒ 可能 `START_DELIVERED_TO_TOP(3)` |
| `newTask=false` | ③ 走 else ⇒ `top != null` 时复用 ⇒ 也可能 `code=3` |

另带 `singleTop` / `clearTop` / `requestCode` / `slot` / `instance` 便于溯源。

## ② `BRING_TO_FRONT`：底层 → 命令 → UI

### 底层

```diff
-fun bringToFront(instanceId: String): Boolean
+fun bringToFront(instanceId: String, taskId: Int = 0): Int   // 返回实际切到的 taskId，0=失败
```

- **`taskId = 0`** ⇒ 取该实例**第一个**窗口（行为不变：`st.taskId` 就是 `SlotReconciler` 取到的第一个）
- **`taskId > 0`** ⇒ 精确切指定窗口
- **打点补** `candidates=[…] requested=N`

**多窗口精确选择**（按 `TaskInfo.lastActiveTime` 挑最近活动的）**本轮明确不做**，排在"多任务适配"（计划 §13.2 P3）。

### 命令

```powershell
adb shell am broadcast -n com.nextvm.app/.CmdReceiver \
  -a com.nextvm.cmd.BRING_TO_FRONT --es instance <id> [--ei taskId N]
```
打点：`cmd-bring-to-front instance=... requested=N front=M`

### UI

```kotlin
act("Brought instance to front") { engine.bringToFront(id) > 0 }
```
文案 `Brought slot to front` → **`Brought instance to front`**（切的是实例的窗口，不是槽）。

## 风险

| 风险 | 说明 | 缓解 |
| --- | --- | --- |
| **观测包改变日志格式** | `start seen, not rewritten` 这行多了 8 个字段 | 只有人读，无机器解析依赖（探针不解析这条） |
| **`bringToFront` 返回类型变化** | `Boolean` → `Int`，编译期强制所有调用点改 | 3 处调用点已全部改并校验 |
| **`taskId` 默认仍是第一个** | 多窗口时可能切的不是用户预期窗口 | **这是已知限制且已标注**；精确选择排在多任务适配 |

## 回退方案

```powershell
git -C _ref/ShitJumpingVM revert 8b2ca59 38c305f
```

## 验证方法

```powershell
node tools/lint/kotlin-lint.mjs _ref/ShitJumpingVM/core/binder/src/main/java/com/nextvm/core/binder/proxy
node tools/lint/check-imports.mjs _ref/ShitJumpingVM/core _ref/ShitJumpingVM/app _ref/ShitJumpingVM/feature
```

### 观测包怎么采（三个场景）

```powershell
# 场景 1：容器启动（应当 resultTo=false + newTask=true）
adb shell "am broadcast -n com.nextvm.app/.CmdReceiver -a com.nextvm.cmd.LAUNCH --es pkg mark.via"
adb shell "run-as com.nextvm.app grep 'start seen, not rewritten' files/debug-trace.log"

# 场景 2：guest 内跳转（应当 resultTo=true）—— 在 via 里点任意链接
# 场景 3：跨 guest 跳转（应当 resultTo=true）—— 跑探针 X1
```

### `BRING_TO_FRONT` 怎么验

```powershell
LAUNCH_NEW ×2             # 造两个窗口
TASKS                     # 拿两个 taskId
BRING_TO_FRONT --es instance <id> --ei taskId <第二个>
# 期望：cmd-bring-to-front ... front=<第二个>，前台变成第二个窗口
```

## 实际变更

`32bce05..HEAD`：**+55 / −10**，4 个文件，2 个 commit（`38c305f` 观测包 / `8b2ca59` BRING_TO_FRONT）。
完整 diff：`20261208-观测包与bringToFront.actual.diff`
