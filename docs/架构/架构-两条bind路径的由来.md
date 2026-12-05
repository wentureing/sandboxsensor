# 架构：两条 bind 路径的由来（legacy vs framework）

- 日期：2026-11-26
- **核实基准**：容器仓库完整历史（`git fetch --deepen=300` 后共 215 个提交；fork 点 `63346e6`，上游 75 / 我们 140）
- 状态：已核实（逐 commit 的 `-S` 检索 + 上游 commit message 原文）
- 回答：**legacy 是何时、为什么出现的；framework 是何时、为什么取代它；为什么不是删掉 legacy，而是并存**
- **最近变更：2026-12-05 — 新增 §七 惰性 bind 的设计（上游 `7cdcf01`）、§八 三处改动（`Application.mBase` wrap 前移 /
  legacy 补 `mAllApplications` / 删 `AppBindData.appContext`）、§九 为什么不深入模拟 AOSP、§十 性能与多实例**

---

## 一、时间线（全部有 commit 证据）

| 时间 | commit | 归属 | 事件 |
| --- | --- | --- | --- |
| 2026-03-07 | `7cdcf01` **Initial release: NEXTVM Android Virtual Environment Engine** | 上游 | **legacy 路径诞生**：反射 `new` Application，然后手动 attach 到"宿主 LoadedApk（打补丁字段）支撑的 VirtualContext" |
| 2026-10-10 | `792ae28` **feat: build guest class loaders through framework LoadedApk (B1)** | 上游 | 第一步"对象图真实化"：guest 的 ClassLoader 改由 framework LoadedApk 建 |
| 2026-10-10 | `40d5f88` **feat: framework-native guest Application bind via LoadedApk (B2)** | 上游 | **framework 路径诞生**：`ContextImpl.createAppContext(loadedApk)` + `LoadedApk.makeApplication()`；legacy **降级为 fallback**（+118/−1，legacy 实现保留） |
| 2026-10-10 | `e590c32` seccomp supervision + **system-facing identity fix** | 上游 | framework LoadedApk 的 `mPackageName` 被 patch 成 **host 包名**（golden 里 `framework bind identity … mPackageName=com.nextvm.app ai.packageName=mark.via` 就是这条） |
| 2026-10-20 | `8d77b94` splash-stall fix (v39) + start-activity channel hunt (v35–v44) | 上游 | 加 `legacy attachBaseContext enter/exit` 埋点 —— 说明那时 legacy 仍在被观测 |
| 2026-11-18 | `63346e6` v156 | 上游 | **我们的 fork 点**（分支 `baseline-v150` 起点） |
| 2026-11-24 | `00673c9` → `612cef5` Revert | **我们** | 试把 dataDir patch 挂到 framework 路径 → 当天 revert（注入点无效，`VirtualContext.super` 拿的是容器自己的 LoadedApk） |
| 2026-11-26 | `58a5d42` | **我们** | 加 `DebugFlags.FRAMEWORK_BIND`（`setprop debug.nextvm.frameworkBind 0` 强制 legacy，仅 debug 包） |
| 2026-11-26 | `c0a9245` | **我们** | 8 份 golden + 契约 C12 把两条路径各自钉住 |

**改动频率（说明谁在动）**

| 对象 | 被改动 |
| --- | --- |
| `VirtualApplicationManager.kt`（两条路径的宿主） | framework 引入后共 **61** 次（上游 34 + 我们 27） |
| `bindViaFrameworkLoadedApk` 本体 | **3** 次：`40d5f88` 引入、`00673c9` 加 patch、`612cef5` revert |
| `createApplication` / legacy 装配 | 引入后长期只被"加埋点/patch"类改动波及，**fork 后从未被真机走过**（直到 2026-11-26 采 golden） |

## 二、为什么设计成两条路径（上游 `40d5f88` 的原文理由）

