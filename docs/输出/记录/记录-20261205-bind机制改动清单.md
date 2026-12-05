# 记录：本轮对 bind 机制改动了什么（2026-12-05）

- 触发：用户"我们刚刚改动了 bind 的什么机制"
- 一句话：**只改了"bind 内部的三处细节"，没有改"惰性触发时机"和"bind 的步骤结构"**

## 一、框架没动的部分（先划清边界）

| 项 | 现状 | 本轮是否改动 |
| --- | --- | --- |
| **惰性触发** | `handleLaunchActivityItem` → `ensureGuestApplicationBooted`（首次 launch 才装配） | ❌ **没动** |
| **`ensureGuestApplicationBooted` 的 15 步准备** | ClassLoader → Resources → provider 解析 → `spoofProcSelf` → `armSeccompDiag` → `cacheProcessSlotFromCurrentName` → `setArgV0`/`setProcessName` → `rewriteBoundProcessName` | ❌ **没动** |
| **两条路径的选择** | `frameworkLoadedApk != null` → framework；否则 legacy | ❌ **没动** |
| **bind 的 6 步结构** | ApplicationInfo → Application 实例 → Record → attach → Providers → onCreate | ✅ **结构没动，只插了一步** |
| **Instrumentation 换装** | `swapInStockInstrumentation` / `restoreInstrumentation` | ❌ **没动** |

## 二、framework 路径的改动（`bindViaFrameworkLoadedApk`）

### 改前

```
makeApplication()                      → Application.mBase = 宿主 ContextImpl
injectResourcesIntoContext(base)
建 ApplicationRecord
setGuestApplication(application)
initContentProviders()                 ← Provider.onCreate：getPackageName() = 宿主
callApplicationOnCreate()              ← Application.onCreate：getPackageName() = 宿主
return application
───── 返回之后（L220）─────
patchActivityThreadApplication(fwApp)
  └─ apply()                           → mInitialApplication
  └─ wrapBaseContext()                 ← 太晚，Provider/onCreate 已经跑完
```

### 改后

```
makeApplication()
injectResourcesIntoContext(base)
wrapBaseContext()                      ← ★ 新增，前移到 Provider 之前
建 ApplicationRecord
setGuestApplication(application)
initContentProviders()                 ← 现在 getPackageName() = guest
callApplicationOnCreate()              ← 现在 getPackageName() = guest
return application
───── 返回之后（L220）─────
patchActivityThreadApplication(fwApp)
  └─ apply()                           → mInitialApplication
  └─ wrapBaseContext()                 ← 幂等，记 SKIP already-wrapped
```

**唯一的机制变化**：`Application.mBase` 从宿主 `ContextImpl` 换成 `VirtualContext` 的**时刻提前**了，
从"Provider 与 onCreate 之后"移到"之前"。

**为什么安全**：`VirtualContext` 不 override `getResources()`，仍走 `super` → 同一个 `ContextImpl`
⇒ `injectResourcesIntoContext` 注入的 guest Resources 不丢。

## 三、legacy 路径的改动（`bindApplication` 的 else 分支）

### 改前

```
Step 1: buildApplicationInfo
Step 2: createApplication（反射 new）
Step 3: 建 ApplicationRecord
Step 3.5: setGuestApplication
Step 4: attachBaseContext(application, virtualContext)    ← mBase 直接就是 VirtualContext（本来就对）
Step 4.5: patchLoadedApkApplication
Step 5: initContentProviders
Step 6: callApplicationOnCreate
（末尾）patchActivityThreadApplication
```

### 改后

```
Step 1-3.5: 同前
Step 4: attachBaseContext(application, virtualContext)
        addToAllApplications(application)     ← ★ 新增
Step 4.5-6: 同前
（末尾）patchActivityThreadApplication
  └─ wrapBaseContext()                        ← 幂等 SKIP（mBase 已经是 VirtualContext）
```

**唯一的机制变化**：legacy 的 guest Application 补进 `ActivityThread.mAllApplications`。

**为什么 legacy 不需要 wrap**：它的 `attachBaseContext(application, virtualContext)` 已经把 `mBase` 设成
`VirtualContext` —— **说明 legacy 路径本来就是对的，只有 framework 路径有缺陷**。

## 四、`ActivityThreadApplicationPatch.apply` 的改动

| 项 | 改前 | 改后 |
| --- | --- | --- |
| `mInitialApplication` → guest | ✅ | ✅（没变） |
| `mBoundApplication.appContext` → guest | ❌ **一直抛 `NoSuchFieldException`**（AOSP 的 `AppBindData` 从来没有该字段） | **删除写入**，改为打印 `AppBindData` 的实际字段名（诊断用） |

**机制影响**：**零**（原来就是无效操作，一直静默失败）。

## 五、bind 机制的三处真实改动（汇总）

| # | 改动 | 路径 | 机制层面 | 效果 |
| --- | --- | --- | --- | --- |
| **1** | **新增 `Application.mBase` 的 wrap**（`wrapBaseContext`） | framework | Application 的 base Context 从宿主 `ContextImpl` 换成 `VirtualContext` | `application.getPackageName()` 从宿主变 guest |
| **2** | **wrap 的时机前移**（Provider 之前） | framework | bind 内部步骤顺序 | Provider/onCreate 期间也能拿到 guest 包名 |
| **3** | **`mAllApplications` 补登记** | legacy | Application 注册到 `ActivityThread` | `onLowMemory`/`onTrimMemory` 能调到 guest |

**三处都不改"何时 bind"，只改"bind 里做什么、按什么顺序做"。**

## 六、实测验证（v204 之前 vs 之后）

### v204（改动前，只有改动 1、3，没有改动 2）

| 报告 | `packageName` | `J26` |
| --- | --- | --- |
| Provider 入口 | 宿主（wrap 在 Provider 之后） | ok（宿主路径 → **假 ok**） |
| Activity 入口 | guest（Activity 的 wrap 在 onCreate 前） | fail（guest 路径 → 真实） |

### 改动 2 之后（待测）

| 报告 | `packageName` | `J26` 预期 |
| --- | --- | --- |
| Provider 入口 | **guest** | **fail**（与 Activity 一致） |
| Activity 入口 | guest | fail |

**判据**：两份报告的 `J26` **结果一致** ⇒ 改动 2 生效。

## 七、顺带的注释精简（规则 8）

本轮把两处超限注释（19 行 / 6 行）精简到 2–3 行，详细说明搬到
`docs/代码镜像/core/virtualization/lifecycle/startup/ActivityThreadApplicationPatch.md` 的「约束与坑」。

**依据**：项目规则 8 —— 类级 KDoc ≤3 行、函数 KDoc ≤2 行、行内注释"只在非显然的地方"，
背景故事/偏差登记/约束清单全部放镜像文档。
