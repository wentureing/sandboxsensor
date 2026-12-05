# 调研：Application 篡改技术与 AOSP 机制对照（2026-12-05，联网核实）

- 触发：用户要求"结合 AOSP，联网搜索 Application 篡改技术的相关讨论"
- 目的：确认我们新增的 **wrap `Application.mBase`** 是否偏离业界做法、有没有漏项
- 结论：**业界常规是"替换 Application 实例"，我们额外做了"wrap Application 的 mBase"（原创，因为需要 Context 级欺骗）；
  对照后发现一个漏项：`ActivityThread.mAllApplications` 完全没处理**

## 一、AOSP 侧：Application 是怎么被创建和 attach 的

```
ActivityThread.handleBindApplication
  └─ LoadedApk.makeApplication(forceDefaultAppClass, instrumentation)
       ├─ ContextImpl appContext = ContextImpl.createAppContext(mActivityThread, this)   ← 宿主/guest 的 LoadedApk
       ├─ Application app = mActivityThread.mInstrumentation.newApplication(cl, appClass, appContext)
       │    └─ Application 构造 → attachBaseContext(appContext) → mBase = appContext
       └─ mApplication = app
  └─ context = (ContextImpl) app.getBaseContext()
  └─ mInitialApplication = app
  └─ mAllApplications.add(app)          ← 列表
```

**关键点**（均有 AOSP 源码依据）：