> "The new framework branch builds the app ContextImpl via `ContextImpl.createAppContext(loadedApk)` and lets
> `LoadedApk.makeApplication()` instantiate and attach the guest Application — **replacing the legacy path that
> reflection-created the Application and attached it to a VirtualContext backed by the HOST's LoadedApk with patched fields**.
> Falls back to the legacy bind on any failure. Also fills `ApplicationInfo.className` from the install parse
> (without it makeApplication silently substitutes a default Application and packer stubs never run)."

拆成三条可核对的动机：

1. **消除"合成对象图"**：legacy 的 Application 是容器反射造的，attach 的 Context 背后是**宿主**的
   LoadedApk + 一堆打过补丁的字段 → 对象图与真实应用"构造方式不同"，属可检测面。
   framework 路径让 framework 自己 `makeApplication` → 对象图与真实应用同构。
2. **让加固壳的 stub Application 真的跑起来**：`ApplicationInfo.className` 必须来自安装解析，
   否则 `makeApplication` 会静默换成默认 `Application`，壳的 stub 永不执行（这正是"壳 guest 不出 banner"的根因之一）。
3. **验证价值**：同一提交记录了中国联通壳 `com.secneo.apkwrapper.AW` 能被 framework 造出来并打印 banner，
   据此**排除**了"合成对象图（B1 CL + B2 LoadedApk/Context/attach）"这一族失败原因 —— 把排查范围推到
   GOT hook 层以下的通道（direct svc / dladdr / linker truth）。

## 三、为什么保留 legacy（而不是删掉）

| 原因 | 具体 |
| --- | --- |
| framework 路径依赖 framework 内部 API | `getPackageInfoNoCheck` / `ContextImpl.createAppContext` / `makeApplication` / `makeApplicationInner`，跨版本会变；`10d5f88` 自己也写了 "`makeApplication` / `makeApplicationInner`" 双签名回退 |
| 失败必须能降级 | `createFrameworkLoadedApk` 任何一步返回 null（split 信息、`ApplicationInfo` 解析、反射失败）就走 legacy |
| 历史兼容 | legacy 是 2026-03 → 2026-10 期间唯一路径，大量行为细节（`injectGuestPathsIntoLoadedApk`、`patchJiaguStubBeforeAttach`、`installRuntimeLoadCallerFix`）只在那里 |

**所以两条路径不是"新旧并存随便选"，而是"主路径 + 唯一可用的回退"** —— 这也解释了为什么
legacy 长期缺乏真机覆盖：默认永远走 framework，legacy 只在异常时才出现，因此从没被当回归对象。

## 四、两条路径的具体差异（2026-11-26 用 8 份 golden 实测）

详见 `架构-启动链契约.md` §二。三处**实质**差异：

| 差异 | framework | legacy |
| --- | --- | --- |
| `v138-appctx mInitialApplication` | 不改（`-> com.nextvm.app`） | 改成 guest（`-> mark.via`） |
| via 的 `androidx.startup.InitializationProvider` | FAILED（emoji2 CNFE） | ok |
| `v143-datadir` 源路径 | 沙箱 dataDir → 虚拟路径 | 已是虚拟路径 → 虚拟路径（幂等重设） |

legacy 的 `attachBaseContext` 里有 `injectGuestPathsIntoLoadedApk` / `patchJiaguStubBeforeAttach` /
`installRuntimeLoadCallerFix` 三段 patch，framework 路径没有（它靠 framework 自己 attach）——
这是"两条路径行为不一致"最具体的代码位置，也是 `STATUS.md` §2 #9 待定论的地方。

## 五、我们 fork 之后做了什么（只列与路径选择相关的）

| 项 | 结论 |
| --- | --- |
| 有没有改默认路径 | **没有**。默认仍是 framework，选择逻辑一行未动 |
| 加过什么 | `DebugFlags.FRAMEWORK_BIND`（默认 true，仅 debug 包可切）—— 只为采集 legacy 样本 |
| 试过什么又回退 | `00673c9` 把 dataDir patch 挂 framework 路径 → `612cef5` revert（注入点无效） |
| 现在有什么护栏 | 8 份 golden × C1–C12：两条路径各自的装配特征、provider 失败降级、豁免分支、两次一致 |

## 六、已知风险

