# ActivityThreadApplicationPatch

> 代码：`core/virtualization/src/main/java/com/nextvm/core/virtualization/lifecycle/startup/ActivityThreadApplicationPatch.kt`
> 来源：B4-4c 从 `VirtualApplicationManager.patchActivityThreadApplication` 原样搬出（2026-11-26）
> 最近变更：2026-12-05 —— 删除 `AppBindData.appContext` 的错误写入；新增 `wrapBaseContext`

## 职责

**只回答一个问题：把 `ActivityThread` / `Application` 上指向宿主身份的引用改成 guest 的。**

- 负责：`mInitialApplication` → guest Application；**`Application.mBase` → `VirtualContext`**；
  记 `v138-appctx` / `appBase-wr` 两条 breadcrumb。
- **不负责**：`LoadedApk.mApplication` 的补丁（在 `LoadedApkApplicationPatch`）、
  路径补丁、provider 初始化、`onCreate` 调用、`mAllApplications`（在 VAM 的 `addToAllApplications`）。

## 函数

| 签名 | 作用 | 关键副作用 / 前提 |
| --- | --- | --- |
| `isEnabled(): Boolean` | 属性开关：`nextvm.webviewAppContext != "0"` 才启用 | 纯函数（读 system property）；**不是 parseBoolean** |
| `apply(application: Application)` | 反射改 `ActivityThread.mInitialApplication`；打印 `AppBindData` 的实际字段名（诊断用） | 全程 `try/catch` + breadcrumb；**失败绝不抛**；要求 `currentActivityThread()` 非空 |
| `wrapBaseContext(application, instanceId, packageName, sandboxManager)` | 把 `Application.mBase` 从宿主 `ContextImpl` 换成 `VirtualContext`；并 `setGuestApplication(application)` | 幂等（已是 `VirtualContext` 则 `SKIP`）；四个出口都写 `appBase-wr` breadcrumb |

## 偏差登记

| 偏差 | 内容 | 类型 | 观测 |
| --- | --- | --- | --- |
| 抽出 `isEnabled()` | 原实现是函数内联的 `val enabled = try { … } catch { true }`；抽出后成为可测纯函数 | **必要偏差**（可测性），语义等价 | `ActivityThreadApplicationPatchTest` B1–B4；等价检查忽略该判据后 **882 字符逐字相同** |
| 位置从 VAM 私有方法变为 object 方法 | 调用点仍是 VAM 的薄委托，两条 bind 路径各调一次 | 中性偏差 | golden C6 |
| **删除 `mBoundApplication.appContext` 写入**（2026-12-05） | **AOSP 的 `AppBindData` 从来没有 `appContext` 字段**（核对 Android 8.0 与 Android 35 源码），原代码一直抛 `NoSuchFieldException` 静默失败 | **待修偏差已修**（从"无效写入"改为"打印实际字段名"） | breadcrumb 的 `AppBindData fields=[...]` |
| **新增 `wrapBaseContext`**（2026-12-05） | 业界（VirtualApp / DEX 加密壳）只替换 Application **实例**；我们的 guest 需要 Context 级路径欺骗，必须换 `mBase` | **必要偏差** | `appBase-wr OK/FAILED/SKIP` |

## 约束与坑

- **两条 bind 路径都调它，但结果不同**：framework 下 `mInitialApplication` 原本就是宿主（`-> com.nextvm.app`），
  legacy 下会被改成 guest（`-> mark.via`）。这是 `STATUS.md` §2 #9 / 缺陷计划 **L5**，属未定论行为，
  **重构期间不要"顺手对齐"**。
- **`wrapBaseContext` 的调用时机很关键**（2026-12-05 踩过）：必须早于 `initContentProviders` 与
  `callApplicationOnCreate`。framework 路径的 `LoadedApk.makeApplication()` 用**宿主的** `LoadedApk` 造
  `ContextImpl`，所以 `application.getPackageName()` 在 wrap 前返回宿主；而
  `Provider.getContext() == Application`（AOSP `installContentProviders`），
  ⇒ Provider 与 `Application.onCreate` 里读包名会拿到宿主（表现为探针"假 ok"）。
  **调用点在 `bindViaFrameworkLoadedApk` 内部（`injectResources` 之后、`initContentProviders` 之前）**，
  不在 `patchActivityThreadApplication`（那已经是 bind 返回之后）。
- **`getResources()` 行为不变**：`VirtualContext` 不 override `getResources()`，仍走 `super` → 同一个
  `ContextImpl` ⇒ 先 `injectResourcesIntoContext` 再 wrap 不会丢 guest Resources。
- `mBoundApplication` 的读取包在**内层** try/catch，失败只影响 `bindInfo` 文本，
  不影响 `mInitialApplication` 的改写 —— 不要合并成一个 try，否则一处失败会连坐。
- `fieldOf` 会沿父类查找；`AppBindData` 是 `ActivityThread` 的私有内部类，
  所以要用 `bindData.javaClass` 而不是写死类名。
- 日志文案 `v138-appctx mInitialApplication <before> -> <after> ; AppBindData <info>`
  是 golden C6 顺序与排查入口，改文案会让契约与人工排查口径同时失效。
- `nextvm.webviewAppContext` 是 **system property**（不是 `debug.nextvm.*`），因此 release 包也能关；
  这是上游既有约定，不要擅自改成 `DebugFlags`（那会被 R8 在 release 中删除）。
