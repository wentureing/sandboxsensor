# NEXTVM 架构图

本目录只**追踪 `.dot` 源码**，渲染产物（png/svg/pdf）不入库——随时可以重新生成。

## 图

| 文件 | 内容 |
| --- | --- |
| `core-classes.dot` | **核心类图**：12 个核心类，节点面积 ∝ 类行数，边宽 ∝ 引用次数，`A -> B` 表示 A 需要 B，虚线为回指（存在双向依赖） |
| `core-vs-edges.dot` | **核心 vs 边缘**：把核心折叠为一个整体，展示它与 UI 层（feature/*）、系统与服务（native-hook/binder/services/framework）、外部实体（Guest App / 探针 / Android Framework）的关系 |

## 重新渲染

需要 [Graphviz](https://graphviz.org/download/)。

```powershell
$dot = "C:\Program Files\Graphviz\bin\dot.exe"
cd docs\diagrams
& $dot -Tpng core-classes.dot   -o core-classes.png
& $dot -Tpng core-vs-edges.dot  -o core-vs-edges.png

# 矢量图（推荐用于文档嵌入）
& $dot -Tsvg core-classes.dot   -o core-classes.svg
& $dot -Tsvg core-vs-edges.dot  -o core-vs-edges.svg
```

## 数据来源

节点上的「行数 / 函数数」由 `tools/misc/collect-graph-data.py` 从源码统计：

```powershell
python tools/misc/collect-graph-data.py     # 输出 _ref/ShitJumpingVM/_graph.json
```

依赖关系来自「A 的源码里出现 B 的类名」的次数（`\b` 词边界匹配）。**这个统计会把注释和字符串里的提及也算进去**，所以页面上的数字应理解为「耦合强度」而非「编译期依赖」。真正的模块级依赖以 `build.gradle.kts` 的 `project(...)` 为准（见 `docs/records/记录-工程体检.md`）。

## 三、自动生成的图（第三方工具，**只作对照，不作真相源**）

| 文件 | 来源 | 特征 |
| --- | --- | --- |
| `架构-自动生成-gitdiagram-20261210.mmd` | [gitdiagram.com](https://gitdiagram.com/wentureing/shitjumpingvm) 自动生成（2026-12-10 存档） | 5 个分组 / 27 个节点 / 每条边带动词；节点可点回 GitHub 文件 |

### 3.1 它**能**做什么

| 能力 | 说明 |
| --- | --- |
| 主链路一眼可见 | `Host App UI → Virtualization Engine → Binder/Services → Sandbox/Hooks`，适合给新人做 30 秒概览 |
| **交叉验证我们的依赖表** | 图里的边（如 `VirtualEngine → SandboxManager`、`BinderProxyManager → ActivityManagerProxy`、`SystemServiceProxy → VirtualApp`）与 `tools/metrics/module-deps.mjs` 的实测一致 |
| 文件级可点击 | 每个节点链到真实文件，不会像手绘图那样"画了个不存在的类" |

### 3.2 它**看不到**什么（**这就是为什么不能拿它当真相源**）

| 缺失 | 我们的实际 | 后果 |
| --- | --- | --- |
| **`process/` 包整包** | `SlotLeaseRegistry` / `SlotReconciler` / `LaunchPlanner` / `VirtualProcessManager` / **`InstanceRuntime` / `ProcessRuntime`** | 阶段二的全部工作在图上是**空白** |
| **`CmdReceiver`（外部控制通道）** | 27 个 action，INSTALL/LAUNCH/STOP/TASKS/RECONCILE… | 图上看不出"怎么从外部驱动容器" |
| **native 层** | `native-hook.cpp` 8 496 行 + `core/*.cpp` 纯逻辑 + `cpp-core-test` | 图里只有一个 `NativeHookBridge` 节点，看不出 GOT patch / 路径翻译 / `/proc` 伪装在哪 |
| **两条 `startActivity` 入口** | `ActivityManagerProxy`（主路径）与 **`ActivityBinderWrap`**（兜底） | 图上只有前者 ⇒ 会重演 `§17.11` 那种"以为只有一条路"的误判 |
| **`PackageManagerProxy` / `ContentResolverProxy`** | 各 785 / 669 行 | 图里没有 |
| **`VirtualCallerResolver`** | 身份/槽位判定入口 | 图里没有 |
| **进程模型** | 主进程 + `:pN`（guest 改名） | 图是纯类图，没有进程边界 |

### 3.3 三个"看起来对、其实会误导"的地方

1. **分组名称掩盖分层**：`Interception and Services` 把 `core:binder`（L3）与 `core:systemserviceproxy`（L2）放进同一框，看不出 `binder → services` 的方向；
2. **`Sandbox and Hooks` 混了两层**：`SandboxManager`/`VirtualContext`（Java，L1）与 `NativeHookBridge`/`AntiDetectionEngine`（JNI + native）不是一层；
3. **基于 `main` 分支生成**：`origin/main` 停在旧提交（`683c3c5`），**不含** `baseline-v150` 上的三维归属、`adoptOrphans`、`bindEngineHooks`、M3-1 —— 所以图上没有 `process/` 包不只是"聚合粒度"问题，也是**分支问题**。

**⇒ 使用约定**：自动图用于「快速概览 + 交叉验证依赖」，**任何"架构结论"仍以 `docs/架构/` 的核实基准文档为准**；两者不一致时，先查分支与 commit。

### core-classes.dot

```
VirtualEngine 处于中心，出度 11
  ├─ StubRegistry(7)               ← 最强
  ├─ ActivityThreadHook(6)
  ├─ VirtualResourceManager(5)
  ├─ SystemServiceProxyManager(4)
  ├─ VirtualApplicationManager(3)  ← 同时回指 VirtualEngine（双向）
  ├─ VirtualMultiProcessManager(3)
  ├─ VirtualWindowManager(3)
  ├─ NativeHookBridge(3)           ← 同时回指（双向）
  ├─ SandboxManager(3)
  ├─ PackageManagerProxy(2)        ← 同时回指（双向）
  └─ ActivityManagerProxy(1)       ← 同时回指（双向）
```

**读法**：`VirtualEngine` 是唯一的门面，其它类都通过它被访问；虚线回指说明存在「引擎调管理器，管理器回调引擎」的双向耦合——这是当前架构的主要耦合风险点。

### core-vs-edges.dot

**读法**：
- UI 层（5 个模块）全部指向核心（`持有引擎` / `安装卸载` / `配置` …），只额外共享 `core:designsystem`
- 核心分四路下沉到系统与服务：`native-hook.cpp`（GOT/PLT）、`core:binder`（AMS/PMS 代理）、`core:systemserviceproxy`（VPMS/VAMS）、`core:framework`（APK 解析）
- 核心同时**向上拉起 guest**、**向外 hook Android 服务**
- 探针是独立 APK，跑在 guest 内，靠 Android API 观测核心行为
