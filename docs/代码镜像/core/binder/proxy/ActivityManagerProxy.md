# ActivityManagerProxy（代码镜像）

> 路径：`core/binder/src/main/java/com/nextvm/core/binder/proxy/ActivityManagerProxy.kt`
> 核实基准：容器 `baseline-v150` @ `2e05104` / 2026-12-10

## 职责

**`IActivityManager` 的动态代理**（`InvocationHandler`）：把 guest 的 AMS 调用改写成容器能接受的形式，
再转发给真实 AMS。**不负责**：raw-binder 场景下的同等拦截（那是 `ActivityBinderWrap`，另一条独立入口）。

`startActivity` 的处理链在本轮（2026-12-10）从 170 行拆成四段：

```
handleStartActivity          前置过滤 + 换 callingPackage + 编排
  └─ rewriteTarget           判定要不要改写 + 构造 stub Intent（sanitize 也在这里）
  └─ forwardAndMaybeRetry    转发一次；code=3 时换 stub 再投一次
       └─ notifyGuestStarted 两次投递成功后都调 onGuestStarted(stub)
```

## 函数

### `handleStartActivity(method, args): Any?`（67 行）

**作用**：`startActivity` 的入口编排。

**顺序（不可换）**：

1. `args == null` / 找不到 `Intent` 参数 ⇒ `invokeOriginal`
2. **权限 Settings 拦截**（`PERMISSION_SETTINGS_ACTIONS` / `PermissionController` / `PackageInstaller` /
   `package:` scheme 指向虚拟 app + settings/permission/manage 动作）⇒ **直接返回 `0`（START_SUCCESS）**
3. **已有 `TARGET_PACKAGE` extra** ⇒ `invokeOriginal`（是我们自己的 stub 启动，不能二次改写）
4. **替换 `args[1]`（callingPackage）为 `hostPackage`**（AMS 用 callingPackage 校验 UID）
5. `rewriteTarget(intent)`：null ⇒ `invokeOriginal`；非 null ⇒ 写回 `args[intentIndex]` 后 `forwardAndMaybeRetry`

**前提**：`original` / `hostPackage` / `virtualApps` 已就绪（`VirtualEngine` 注入）。
**副作用**：`args` 的副本被修改（不改调用方数组）；可能触发 `onGuestStarted`。

### `rewriteTarget(intent): RewrittenStart?`（L348）

**作用**：判断目标是否是虚拟 app；是则构造 stub Intent 并做 parcel sanitize。

**返回 null 的三种情况**：目标不是虚拟包 / 不在 `virtualApps` / 没有可用的 `targetClass`。

**写入的 extras**（顺序无关，但都要有）：
`TARGET_PACKAGE` / `TARGET_ACTIVITY` / `INSTANCE_ID` / `APK_PATH` / `PROCESS_SLOT`。

**额外动作**：`clearSingleTopSemantics()` —— 抹掉 `SINGLE_TOP` / `CLEAR_TOP`，
否则 AMS 会把新 stub 折到已有顶层记录上（v77 的 fold 问题）。

### `forwardAndMaybeRetry(method, newArgs, intentIndex, rewritten): Any?`（L389）

**作用**：真正转发；`code=3`（`START_DELIVERED_TO_TOP`）时换一个 Standard stub 重投一次。

**为什么 retry 不是重复**：`launch154` 已证"被折叠的 intent 哪都不去"（没有 `NewIntentItem` 到达 guest 进程），
所以换组件重投会创建新 record，走正常 new-activity 路径。**只 retry 一次。**

**retry 的 stub 从哪来**：`alternateStandardStub` → 委托 `stubAllocator`（`VirtualEngine` 注入，
内部走 `StubRegistry.candidatesFor` 并 `markInUse`）。返回 null ⇒ 放弃 retry，`code=3` 原样返回。

### `notifyGuestStarted(result, stubClass, retry)`（L427）

**作用**：投递成功（`code=0` 或 `3`）后调 `onGuestStarted(stubClass)`。

**为什么单独成一个函数**：让"两条投递路径（首次 / retry）都要通知"变成**结构上无法遗漏**。
`§17.11` 的教训就是回调只挂在兜底路径上，三轮没查出来。

**打点**：`hook guest-start-result result=N cb=<bool> stub=<类名> [retry=true]` → `debug-trace.log`。

### `data class RewrittenStart(intent, stubClass, targetPkg)`（L444）

纯数据，便于阅读与后续单测；**不含行为**。

## 偏差登记

| 偏差 | 内容 | 判定 | 观测方式 |
| --- | --- | --- | --- |
| **权限 Settings 直接返回 0** | 不真的打开系统设置页，而是让 guest 以为成功 | **必要偏差**：虚拟权限系统已全量授予，打开真设置页反而会让用户在"真实/虚拟"之间困惑 | `Timber.i("Intercepted permission Settings intent: ...")` |
| **`code=3` 只 retry 一次** | 不做递归重投 | **必要偏差**：多次重投会创建多个 record，等于"一次点击开多窗" | `v128-fold-retry: A -> B` 日志 |
| **retry 用的 stub 也调 `onGuestStarted`** | 一次 `startActivity` 可能触发两次回调 | **必要偏差**：两个 stub 都真的被占用了，不记就会泄漏 | `hook guest-start-result ... retry=true` |
| **`clearSingleTopSemantics()` 抹 flag** | 会改变 guest 原始 intent 语义 | **必要偏差**：不清就会折叠（v77 实测） | `origFlags=` vs 实际 `flags=` |

## 2026-12-17 增补（D3 exitReasons）

- 新增 `getHistoricalProcessExitReasons` handler（`handleHistoricalExitReasons`）：参数 pkg 是 guest 自身/虚拟包 → 返回空 `ArrayList<ApplicationExitInfo>()`（不调系统）；其它包走原逻辑。原因：AOSP 只在 target appId ≠ caller appId 时要求 DUMP；容器里 guest 包在系统 PMS 不存在（INVALID_UID）→ 抛 SecurityException → 通用 catch 吞成 null。探针 `ENV exitReasons=n=0`（空列表）；deepseek trace 不再出现 `AMS SecurityException swallowed for getHistoricalProcessExitReasons`。

## 约束与坑

| # | 约束 |
| --- | --- |
| **1** | **`onGuestStarted` 必须在 `forwardAndMaybeRetry` 里调，不能只在外层调** —— 否则 retry 的新 stub 不会被 `markInUse`。 |
| **2** | **`ActivityBinderWrap` 是另一条入口**（raw-binder），它的 `REWRITTEN` 分支也要调 `onGuestStarted`；两条入口**都要有**，`check-injection-points.mjs` 只能查"字段有没有被赋值"，查不出"调用点有没有漏"。 |
| **3** | **`Timber` 在这里能用，`DiagnosticsHolder.stage` 不能**（本类跑在 guest 进程，那里没 `install` sink） —— 见 `记录-20261203` §17.12。 |
| **4** | **retry 只允许一次**：`forwardAndMaybeRetry` 里没有再递归调用自己。加第二次会破坏"一次点击一个窗口"。 |
| **5** | **permission Settings 的拦截在 `rewriteTarget` 之前**：命中就直接 `return 0`，不会走到改写链。顺序不能反。 |
| **6** | **`args.clone()` 在 `handleStartActivity` 里做**，副本传给 `forwardAndMaybeRetry`；`retryArgs` 再从它 `clone()`。不要直接改调用方的 `args`。 |
