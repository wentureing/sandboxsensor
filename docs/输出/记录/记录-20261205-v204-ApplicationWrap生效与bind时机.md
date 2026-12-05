# 记录：v204（`61e2ba9` + `ea0cc9b`）—— `getPackageName` 两条路径都修好，但暴露 bind 时机问题（2026-12-05）

- 容器：`container-baseline-v150-61e2ba9`（v204，含 `Application.mBase` wrap）
- 探针：`probe-main-ea0cc9b`（双入口写不同文件）
- **核心结论**：`env.packageName` 两条路径都是 guest ✅；但 **`appBase-wr` 晚于 `ContentProvider.onCreate`** ⇒ Provider 那份报告里的路径类项仍是"假 ok"

## 一、两份报告（首次能区分来源）

| 项 | `probe-report.json`（Activity 入口） | `probe-report-provider.json`（Provider 入口） |
| --- | --- | --- |
| `ctxClass` | `com.sandbox.probe.ProbeActivity` | `com.sandbox.probe.ProbeApplication` |
| **`packageName`** | **`com.sandbox.probe`** ✅ | **`com.sandbox.probe`** ✅ |
| **`identityReady`** | **`true`** ✅ | **`true`** ✅ |
| `baseContextClass` | `VirtualContext` ✅ | `VirtualContext` ✅ |
| entries | 106（ok=94 / fail=**5**） | 106（ok=97 / fail=**2**） |
| fail | `J26`、`J27`、`N11`、`P28`、`H8` | 只有 `P28`、`H8` |

### 1.1 关键差异：`J26` 用的路径

| 报告 | `J26` |
| --- | --- |
| Activity | **fail**：`/data/data/com.sandbox.probe/files/literal.txt: ENOENT` ← **guest 路径，真实状态** |
| Provider | **ok**：`path=/data/data/com.**nextvm.app**/files/literal.txt` ← **宿主路径，假 ok** |

**⇒ Provider 的 `ProbeRunner.pkg` 是宿主，Activity 的是 guest。**

## 二、时序真相：我们的 bind 晚于 AOSP 的 Provider 初始化

### 2.1 AOSP 的顺序

```
ActivityThread.handleBindApplication
  ├─ LoadedApk.makeApplication → Application.attach → attachBaseContext   ← timeline: Application.attachBaseContext
  ├─ installContentProviders(app, ...) → ContentProvider.onCreate         ← timeline: ContentProvider.onCreate (+3ms)
  └─ mInitialApplication.onCreate()                                       ← timeline: Application.onCreate (+7ms)
```

### 2.2 我们的 bind 是**惰性**的

```
handleLaunchActivityItem → engine.ensureGuestApplicationBooted(...)
  └─ VirtualApplicationManager.bindViaFrameworkLoadedApk
       ├─ framework makeApplication enter      [+22ms]
       ├─ v138-appctx                          [+37ms]
       └─ appBase-wr OK                        [+38ms]   ← Application.mBase 在这里才换
```

**⇒ `ContentProvider.onCreate` 发生在 `appBase-wr` 之前**（Provider 由 AOSP 在 bind 阶段创建，
而我们的 `appBase-wr` 在自己的惰性 bind 里）。

**⇒ Provider 拿到的 `Application.mBase` 还是宿主 `ContextImpl` ⇒ `Provider.getContext().getPackageName()` = 宿主。**

### 2.3 这解释了"假 ok"的第二个来源

| 来源 | 机制 |
| --- | --- |
| 之前发现的 | `getPackageName()` 在早期窗口返回宿主（Activity 未 wrap 时） |
| **本次发现** | **`appBase-wr` 晚于 `ContentProvider.onCreate`** ⇒ Provider 入口的 `pkg` 是宿主 |

**⇒ Provider 入口的路径类项（`J26/J27`、`N13-N15`）在 wrap 生效前就跑了，结果是宿主路径 → 假 ok。**

