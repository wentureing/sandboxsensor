# 分析：惰性 bind 的缺陷、可行时机、预期（2026-12-05）

- 触发：用户"现在惰性 bind 缺陷是什么，改到什么时机可行，预期什么"
- 结论：**缺陷不是"惰性"本身，而是 `patchActivityThreadApplication` 被放在 `bindViaFrameworkLoadedApk` 返回之后**；
  **修法不需要改 bind 时机，只要调整函数内顺序（已改）**

## 一、惰性 bind 到底是什么

### 1.1 触发点

```
ActivityThreadHook.handleLaunchActivityItem（第一次 launch 某 guest 的 stub）
  └─ L640: engine.ensureGuestApplicationBooted(instanceId, targetPackage, apkPath)
       └─ ... 约 15 步准备（ClassLoader / Resources / 改名 / spoof / slot 缓存）...
       └─ applicationManager.bindApplication(...)   ← 真正装配
            └─ 两条路径：bindViaFrameworkLoadedApk（主力） / legacy（fallback）
```

**"惰性"的含义**：容器进程启动时**不装配**任何 guest；只有"真的要 launch 某个 guest 的界面"才装配。

**好处**：省 CPU/内存；多 guest 不在容器启动阶段全部 bind。
**代价**：晚于 AOSP 的 `handleBindApplication`（进程启动时就执行）。

## 二、缺陷的精确定位（不是"惰性"的错）

### 2.1 framework 路径的内部顺序（`bindViaFrameworkLoadedApk`）

| 行 | 做什么 |
| --- | --- |
| L794 | `makeApplication()` 返回 → 此时 `Application.mBase` = **宿主 ContextImpl** |
| L805-809 | `injectResourcesIntoContext(application.baseContext, guestResources)` ← 给宿主 ContextImpl 注入 guest Resources |
| L818 | `applications[instanceId] = record` |
| L820 | `virtualContext.setGuestApplication(application)` |
| **L825** | **`initContentProviders(...)` ← Provider.onCreate 在这里** |
| L838 | `callApplicationOnCreate(application)` ← **Application.onCreate** |
| L846 | `return application` |

**而 `patchActivityThreadApplication(fwApp, ...)` 在 L220 —— `bindViaFrameworkLoadedApk` 返回之后。**

**⇒ 真正的缺陷**：
> **`Application.mBase` 的 wrap 发生在 `initContentProviders` 与 `callApplicationOnCreate` 之后**
> ⇒ **`Provider.onCreate` 与 `Application.onCreate` 期间 `application.getPackageName()` 返回宿主**

### 2.2 实测证据（v204）

| 入口 | `J26` 的 `pkg` 来源 | 结果 |
| --- | --- | --- |
| Provider（`ProbeProvider.onCreate` + `new ProbeRunner(ctx)`） | `Application.getPackageName()`（wrap 前） | **宿主路径 → 假 ok** |
| Activity（`ProbeActivity.onCreate`） | `Activity.getPackageName()`（wrap 后） | **guest 路径 → 真实 fail** |

breadcrumb 时序也吻合：

```
[+37ms] v138-appctx ...
[+38ms] appBase-wr OK ...           ← wrap 在这里
[+98ms] wrapActivityContext OK ...  ← Activity 的 wrap
```

**而 `initContentProviders` 在 L825，早于 L846 返回、更早于 L220。**

### 2.3 legacy 路径**没有**这个问题

| 行 | 做什么 |
| --- | --- |
| L298 | **`attachBaseContext(application, virtualContext)`** ← `mBase` **直接就是 `VirtualContext`** |
| L308 | `patchLoadedApkApplication` |
| L313 | `initContentProviders` |
| L328 | `callApplicationOnCreate` |

**⇒ legacy 路径的 Provider 与 onCreate 都拿到 guest 包名。**

**所以缺陷是 framework 路径独有的**（因为 `makeApplication` 用宿主 LoadedApk 造 ContextImpl）。

## 三、改到什么时机可行

### 3.1 三个候选时机

