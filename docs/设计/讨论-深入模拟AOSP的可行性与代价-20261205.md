# 讨论：深入模拟 AOSP 机制 —— 能否取得 guest 的代码执行权与数据管理能力，以及代价（2026-12-05）

- 触发：用户"检查当前架构路线，然后讨论如果改为深入模拟 AOSP 机制，将 guest 的代码执行权和数据管理能力深入取得，能否实现以及代价"
- 结论先行：
  1. **当前架构是"寄生式"**：guest 跑在容器的进程里，靠 hook 借用框架对象
  2. **"深入模拟 AOSP"= 自己成为 `ActivityThread` 的角色**，技术上可行（VirtualApp 已证明），**但代价是"引入一整套版本适配 + 启动核心风险"**
  3. **代码执行权已经"基本取得"**（ClassLoader/Resources/so 都通）；**数据管理能力是"半取得"**（native 通、Java 层要靠默认关的 G3/javaIo）
  4. **不建议全面转向深度模拟**；建议**只补三个关键点**（见 §六）

## 一、当前架构路线（三层结构）

### 1.1 三根支柱

| 支柱 | 做法 | 现状 |
| --- | --- | --- |
| **① 路径欺骗** | `VirtualContext` 覆写 Context 的路径 getter + native GOT patch 翻译 `libc` 调用 | L1/L2 生效；**Java 层（L3）默认关** |
| **② Guest 装配** | 惰性 bind：首次 launch 时才 `LoadedApk.makeApplication()` / 反射 new Application | framework 路径为主，legacy 为 fallback |
| **③ 进程/组件** | 容器 = 宿主 App；guest = stub 组件（`com.nextvm.app:pN`）；guest 可见身份被改名 | 运行中（改名 + `getRunningAppProcesses` 改写） |

### 1.2 关键设计取舍（有 commit 依据）

| 取舍 | 依据 |
| --- | --- |
| **不做完整 `ActivityThread` 替换** | 上游从一开始就是"寄生"（`7cdcf01`），fork 后没改过方向 |
| **惰性 bind** | `ensureGuestApplicationBooted` 在首次 launch 才装配，省资源 |
| **Java 层 I/O hook 默认关** | v141 开启后 via 完全不可交互（崩 3 次），v147 关回 |
| **WebView 只给真路径** | v139/v137 两次 revert（isolated 进程读不到假路径） |
| **不给系统库整体 patch** | `NS_HOOK_SYSTEM_LIBS=1` 会打崩图形栈 |

## 二、"代码执行权"与"数据管理能力"的现状

### 2.1 代码执行权：**基本已取得**

| 能力 | 状态 | 依据 |
| --- | --- | --- |
| guest 的 ClassLoader 由 framework `LoadedApk` 建 | ✅ | B1/B2（`792ae28`/`40d5f88`） |
| guest 的 Application 由 `makeApplication()` 创建并 attach | ✅ | framework 路径 |
| guest 的 native so 能加载 | ✅ | `NativeLibManager` + GOT patch |
| guest 的 Resources 可用 | ⚠️ 部分 | 需注入 guest `Resources`（`ActivityThreadHook:1553-1565`） |
| guest 的代码**不被容器干扰**地执行 | ❌ | 容器 hook 了 `libc`（GOT）、`Context`、`ActivityManager` 等 —— **这是虚拟化的必要代价** |

### 2.2 数据管理能力：**半取得**

| 能力 | 状态 | 缺口 |
| --- | --- | --- |
| native 层路径翻译（`open`/`stat`/`mkdir`…） | ✅ | app 库的 GOT 被 patch |
| **Java 层 I/O 翻译（`File`/`FileInputStream`）** | ❌ **默认关** | `javaIo=0`；G3（patch `libjavacore`）也回退 |
| `/proc` 伪装 | ✅ | `proc_spoof`（status/stat/maps） |
| 外部存储隔离 | ✅ | `VirtualEnvironmentHook` + native redirection |

**⇒ 数据管理的核心缺口是"Java 层 I/O 不翻译"** —— 这就是 `J26/J27/N11` 一直 fail 的原因。
**且这是刻意关的**（开了会崩 via）。

## 三、"深入模拟 AOSP" 的四种含义

### 方案 A：hook `handleBindApplication`（VirtualApp 路线）

```
ActivityThread.mH (Handler) → 拦截 BIND_APPLICATION
  └─ 自己创建 LoadedApk / ContextImpl / Application
  └─ 自己 installContentProviders
  └─ 自己 callApplicationOnCreate
```

| 维度 | 评估 |
| --- | --- |
| **能否实现** | ✅ 可以（VirtualApp、DEX 加密壳都这么做） |
| **取得什么** | **完整时机控制**：`Application.mBase` 在 Provider 之前就正确；`mAllApplications` 可自定义 |
| **代价 1** | **侵入进程启动核心**：这里出错 = guest 进程起不来（且栈里是框架代码，难定位） |
| **代价 2** | **版本适配**：`AppBindData` 字段、`installProvider` 签名、`ContextImpl.createAppContext` 在各版本都不同（我们今天已经踩到 `appContext` 不存在） |
| **代价 3** | **与"惰性 bind"冲突**：`handleBindApplication` 是进程启动必走，无法惰性 |
| 结论 | ❌ **不做** |

### 方案 B：替换 `Instrumentation`（部分接管）

