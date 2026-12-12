# SecNeoLoadProbe.kt —— secneo 加固调查探针

> 代码：`core/virtualization/src/main/java/com/nextvm/core/virtualization/diagnostics/probe/SecNeoLoadProbe.kt`
> 抽取来源：2026-12-04 从 `lifecycle/VirtualApplicationManager.kt`（474 行 / CCN 40）搬出
> 触发：`DebugFlags.SEC_NEO_PROBE`（`debug.nextvm.secNeoProbe`，**默认 false**）

## 职责

对 **secneo 加固**的 guest，在 framework `makeApplication()` 之前，记录该加固壳隐藏了什么：

- guest class loader 的完整 `DexPathList`（含 native 库目录）
- `BaseDexClassLoader.findLibrary("DexHelper")` 能否解析到库
- 通过反射调用 `com.secneo.apkwrapper.H.is(0)` 的结果
- `/proc/self/maps` 前后快照（Java 层视图）与 **内核真实视图**（`NativeHookBridge.readRealMaps`）
- 通过 `/proc/self/mem` 读取 stub 的 bss 槽（sscanf 指针 / payload 偏移 / RC4 key）

**不负责**：
- 让加固壳"跑起来"（那是容器兼容层的职责，见 `设计-常态代码与加固壳兼容层分离.md`）
- 通用 guest 的任何行为（未命中 profile 时**只返回**，一行日志都不写）

**为什么不删**：这 474 行是「secneo 加固如何绕过」的**唯一知识载体**。
其中 v58 的「改写 `ActivityThread.mInitialApplication` / `mBoundApplication.appInfo`」
是可复用于**一类加固应用**的手法。

## 函数

| 函数 | 签名 | 作用 / 前提 |
| --- | --- | --- |
| `run` | `fun run(packageName: String, loadedApk: Any, guestClassLoader: ClassLoader)` | **唯一入口**。仅在 `DebugFlags.SEC_NEO_PROBE` 开启时被 `VirtualApplicationManager.bindViaFrameworkLoadedApk` 调用。内部按 `GuestCompatProfiles` 白名单决定是否深入 |

内部局部函数（都在 `run` 内，不对外）：

| 名字 | 作用 |
| --- | --- |
| `testIs(tag)` | 反射调 `H.is(0)`，结果写 breadcrumb |
| `mapsSnap()` | Java 层 `/proc/self/maps` 快照（`Triple<行数, anonExec 数, 路径集合>`） |
| `bigAnonExec()` | 找 0x80000–0x180000 的匿名可执行段（疑似 payload） |
| `realSnap()` / `logRealSnap()` / `dumpRealMaps()` | 走 native 通道读**内核真实** maps |
| `apkField(name)` / `fieldOf(obj, name)` | 反射读 `LoadedApk` / `ActivityThread` 的私有字段 |
| `replicaOpen(tag, p)` | 复现加固壳的 S1/S2 打开动作（对照实验） |
| `readAt` / `longAt` / `hexOf` | 通过 `/proc/self/mem` 读 bss 槽 |

## 偏差登记

| # | 偏差 | 类型 | 说明 |
| --- | --- | --- | --- |
| 1 | **改写 `ActivityThread.mInitialApplication`**（v58 plant） | **必要** | 加固壳的 payload 注册时通过 ambient application 找 `H`；stub 进程里它是宿主 Application（其 CL 里没有 `H`），必须临时替换成 guest CL 加载的 `AW` 实例。窗口覆盖 `H.a` + maps-after 快照，之后**必须还原**（已在 `finally` 里做） |
| 2 | **临时改线程 `contextClassLoader`**（v56） | **必要** | 同上：让 stub→payload 链在找 classloader 时看到 guest 的 |
| 3 | **主动触发 `H.a`** 的代码已被移除（v63） | **必要** | 早期版本在 `makeApplication` 前主动调 `H.a`，会让 `JNI_OnLoad` 读到 null 静态字段 → `GetObjectClass(NULL)` 在 CheckJNI 下 abort。现改为让自然时序（`attachBaseContext` 设静态字段 → `H.a`）完成 |
| 4 | **`loadLibrary0` 预加载**已移除（v63） | **必要** | 同上：过早加载会在 `H.sApp` 未填充时执行 `JNI_OnLoad` |
| 5 | 对非白名单包**静默返回** | — | 早期版本对所有 guest 都跑 `findLibrary("DexHelper")`；现在由 `GuestCompatProfiles` 控制 |

## 约束与坑

1. **只在 `DebugFlags.SEC_NEO_PROBE=1` 时执行** —— 默认关，因为对普通 guest 是纯开销
   （`findLibrary` 会触发 dex 路径查找），且写入的 `v56 probe` 行会干扰 golden 契约。
2. **观察与改写混在一起**：`run` 里既有只读探测（maps 快照、bss 读取），也有**状态改写**
   （v58 plant）。改写部分必须成对（plant / restore），且 restore 在 `finally` 语义里。
3. **`RealSnap` 是 `internal`**（`diag.dump` 包），本文件在同一模块内可访问。
4. **不写 `virtualRoot`**（用户可见目录）：`dumpRealMaps` 写到 `<filesDir>/files`（沙箱内）。
5. **注释是调查记录**，不要按规则 8 精简 —— 每个 `vNN` 标记对应一次真机实验的结论，
   删掉就丢失"为什么这样做"。
6. **`/proc/self/mem` 读取**依赖内核允许读自身内存（Android 正常）；若被 SELinux 禁，
   该段会走 catch 分支记 breadcrumb，不影响主流程。
7. **该 guest 当前可能已不需要**：若确认不再测试，整文件可删（连同 `DebugFlags.SEC_NEO_PROBE`
   与 `GuestCompatProfiles` 里对应条目）—— 属"删除上游兼容层"，需走变更流程。

## 开关的使用场景（默认关的理由）

| 场景 | 操作 | 产出 |
| --- | --- | --- |
| ① 复现加固壳问题 | `setprop debug.nextvm.secNeoProbe 1` + 启动该 guest | `breadcrumb-<pid>.log` 出现 v53/v55/v56/v58/v59/v61/v63 全套 |
| ② **新加固壳适配**（最有价值） | 同上 + 包名加进 `GuestCompatProfiles` | v58 的 `mInitialApplication` 植入手法可直接复用 |
| ③ 判断某壳是否需要兼容层 | 开开关看 `findLibrary(DexHelper)` 是否为 null | null = 需要兼容层 |
| ④ 验证某次改动没有破坏加固路径 | 开开关跑一次，对比历史 breadcrumb | — |