| 时机 | 可行性 | 说明 |
| --- | --- | --- |
| **① `makeApplication` 之后、`initContentProviders` 之前**（函数内部） | ✅ **已实施** | 一行调用，零结构性改动 |
| ② `handleBindApplication` 时（进程启动） | ❌ | 需要 hook `ActivityThread.mH`，侵入启动核心 |
| ③ `Instrumentation.newApplication` 内 | ⚠️ 时机对但 hook 装得太晚 | `NextVmInstrumentation` 在 `handleLaunchActivityItem` 才换上 |

**⇒ ① 是唯一便宜且够用的。**

### 3.2 已实施的改动（`VirtualApplicationManager` L811-833 之间）

```kotlin
// 在 injectResourcesIntoContext 之后、initContentProviders 之前
ActivityThreadApplicationPatch.wrapBaseContext(
    application = application,
    instanceId = instanceId,
    packageName = packageName,
    sandboxManager = sandboxManager,
)
```

**为什么放在 `injectResourcesIntoContext` 之后**：`VirtualContext` 不 override `getResources()`，
仍走 `super` → 同一个 ContextImpl ⇒ 已注入的 guest Resources 不丢。

**L220 的 `patchActivityThreadApplication` 保留**（`wrapBaseContext` 幂等，会记 `SKIP already-wrapped`），
因为那里的 `apply()` 还要设 `mInitialApplication`。

## 四、预期

### 4.1 直接收益

| 项 | 修复前 | 修复后（预期） |
| --- | --- | --- |
| `Provider.onCreate` 里 `getPackageName()` | 宿主 | **guest** |
| `Application.onCreate` 里 `getPackageName()` | 宿主 | **guest** |
| Provider 入口的 `J26/J27`（用 `pkg` 拼路径） | **假 ok**（宿主路径） | **真实结果**（guest 路径 → G3 关闭时 fail） |
| 两份报告的 `J26` | 一个 ok 一个 fail | **两份一致** |

### 4.2 间接收益

| 项 | 说明 |
| --- | --- |
| **探针的"假 ok"第二个来源消除** | 之前 Provider 入口的路径类项不可信；修后可与 Activity 入口交叉验证 |
| **真实 app 的 Provider 早期初始化** | AndroidX Startup / WorkManager / Firebase 都在 Provider 里跑；它们的 `getPackageName()` 会正确（此前是宿主） |
| **`SharedPreferences` 隔离** | Provider 里读 `getSharedPreferences()` 会走 `VirtualContext` → 落沙箱（此前落宿主？需验证） |

### 4.3 不解决的（保持现状）

| 项 | 为什么 |
| --- | --- |
| `mAllApplications` 未处理 | 独立问题（framework 路径可能已正确，legacy 缺 add） |
| Java 层 I/O 不翻译（`J26` 真 fail） | 是 hook 覆盖面问题（G3/javaIo 默认关），与 bind 时机无关 |
| `ContentProvider.onCreate` 篡改 | **不需要**——修顺序就够了，不用碰 guest 代码 |

## 五、验证方法（产物出来后）

| 判据 | 期望 |
| --- | --- |
| breadcrumb 出现 | `appBase-wr OK` **在** `ContentProviders installed` / `Application.onCreate() complete` **之前** |
| 两份报告的 `env.packageName` | 都是 `com.sandbox.probe` |
| 两份报告的 `J26` | **结果一致**（都是 fail，因 G3 关闭） |
| `probe-report-provider.json` 的 `env.entry` | 应该修好（另需把 `entry` 从静态变量改成 runner 参数） |
| via | 首页/协议页正常（Application wrap 已在 v204 验证过不破坏渲染） |

## 六、一句话

> **惰性 bind 本身没错；错在 framework 路径把 `Application.mBase` 的 wrap 放在了 `initContentProviders` 之后。
> 修法是把 wrap 移到 `bindViaFrameworkLoadedApk` 内部（`injectResources` 之后、Provider 之前），
> 一行调用即可，不需要改 bind 时机。预期让 Provider/Application 的 `getPackageName()` 都返回 guest，
> 消除探针"假 ok"的第二个来源。**