1. **两条路径行为不一致且未定论**（`STATUS.md` §2 #9）：`mInitialApplication` 身份、provider 成功率。
   **拆分 `bindApplication` 时不许顺手对齐** —— 那属于行为变更，要走变更流程。
2. legacy 的 patch 三重奏（`injectGuestPathsIntoLoadedApk` / `patchJiaguStubBeforeAttach` /
   `installRuntimeLoadCallerFix`）只在 legacy 生效 → 如果哪天 framework 路径成为唯一路径，这三段会被误删。
3. `frameworkBind` 是 debug-only 开关；release 包里不存在该分支（`DebugFlags.ENABLED = BuildConfig.DEBUG`）。

---

## 七、惰性 bind 的设计（上游 `7cdcf01` 引入）

### 7.1 触发时机

```
ActivityThreadHook.handleLaunchActivityItem（第一次 launch 某 guest 的 stub）
  └─ engine.ensureGuestApplicationBooted(instanceId, targetPackage, apkPath)
       └─ ~15 步准备（ClassLoader / Resources / provider 解析 / spoofProcSelf /
          armSeccompDiag / cacheProcessSlotFromCurrentName / setArgV0 /
          setProcessName / rewriteBoundProcessName）
       └─ applicationManager.bindApplication(...)
            └─ 两条路径：bindViaFrameworkLoadedApk（主力） / legacy（fallback）
```

**"惰性"的含义**：容器进程启动时**不装配**任何 guest；只有"真的要 launch 某个 guest 的界面"才装配。

**幂等**：`if (applicationManager.getApplication(instanceId) != null) return`。

### 7.2 上游为什么选惰性（`git log -S 'ensureGuestApplicationBooted'` → `7cdcf01`）

| 理由 | 代码依据 |
| --- | --- |
| 一个容器进程要跑 N 个 guest | `applications` 是 `Map<instanceId, ApplicationRecord>` |
| `handleBindApplication` 每进程只有一次，不能为 N 个 guest 各装配一次 | AOSP 生命周期约束 |
| 装配成本（ClassLoader + Resources + 改名 + spoof） | `ensureGuestApplicationBooted` 的 ~15 步 |

**上游 KDoc 原文**："The boot sequence mirrors real Android: …"（意图是**尽量模拟 AOSP 的 boot 序列**）。

### 7.3 理由现在是否仍成立（2026-12-05 实测）

| 理由 | 现在 | 说明 |
| --- | --- | --- |
| 一个进程跑 N 个 guest | ✅ 仍成立 | 容器仍是"宿主 App + stub 进程 `:pN`"模型 |
| `handleBindApplication` 一次 | ✅ 仍成立（AOSP 事实） | 没变 |
| **装配成本高** | ⚠️ **实测只 53ms** | `bind start`(+19ms) → `bind complete`(+72ms) |

**⇒ 理由 1、2 成立；理由 3 的"省资源"收益是"线性的一次性节省"**（装 10 个只启动 1 个 → 省 9×53ms），
不是持续开销。

### 7.4 ★ 关键区分：**"惰性"和"wrap 时机"是两个维度**

| 维度 | 回答什么 | 可调 |
| --- | --- | --- |
| **惰性**（何时开始 bind） | 首次 launch 时才装配 | 只能是首次 launch（多实例的必然） |
| **wrap 时机**（bind 内部第几步） | `Application.mBase` 在第几步换成 `VirtualContext` | **可以任意前移，不影响惰性** |

**2026-12-05 的教训**：一度把"Provider/`onCreate` 拿不到 guest 包名"归因成"惰性 bind 的缺陷"，
实际是 **framework 路径的函数内顺序**问题（见 §八）。

### 7.5 上游 KDoc 与实际代码不符（已登记）

上游 KDoc 写"4. Install ContentProviders → 5. attachBaseContext"，
但**现行代码是 `attachBaseContext` → `initContentProviders` → `callApplicationOnCreate`** —— 与 AOSP 一致。
**代码被修正过，KDoc 没同步。**

---