| 维度 | 评估 |
| --- | --- |
| **能否实现** | ⚠️ 部分。`newApplication` 的 override 时机完美，但**我们的 hook 装得比它晚**（`hookInstrumentationIfNeeded` 在 `handleLaunchActivityItem`，而 `newApplication` 在更早的 `handleBindApplication`） |
| 除非 | 把 Instrumentation 的替换提前到 `JNI_OnLoad` / `Application.attachBaseContext`（容器自己的 Application） |
| 代价 | 提前替换意味着**容器自己的 Application 也会被这个 Instrumentation 管**（风险） |
| 结论 | ⚠️ **理论上可行，但需要把 hook 点前移到容器 Application 的 `attachBaseContext`** —— 这是一个可评估的小改动 |

### 方案 C：多进程 + 独立 UID（MultiSpace 路线）

搜索结果里的 [MultiSpace](https://github.com/duskstarxiao/multispace) 走"重新打包 APK + 独立 UID"。

| 维度 | 评估 |
| --- | --- |
| **能否实现** | ✅ 可以，但**需要重打包**（改包名、重签名、16KB 页对齐） |
| **取得什么** | **真正的系统级隔离**（UID 不同、`/data/data/<pkg>` 天然独立） |
| **代价 1** | **破坏原签名** → 依赖签名校验的 app（支付/银行）无法运行 |
| **代价 2** | 每次安装 guest 都要重打包（耗时、占空间） |
| **代价 3** | 与"免 root、应用级"的定位冲突（这是"分发级"方案） |
| 结论 | ❌ **不做**（与项目定位不符） |

### 方案 D：完整替换 `ActivityThread`

| 维度 | 评估 |
| --- | --- |
| 能否实现 | ❌ `ActivityThread` 是 `final` 且包私有，无法替换 |
| 结论 | 不考虑 |

## 四、如果走方案 A（深度模拟），能得到什么

| 现在的问题 | 方案 A 能解决吗 |
| --- | --- |
| `Application.mBase` 晚于 `ContentProvider.onCreate` | ✅ 能（自己控制顺序） |
| `mBoundApplication.appContext` 不存在 | ✅ 能（自己构造 `AppBindData` 时用存在的字段） |
| Java 层 I/O 不翻译（`J26/J27/N11` fail） | ❌ **不能** —— 那是 hook 覆盖面问题，不是时机问题 |
| via 首页/返回键（G3 的两个缺陷） | ❌ 不能 —— 同样是 hook 语义问题 |
| 性能（惰性 bind 省资源） | ❌ **会变差**（每个 guest 进程启动都要走全量接管） |

**⇒ 方案 A 只解决"时机类"问题，不解决"语义类"问题。**

## 五、代价量化（方案 A 的工程量）

| 项 | 量 |
| --- | --- |
| 需要 hook 的点 | `ActivityThread.mH` 的 `BIND_APPLICATION`（1 处，但要替换整个消息处理） |
| 需要自己实现 | `bindApplication` 的 20+ 步（`LoadedApk` 建、`Application` 建、Provider 装、`onCreate` 调） |
| 版本适配 | Android 8/9/10…15 的 `AppBindData` 字段差异、`installProvider` 签名差异 |
| 回归风险 | 每一处 AOSP 版本升级都可能崩（**今天已用 `appContext` 的教训验证过一次**） |
| 预计工作量 | 按当前节奏 **≥ 3 周**，且之后每次 AOSP 升级都要复核 |

**对比：当前方案解决同类问题的成本**
| 问题 | 当前方案 | 方案 A |
| --- | --- | --- |
| Provider 时机 | 探针按入口分套件（1 天） | 接管 bindApplication（3 周） |
| `mAllApplications` | 单独补一次（半天） | 自然解决 |

## 六、建议：**不全转，只补三个关键点**

| 序 | 补什么 | 收益 | 成本 |
| --- | --- | --- | --- |
| **1** | **`mAllApplications` 补一次**（legacy 路径手动 add） | 消除检测面 + `onLowMemory` 正确 | 半天 |
| **2** | **`Instrumentation` 替换提前到容器 Application 的 `attachBaseContext`** | 拿到 `newApplication` 的完美时机（Provider 之前） | 1–2 天（需评估对容器自身的影响） |
| **3** | **Java 层 I/O 的"安全子集"**（只 patch `open/openat/stat` 等只读符号，先不碰写） | 可能让 `J26/J27` 真 ok 而不崩 via | 需实验（G3 已回退过一次） |

**第 2 点是唯一"接近深度模拟"的改动，但它是局部的**（只换 Instrumentation 的安装时机）。

## 七、一句话回答

> **"深入模拟 AOSP"能把"时机类问题"全部解决，但代价是"接管进程启动核心 + 每个 Android 版本重新适配 + 失去惰性 bind 的省资源优势"。**
> **而它解决不了真正的痛点**（Java 层 I/O 不翻译、G3 会让 via 崩）—— 那些是 **hook 语义**问题，不是**时机**问题。
> **所以：不值得全面转向。建议只补 `mAllApplications`、提前 Instrumentation 替换、以及 Java I/O 的安全子集三项。**

## 八、与已有结论的一致性检查

| 已有结论 | 本文是否冲突 |
| --- | --- |
| `架构-迭代史与设计意图.md` §三「已做过不要再做」12 条 | ✅ 不冲突（本文没重提那些） |
| 「JavaIoHooks 默认关」（v147） | ✅ 一致（§六.3 说"只读子集"，需实验） |
| 「WebView 只给真路径」 | ✅ 一致 |
| 「惰性 bind 省资源」 | ✅ 一致（§五 指出方案 A 会失去这个优势） |