## 三、另外两个真实缺陷

### 3.1 `mBoundApplication.appContext` 字段不存在（Android 15）

```
[+37ms] v138-appctx mInitialApplication com.nextvm.app -> com.nextvm.app ;
        mBoundApplication.appContext failed: NoSuchFieldException
```

- `mInitialApplication` 替换成功（`before` 显示宿主是因为日志在 wrap 之前打的）
- **`appContext` 字段名在 Android 15 的 `AppBindData` 里已不存在** ⇒ 这一步一直静默失败

**影响**：`ActivityThread.mBoundApplication.appContext` 仍指向宿主 ContextImpl。
虽然 `mInitialApplication` / `LoadedApk.mApplication` 已替换，但**走 `mBoundApplication.appContext` 的代码会拿到宿主**。

**待办**：查 Android 15 的 `AppBindData` 实际字段名（可能是 `appContext` 被内联或改名）。

### 3.2 `env.entry` 被静态变量覆盖

```java
private static volatile String sEntry = "unknown";
```

两个入口的线程共用 `sEntry`：
- Provider 线程 `setEntry("provider")` → Activity 线程 `setEntry("activity")`（覆盖）
- Provider 线程生成 `env` 时读到 `"activity"`

**实测**：`probe-report-provider.json` 的 `env.entry` = **`activity`**（错）。

**修法**：`entry` 应该作为 `ProbeRunner` 的**构造参数**（每个 runner 独立），不放在 `Report` 的静态字段里。

## 四、修复清单

| # | 问题 | 修法 | 优先级 |
| --- | --- | --- | --- |
| **1** | `env.entry` 被覆盖 | 改成 `ProbeRunner` 构造参数 | 低（只影响标注） |
| **2** | `mBoundApplication.appContext` 字段名 | 查 Android 15 `AppBindData` 源码，改字段名或换成遍历字段 | 中 |
| **3** | **`appBase-wr` 晚于 `ContentProvider.onCreate`** | **架构性**：见 §五 | **高** |

## 五、`appBase-wr` 时机问题（架构性，需要决策）

**现状**：容器的 bind 是惰性的（在第一次 Activity launch 时触发），晚于 AOSP 的 `installContentProviders`。

**三种修法**：

| 方案 | 做法 | 风险 |
| --- | --- | --- |
| **A** | 在 `Application.attachBaseContext` 时（hook `Application.attach`）就 wrap | 需要 hook Application 的 attach，侵入性大 |
| **B** | 接受现状，**在文档里写明"Provider 入口的路径类项不可信"** | 零风险，但探针的 Provider 报告价值下降 |
| **C** | **探针侧：Provider 入口不跑路径类项**（只跑 Provider 阶段能测的） | 探针改动，但语义更清晰 |

**推荐 B + C**：
- 容器不改（惰性 bind 是有意的设计，为了减少启动开销）
- 探针按入口分套件：Provider 入口跑"Provider/Application 阶段项"，Activity 入口跑全量

## 六、本轮成果

| 项 | 结果 |
| --- | --- |
| **`Application.mBase` wrap** | ✅ 生效（两份报告 `baseContextClass = VirtualContext`） |
| **`getPackageName()`** | ✅ 两条路径都返回 guest |
| **探针双入口分离** | ✅ 两份报告可区分（虽然 `entry` 字段还有 bug） |
| 探针整体 | Activity 入口 106 项 ok=94（fail 全是 G3 关闭的预期） |

## 七、取证

- `probe-reports/c-61e2ba9/probe-report.json`（Activity，`J26` fail，真实）
- `probe-reports/c-61e2ba9/probe-report-provider.json`（Provider，`J26` ok 假 ok）
- breadcrumb：`appBase-wr OK` [+38ms]、`wrapActivityContext OK` [+98ms]、`mBoundApplication.appContext failed: NoSuchFieldException` [+37ms]