## 八、2026-12-05 的三处改动（只改"bind 里做什么、按什么顺序"，不改"何时 bind"）

### 8.1 framework 路径：`Application.mBase` 的 wrap 前移

| | 改前 | 改后 |
| --- | --- | --- |
| `wrapBaseContext` 位置 | `bindViaFrameworkLoadedApk` **返回之后**（`patchActivityThreadApplication` 内） | **函数内部**：`injectResourcesIntoContext` 之后、`initContentProviders` 之前 |
| `Provider.onCreate` / `Application.onCreate` 的 `application.getPackageName()` | **宿主** | **guest** |

**为什么安全**：`VirtualContext` 不 override `getResources()`/`getAssets()`，仍走 `super` → 同一个 `ContextImpl` ⇒
`injectResourcesIntoContext` 注入的 guest Resources 不丢。

**详见** `docs/架构/架构-进程名与包名身份模型.md` §6.3。

### 8.2 legacy 路径：补 `mAllApplications`

```kotlin
attachBaseContext(application, virtualContext)
addToAllApplications(application, instanceId)   // ← 新增
```

**AOSP 的 `LoadedApk.makeApplication()` 里有 `mActivityThread.mAllApplications.add(app)`** ⇒
framework 路径天然在列表里；**legacy 是反射 `new` 的，不在**。
后果：`handleLowMemory` / `handleTrimMemory` 通过 `collectComponentCallbacks` 遍历该列表 →
legacy 下的 guest Application **收不到回调**。

**实现要点**：`===` 去重（`Application` 没重写 `equals`）；四个出口都写 `mAllApps` breadcrumb。

### 8.3 删掉 `AppBindData.appContext` 的错误写入

**AOSP 的 `AppBindData` 在 Android 8.0 与 Android 35 都只有** `processName` / `appInfo` / `providers` / …
—— **从来没有 `appContext` 字段**（核对两个版本的源码）。原代码一直抛 `NoSuchFieldException`、静默失败。

**改为**：打印 `AppBindData` 的实际字段名（诊断用）。`mInitialApplication` 已覆盖
`AppGlobals.getInitialApplication()` 这条路径。

### 8.4 三处改动都不影响惰性

`ensureGuestApplicationBooted` 的 15 步、两条路径的选择逻辑、`Instrumentation` 换装 —— **一行未动**。

---

## 九、为什么**不**深入模拟 AOSP（2026-12-05 评估，联网核实业界做法）

### 9.1 业界三种 Application 篡改技术

| 技术 | 代表 | 做法 |
| --- | --- | --- |
| **A. 替换 Application 实例**（主流） | VirtualApp hook `handleBindApplication`；DEX 加密壳替换**四个成员**（`mInitialApplication`、`LoadedApk.mApplication`、`LoadedApk.mApplicationInfo.className`、`mBoundApplication`）；XopProtector 额外处理 `mAllApplications` | 换实例 |
| B. 只改 `LoadedApk.mApplicationInfo.className` | — | 让框架自己造 guest Application |
| **C. wrap `Application.mBase`** | **本项目** | 换 base Context |

**为什么本项目需要 C**：VirtualApp/壳框架只要求"Application 跑起来"；我们要求**Context 级路径/包名欺骗**
（`getPackageName()` / `getFilesDir()` / `getSharedPreferences()` 全部走虚拟层）。**C 是必要补充，不是重复造轮子。**
**且 C 的副作用比 A 小**（只换 `mBase`，不动 Application 实例的生命周期/回调）。

### 9.2 四种"深度模拟"方案的评估

