# 讨论：Provider 篡改 / Android 15 支持 / hook Application.attach / 惰性 bind 设计（2026-12-05）

- 触发：用户四问
- 核心结论：**①不建议篡改 Provider ②`appContext` 不是 Android 15 的问题——它从来不存在 ③不值得 hook `Application.attach` ④惰性 bind 的设计是"首次 launch 才装配 guest Application"**

## 一、能否篡改 `ContentProvider.onCreate`？

### 1.1 AOSP 里 Provider 的 context 是谁

```
ActivityThread.handleBindApplication
  ├─ app = data.info.makeApplication(...)          → Application.attachBaseContext
  ├─ installContentProviders(app, data.providers)
  │    └─ installProvider(context = app, ...)
  │         └─ localProvider.attachInfo(app, info)
  │              └─ mContext = app                  ← **Provider 的 context 就是 Application**
  └─ mInitialApplication.onCreate()
```

**顺序**（多份资料一致，[阿里云源码分析](https://developer.aliyun.com/article/1543928)、[DEX 加密系列](https://cloud.tencent.com.cn/developer/article/2248369)）：

```
Application 构造 → attachBaseContext → ContentProvider.onCreate → Application.onCreate → Activity.onCreate
```

**⇒ Provider 拿到的 context 是 `Application` 对象本身。**
`Provider.getContext().getPackageName()` = `Application.getPackageName()` = `Application.mBase.getPackageName()`。

### 1.2 三条篡改路径及其代价

| 方案 | 做法 | 代价 | 评价 |
| --- | --- | --- | --- |
| **A** | hook `ActivityThread.installProvider` / `installContentProviders`（private static） | 需要 hook 进程启动核心 | ❌ 不比 hook `Application.attach` 便宜 |
| **B** | `installProvider` 之后反射改 `provider.mContext` | **侵入 guest 实例**（`mContext` 是 Provider 的私有字段） | ⚠️ 可行但破坏透明性 |
| **C** | **不篡改 Provider，而是让 `Application.mBase` 更早正确** | 见 §三 | ✅ **根因修法** |

**⇒ 不建议篡改 `ContentProvider.onCreate`**：
1. Provider 是 guest 的类，改它等于"替 guest 打补丁"，破坏透明性
2. 根因是 `Application.mBase` wrap 太晚 —— **提前 wrap 就同时解决 Provider 与 Activity**

## 二、Android 15 是否要额外支持？

### 2.1 **不是 Android 15 的问题：`AppBindData.appContext` 从来不存在**

核对三个版本的 AOSP 源码：

| 版本 | `AppBindData` 字段 |
| --- | --- |
| [Android 8.0](http://androidxref.com/8.0.0_r4/xref/frameworks/base/core/java/android/app/ActivityThread.java?r=dc6b635cfa440454985461444c3cf1da8078cee1#4) | `PackageInfo info; String processName; ApplicationInfo appInfo; ...` |
| [Android 35](https://android.googlesource.com/platform/prebuilts/fullsdk/sources/+/refs/heads/androidx-leanback-release/android-35/android/app/ActivityThread.java) | `String processName; ApplicationInfo appInfo; String sdkSandboxClientAppVolumeUuid; Configuration config; ...` |

**⇒ `appContext` 字段在 `AppBindData` 上从来没有过。**

我们代码里的这段：

```kotlin
val ctxField = fieldOf(bindData.javaClass, "appContext")   // ← 一直是 NoSuchFieldException
ctxField.set(bindData, application)
```

**是抄 VirtualApp 时的错误假设**（VirtualApp 的 `AppBindData` 可能是它自己的类，不是 AOSP 的）。

**⇒ 处置：直接删掉这段**（`mInitialApplication` 已经覆盖了 `AppGlobals.getInitialApplication()` 这条路径）。

### 2.2 Android 15 真正需要额外关注的点

| 项 | 说明 |
| --- | --- |
| `AppBindData` 新增 `sdkSandboxClientAppVolumeUuid` | 与虚拟化无关 |
| `mAllApplications` 仍存在 | 我们没处理（见 §五） |
| `ActivityThread.mBoundApplication` 类型仍是 `AppBindData` | 没变 |

**结论：不需要为 Android 15 做特殊适配，只需要删掉错误代码。**

## 三、`appBase-wr` 时机：值不值得 hook `Application.attach`？

### 3.1 为什么不值得

| 维度 | 评估 |
| --- | --- |
| **必须的入口** | `ActivityThread.mH.handleMessage` 的 `H.BIND_APPLICATION`（因为 `Application.attach` 在 `handleBindApplication` 内部） |
| **侵入性** | **极高** —— `handleBindApplication` 是进程启动核心，改错就全崩（且 `mH` 是 `Handler`，要换 `mCallback` 或子类） |
| **收益** | Provider 的 `getPackageName()` 正确 —— **真实 app 极少在 Provider 里读包名** |
| 现有替代 | 探针按入口分套件（Provider 入口不跑路径类项） |

**⇒ 不值得。**

### 3.2 但有一个"中间方案"没被讨论过

**`Application.attachBaseContext` 是 `protected`，`Application` 是 guest 的类** —— 我们无法改。

**`Instrumentation.newApplication` 是 public** —— `LoadedApk.makeApplication` 内部调用它。
**hook 它比 hook `handleBindApplication` 便宜**：
- `Instrumentation` 我们已经换成了 `NextVmInstrumentation`（`ActivityThreadHook:1375`）
- 但它只在 `callActivityOnCreate` 上有 override，**`newApplication` 没 override**

**如果 override `Instrumentation.newApplication(cl, className, context)`**：
```kotlin
override fun newApplication(cl: ClassLoader?, className: String?, context: Context?): Application {
    val app = super.newApplication(cl, className, context)
    // 此时 app.mBase = context（宿主 ContextImpl），可以立刻换
    wrapApplicationBase(app, ...)
    return app
}
```

**优点**：
- **时机完美**：`newApplication` 之后、`ContentProvider.onCreate` 之前
- **不改 `handleBindApplication`**
- 我们**已经**有 `NextVmInstrumentation`

**缺点**：
- `NextVmInstrumentation` 是在 **guest 进程**里替换的（`hookInstrumentationIfNeeded`），而 `newApplication` 在 `handleBindApplication` 时调用 —— **那时我们的 hook 装了没有？**
- **关键时序**：`hookInstrumentationIfNeeded()` 在 `handleLaunchActivityItem`（L658）里调用，**晚于** `handleBindApplication`（进程启动时）

**⇒ 这条路也走不通**（同样的时序问题）。

### 3.3 结论

| 方案 | 可行性 | 判断 |
| --- | --- | --- |
| hook `handleBindApplication` | 可行但侵入核心 | ❌ 不值得 |
| override `Instrumentation.newApplication` | **时机对了但 hook 装得太晚** | ❌ 做不到 |
| **探针按入口分套件** | 零风险 | ✅ **推荐** |

**⇒ 接受"Provider 在 wrap 之前"这个事实，用探针侧的表达方式区分。**

## 四、当前惰性 bind 的设计细节

### 4.1 触发时机

```
ActivityThreadHook.handleLaunchActivityItem（第一次 launch stub）
  └─ L640: engine.ensureGuestApplicationBooted(instanceId, targetPackage, apkPath)
```

**⇒ 只有"第一次要 launch 某个 guest 的 Activity"时才装配它的 Application。**

### 4.2 幂等保证

```kotlin
fun ensureGuestApplicationBooted(...) {
    if (applicationManager.getApplication(instanceId) != null) {
        Timber.d("Guest Application already booted for $instanceId")
        return          // ← 已经装配过就跳过
    }
    ...
}
```

### 4.3 装配内容（从代码看）

```kotlin
val classLoader = getOrCreateClassLoader(instanceId, apkPath)
val virtualContext = VirtualContext(base = context, instanceId, packageName, sandboxManager)
    .also { it.setGuestClassLoader(classLoader) }
setupBinderInterceptor(virtualContext, instanceId, packageName)
// ... 后续创建 guest Application 并 attach 到 virtualContext
```

**注意**：这里的 `base = context` 是 **`VirtualEngine.context`（宿主 Application context）**，
与 `bindViaFrameworkLoadedApk` 用的 `LoadedApk` → `ContextImpl.createAppContext` 不同。

### 4.4 设计意图（为什么惰性）

| 目标 | 惰性 bind 的好处 |
| --- | --- |
| **不需要常驻** | 容器进程启动时不装配任何 guest（省 CPU/内存） |
| **按需** | 只有真的启动某个 guest 的界面才付出装配成本 |
| **避免启动风暴** | 多 guest 时不会在容器启动阶段全部 bind |

**代价**（本轮暴露的）：
| 代价 | 说明 |
| --- | --- |
| **晚于 AOSP 的 Provider 初始化** | `Application.mBase` 在 `ContentProvider.onCreate` 之后才 wrap |
| Provider 拿到的 context 是"半成品" | `getPackageName()` 返回宿主 |

### 4.5 两条 bind 路径与惰性 bind 的关系

| 路径 | 触发 | 说明 |
| --- | --- | --- |
| `bindViaFrameworkLoadedApk` | `ensureGuestApplicationBooted` → `applicationManager.bindApplication` | framework 路径（主力） |
| legacy `bindApplication` | 同上，framework 失败时回退 | 反射 new Application |

**⇒ "惰性"是 `ensureGuestApplicationBooted` 这一层决定的，与走哪条 bind 路径无关。**

## 五、附带：`mAllApplications` 仍未处理

AOSP `ActivityThread`（[源码](https://android.googlesource.com/platform/frameworks/base/+/54b6cfa9a9e5b861a9930af873580d6dc20f773c/core/java/android/app/ActivityThread.java)）：

```java
final ArrayList<Application> mAllApplications = new ArrayList<Application>();
```

**框架路径下 `makeApplication` 会把 guest Application 加进去**（因为它是框架创建的）→ 可能是对的。
**legacy 路径下（我们反射 new）需要手动 `add`** → 可能缺。

**待实测**：两条路径下 `mAllApplications` 的内容。

## 六、四问汇总结论

| # | 问题 | 结论 |
| --- | --- | --- |
| 1 | 能否篡改 `ContentProvider.onCreate` | **不建议**。三条路径都不比"提前 wrap"便宜；根因在 `Application.mBase` 的时机 |
| 2 | Android 15 是否要额外支持 | **不需要**。`AppBindData.appContext` 从来不存在，是我们的代码写错了，直接删 |
| 3 | 值不值得 hook `Application.attach` | **不值得**（要 hook `handleBindApplication`，侵入核心）；`Instrumentation.newApplication` 时机对但 hook 装得太晚 |
| 4 | 惰性 bind 的设计 | 首次 launch 才装配；好处是省资源，代价是晚于 AOSP 的 Provider 初始化 |
