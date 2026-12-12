# FrameworkLoadedApkFactory（代码镜像）

> 路径：`core/virtualization/src/main/java/com/nextvm/core/virtualization/engine/FrameworkLoadedApkFactory.kt`
> 核实基准：容器 `baseline-v150` @ P2-3 块 2-b' / 2026-12-11
> 上游计划：`docs/计划/README.md` §1.0 **P2-3 块 2-b'**

## 职责

**框架 LoadedApk / ClassLoader 的构造与缓存**：`getOrCreateClassLoader`（含 v137/v138/v139 前置保证）、
`createFrameworkLoadedApk`（经 `ActivityThread.getPackageInfoNoCheck`）、两个诊断 witness、`parentChainOf`。

**不负责**：业务流程（启动/停止/安装）、ClassLoader 的**使用**（只负责造）。

## 函数

| 签名 | 作用 | 关键点 |
| --- | --- | --- |
| `getOrCreateClassLoader(instanceId, apkPath)` | 取或建 guest ClassLoader | 先同步 `initNativeHooks`（v138）；再注册 path-fidelity 重定向（v137）；再写 v139 探针；最后 `classLoaders.getOrPut` |
| `createFrameworkLoadedApk(app)` | 框架路径造 LoadedApk | 失败返回 null → 调用方回退手工 `VirtualClassLoader` |
| `frameworkLoadedApkFor(instanceId)` | 查询已建的 LoadedApk | 门面转发 |
| `loadedApkWitness` / `mPackagesWitness`（private） | 身份哈希诊断 | 永不抛 |
| `parentChainOf`（private） | ClassLoader 父链 | 纯函数 |

## 偏差登记

| 偏差 | 内容 | 判定 | 观测 |
| --- | --- | --- | --- |
| **`createFrameworkLoadedApk` 从 private 变 public** | 门面需要转调 | 中性（同包，等价于 internal） | — |
| **`virtualRoot` 改成 `virtualRootProvider`** | 门面的 `lateinit var` 不允许工厂直接赋值 | **必要**（`ensureVirtualRoot()` 保留"未初始化则建目录"语义） | 门面 `ensureVirtualRoot` |
| **`ApplicationInfo` / `splitNames` 用回调注入** | 工厂不持有 `VirtualPackageManagerService` | 必要（少一个跨层依赖） | `applicationInfoOf` / `splitNamesOf` |
| **门面转发率 15% → 18%** | `getOrCreateClassLoader` / `frameworkLoadedApkFor` 变 1 行委托 | 已知取舍：**换来 -305 行与"构造/业务分离"** | `encapsulation.mjs` |

## 约束与坑

1. **v138 的顺序不能改**：`initNativeHooks` 必须在建任何 ClassLoader 之前**同步**完成，否则 Kotlin 规则已注册而 native 表为空 ⇒ 合成 APK 打开失败 ⇒ DexPathList 为空（v136/v137 崩溃）。
2. **v137 的注册顺序不能改**：path-fidelity 重定向必须在建 ClassLoader 之前，否则 DexPathList 缓存成空的（`ClassNotFoundException`）。
3. **v139 探针写独立文件**（不是 `GuestBreadcrumb`）：`GuestBreadcrumb.log()` 在 `begin()` 之前会丢行，撑不过随后的崩溃。
4. **`splitNames` 必须与 `splitSourceDirs` 同步**：VPMS 副本为 null 时 `LoadedApk.getClassLoader` 会 NPE（split guest）。
5. **`sourceDir` 必须用真实沙箱路径**（v142 回退了 v136 的合成路径）：合成路径会让 libart 的 dex 打开绕过重定向。
6. **`className` 取 `app.applicationClassName`**：VPMS 副本为 null 会静默替换成默认 `Application`，打包壳的 Application 永不执行。
7. **测试基线**：全部依赖 Android 反射，纯 JVM 不可测；真机判据是 `bindApplication` 的 `frameworkLoadedApk=` 打点与 `loadedApk=#…` witness。