| 方案 | 能否实现 | 代价 | 结论 |
| --- | --- | --- | --- |
| **hook `handleBindApplication`**（VirtualApp 路线） | ✅ | 侵入进程启动核心 + **每 AOSP 版本重新适配**（`appContext` 的教训已验证一次）+ **失去惰性 bind 的省资源** | ❌ 不做 |
| **替换 `Instrumentation`** | ⚠️ 时机完美（`newApplication` 之后、Provider 之前），但 **我们的 hook 装得比它晚**（`hookInstrumentationIfNeeded` 在 `handleLaunchActivityItem`，而 `newApplication` 在更早的 `handleBindApplication`） | 需把 hook 点前移到容器 Application 的 `attachBaseContext` | ⚠️ 可评估 |
| **重打包 + 独立 UID**（MultiSpace 路线） | ✅ | **破坏原签名**（支付/银行类不能跑）+ 与"免 root 应用级"定位冲突 | ❌ 不做 |
| 替换 `ActivityThread` | ❌ `final` 且包私有 | — | 不考虑 |

### 9.3 关键论证：方案 A 解决不了真正的痛点

| 现有问题 | 方案 A 能解决吗 |
| --- | --- |
| `Application.mBase` 的 wrap 时机 | ✅ |
| `mBoundApplication.appContext` 不存在 | ✅ |
| **Java 层 I/O 不翻译**（`J26`/`J27` fail） | ❌ **不能** —— 是 hook 覆盖面问题 |
| **G3 让 via 首页/返回键坏** | ❌ **不能** —— 是 hook 语义问题 |
| 性能（惰性 bind 省资源） | ❌ **会变差** |

**⇒ 方案 A 只解决"时机类"，不解决"语义类"。**

### 9.4 为什么**不**篡改 `ContentProvider.onCreate`

**AOSP 的顺序**：`Application.attachBaseContext` → `ContentProvider.onCreate` → `Application.onCreate`。
**`Provider.getContext()` 就是 `Application`**（`installContentProviders(app, ...)` 传的是 app）。

三条篡改路径：

| 方案 | 代价 | 评价 |
| --- | --- | --- |
| hook `installProvider` / `installContentProviders`（private static） | 等于 hook 进程启动核心 | ❌ |
| `installProvider` 之后反射改 `provider.mContext` | **侵入 guest 实例**（改 guest 私有字段） | ⚠️ 破坏透明性 |
| **不篡改，而是让 `Application.mBase` 更早正确** | 见 §8.1 | ✅ **根因修法** |

**而且实测证明 Provider 从来没错**（容器传的是 `virtualContext`，不是 `application`）——
**这个方案从一开始就是不必要的**。

---

## 十、性能与多实例（2026-12-05 讨论结论）

### 10.1 bind 不是性能瓶颈

| 阶段 | 实测 |
| --- | --- |
| `bind start` → `bind complete` | **53ms** |
| `Application.attachBaseContext` → `Activity.onCreate` | **96ms** |

### 10.2 真正的性能问题（按影响排序）

| # | 问题 | 实测 | 根因 |
| --- | --- | --- | --- |
| **1** | **`late_passes=19~34`** | v197: 19；v198: 19（跑完后） | **Kotlin 的 20 秒兜底轮询**（`patch_pass=0` 时也涨） |
| 2 | 库扫描 `libs=830~13203` | 干净安装 830；有缓存 13203 | 全量遍历 `patch_newly_loaded_libraries()` |
| 3 | `maps_lines`（G3 时 18858） | — | proc spoof（G3 已回退） |

### 10.3 多实例能力

| 能力 | 状态 |
| --- | --- |
| **多个不同包的 guest 共存** | ✅ 支持（`applications` Map + `MAX_PROCESS_SLOTS = 10`） |
| **同一个包装两份** | ❌ 不支持 |

**真正的障碍不是惰性 bind**（它恰恰是多实例的前提），而是：

| # | 阻碍 | 影响 | 修复代价 |
| --- | --- | --- | --- |
| **1** | **合成路径不含 instanceId**（`PathKinds` 已登记为**必要偏差**：真机 `/data/user/0/<pkg>` 本身不含实例） | 同包装两份 → 规则 key 冲突 → **数据互串** | 改 `PathKinds` 签名 + **24 条规则** + `VirtualContext`/`PackageManagerProxy` 全部调用点 |
| 2 | `DiagOutput` 目录是进程级全局 | 两 guest 先后 attach → 前者日志落后者目录 | 中 |

**用户 2026-12-05 决定：多实例暂不紧急，不修复。**