| 事实 | 出处 |
| --- | --- |
| `Application.mBase` 是 `LoadedApk.makeApplication` 里创建的 `ContextImpl` | `LoadedApk.makeApplication` → `ContextImpl.createAppContext` |
| `ActivityThread` 有三处引用 Application：`mInitialApplication` / `mBoundApplication.appContext` / **`mAllApplications`** | [ActivityThread.java](https://android.googlesource.com/platform/frameworks/base/+/67decfa7f80c06f3405d1e868bc40cb18dd1460a/core/java/android/app/ActivityThread.java) |
| `LoadedApk.mApplication` 是第四个引用 | [LoadedApk 源码分析](https://developer.aliyun.com/article/862316) |
| `LoadedApk.mApplicationInfo.className` 决定 `makeApplication` 创建哪个类 | 同上 |

## 二、业界的三种篡改技术

### 技术 A：**替换 Application 实例**（VirtualApp / 壳框架的主流）

代表实现：

| 项目/文章 | 做法 |
| --- | --- |
| **VirtualApp** | hook `ActivityThread.handleBindApplication()`，在方法末尾注入自己的 `bindApplicationNoCheck`，用 `mInstrumentation.callApplicationOnCreate(mInitialApplication)` 走 guest 的 Application |
| **DEX 加密壳**（韩曙亮系列） | 依次替换 **四个成员**：`ActivityThread.mInitialApplication`、`LoadedApk.mApplication`、`LoadedApk.mApplicationInfo.className`、`ActivityThread.mBoundApplication` |
| **XopProtector `ApplicationReplacer`** | 替换 `mBoundApplication`、`mInitialApplication`、**`mAllApplications`** |

原文（DEX 加密系列）：

> 上述四个成员如果不进行替换，就会出现执行错误，替换完成后，即可成功启动应用。

### 技术 B：**只改 `ApplicationInfo.className`**

让框架自己用 guest 的类名创建 Application —— 最"原生"，但需要能改 `LoadedApk` 且要求 guest Application 的构造不依赖容器注入。

### 技术 C：**wrap Application 的 `mBase`**（我们的做法）

把 `Application.mBase` 从 `ContextImpl` 换成 `VirtualContext`，
让 `application.getPackageName()` / `getFilesDir()` / `getSharedPreferences()` 走虚拟层。

## 三、我们的实现对照（当前状态）

| 引用点 | 我们是否处理 | 方式 |
| --- | --- | --- |
| `ActivityThread.mInitialApplication` | ✅ | `ActivityThreadApplicationPatch.apply` |
| `ActivityThread.mBoundApplication.appContext` | ✅ | 同上（设成 **guest Application 实例**，不是 ContextImpl） |
| `LoadedApk.mApplication` | ✅ | `LoadedApkApplicationPatch.apply`（legacy 路径；framework 路径由 `makeApplication` 自己设） |
| `Activity.mApplication` | ✅ | `ActivityThreadHook:1575` |
| `Application.mBase` | ✅ **2026-12-05 新增** | `ActivityThreadApplicationPatch.wrapBaseContext` |
| **`ActivityThread.mAllApplications`** | ❌ **完全没处理** | — |
| `LoadedApk.mApplicationInfo.className` | ⚠️ 间接（`GuestLoadedApkPathInjection` 改 `mApplicationInfo` 的路径字段，**className 可能没改**） | 需确认 |

## 四、漏项分析：`ActivityThread.mAllApplications`

**是什么**：`ActivityThread` 里的 `final ArrayList<Application> mAllApplications`。

**谁读它**：

| 场景 | 影响 |
| --- | --- |
| `ActivityThread.handleLowMemory` / `handleTrimMemory` | 遍历所有 Application 调 `onLowMemory/onTrimMemory` |
| `AppGlobals.getInitialApplication()` | 只用 `mInitialApplication`（不是 `mAllApplications`） |
| guest 反射读 `mAllApplications` | **会看到宿主 Application**（检测面） |

**我们的现状**：`mAllApplications` 里只有**宿主 Application**（因为 guest Application 是我们反射 `new` 的，
或 framework 路径下 `makeApplication` 加进列表的是 guest —— **这点需确认**）。

**如果 framework 路径下 `makeApplication` 真的创建并注册了 guest Application**（列表里有它），
那 `mAllApplications` 就不是漏项；**legacy 路径下（我们反射 new）才需要手动 add**。

**⇒ 待确认**：两条 bind 路径下 `mAllApplications` 的实际内容。

## 五、为什么我们要用"技术 C"（wrap mBase）而不是纯"技术 A"

**VirtualApp/壳框架的目标是"让 guest 的 Application 跑起来"**，所以替换实例就够了。

**我们的目标多一层：让 guest 看到的 Context 是虚拟的**（包名/路径/`/proc` 全都要骗）。
所以：

| 需求 | 技术 A 够吗 | 需要 C 吗 |
| --- | --- | --- |
| guest Application 的类被正确实例化 | ✅ | — |
| `application.getPackageName()` 返回 guest | ❌（`mBase` 仍是宿主 ContextImpl） | ✅ |
| `application.getFilesDir()` 落到沙箱 | ❌ | ✅ |
| `application.getSharedPreferences()` 隔离 | ❌ | ✅ |

**⇒ 技术 C 是我们的必要补充，不是"重复造轮子"。**

**而且技术 C 的副作用比技术 A 小**：
- 技术 A 替换实例 → 需要保证 guest Application 的 `attach` 完整
- 技术 C 只换 `mBase` → `Application` 的生命周期、`registerComponentCallbacks` 都不受影响

## 六、需要补的两件事

| 序 | 事项 | 依据 |
| --- | --- | --- |
| **1** | **确认 `mAllApplications` 的实际内容**（framework 路径 / legacy 路径分别看） | XopProtector 明确替换它；AOSP 里它被 `onLowMemory` 遍历 |
| **2** | 确认 `LoadedApk.mApplicationInfo.className` 是否等于 guest 的 Application 类名 | DEX 加密系列把它列为"必须替换的四个成员"之一；若不对，`makeApplication` 会造出默认 `Application` |

**注意**：`mApplicationInfo.className` 这条在**我们 framework 路径**下其实是**对的**
（`makeApplication` 创建出来的是 guest Application，说明 className 正确）；legacy 路径不需要它。

## 七、与本次修复的关系

本次（`61e2ba9`）新增的 `wrapBaseContext` 属于**技术 C**，业界讨论里**没有直接对应物**
（因为常规虚拟化不要求 Context 级路径欺骗）。

**业界能提供的验证点只有一个**：`mAllApplications` —— 需要确认它。其余四个成员我们已经覆盖。

## 八、引用

- [VirtualApp 的 bindApplication hook（sandbox 技术综述）](https://www.shuzhiduo.com/A/gGdXQOopz4/)
- [DEX 加密：替换 ActivityThread.mInitialApplication](https://cloud.tencent.com.cn/developer/article/2248360)
- [DEX 加密：修改 LoadedApk.mApplicationInfo.className](https://cloud.tencent.cn/developer/article/2248363)
- [LoadedApk.makeApplication 源码（ContextImpl.createAppContext → newApplication）](https://developer.aliyun.com/article/862316)
- [AOSP ActivityThread.handleBindApplication](https://android.googlesource.com/platform/frameworks/base/+/67decfa7f80c06f3405d1e868bc40cb18dd1460a/core/java/android/app/ActivityThread.java)
- [XopProtector ApplicationReplacer（mBoundApplication/mInitialApplication/mAllApplications）](https://raw.githubusercontent.com/xopJack/XopProtector/main/native/src/main/java/com/yqsh/protector/shell/ApplicationReplacer.java)
- [StackOverflow：LoadedApk.makeApplication 与 ActivityThread.handleBindApplication 的 Context 关系](https://stackoverflow.com/revisions/11778a79-287e-46b7-8133-a5c3541a65ea/view-source)
