# 计划：`core:virtualization` 分包与层次迁移（下一步）

- 日期：2026-12-11
- 触发：`core:virtualization` 17 622 行（15 模块中占 33%），需明确"继续分包"与"层次迁移"的方向
- 状态：**计划（未实施）**
- 关联：`docs/计划/README.md` §1.0、`AGENTS.md` 规则 7（拆分判据不看行数）

---

## 一、现状（2026-12-11，容器 `9a1eb53`）

| 包 | 文件 | 行数 | Top 文件 |
| --- | --- | --- | --- |
| **engine** | 14 | **5 521** | `VirtualEngine` 2 297 / **`ActivityThreadHook` 1 905**（两者占 76%） |
| **lifecycle** | 19 | **5 133** | `VirtualApplicationManager` 1 245 / `VirtualResourceManager` 1 000（占 44%） |
| **diag** | 16 | **3 056** | `LoginProbes` 575 / `SecNeoLoadProbe` 496 |
| **process** | 12 | **1 500** | 最大 ~230（已拆干净） |
| **window** | 1 | **714** | `VirtualWindowManager` |

**四个文件占 36.6%**：`VirtualEngine` + `ActivityThreadHook` + `VirtualApplicationManager` + `VirtualResourceManager` = 6 447 行。

---

## 二之一、到底"拆出什么"（详细说明）

> 用户问："是将原有混杂的什么拆出" —— 逐项回答。

### V-1：拆出「系统服务替身」→ `core:systemserviceproxy`

**原来混杂在哪**：`core:virtualization` 这个模块里同时住着两类完全不同的东西：

| 类型 | 例子 | 它其实属于哪一层 |
| --- | --- | --- |
| **引擎编排** | `VirtualEngine` / `lifecycle/*` / `SlotStateService` | L4 virtualization（容器自己的逻辑） |
| **系统服务替身** | `VirtualWindowManager` / `VirtualResourceManager` / `VirtualConfigurationManager` | **L2 services**（和 `VirtualGmsManager` / `VirtualNetworkManager` / `VirtualPermissionManager` 同类） |

**为什么这是"混杂"**：`VirtualWindowManager` 做的事是"替身 WindowManager"（改窗口参数、insets、PiP），
它**不依赖任何 virtualization 的内部状态**（实测 import 只有 `core.common.runSafe`）。
把它留在 virtualization，等于让 L4 模块背着一堆 L2 的活。

**拆出什么**：

| 文件 | 行数 | 依赖证据 |
| --- | --- | --- |
| `window/VirtualWindowManager.kt` | 714 | 仅 `core.common.runSafe` |
| `lifecycle/VirtualResourceManager.kt` | 1 000 | 仅 `core.common`（AndroidCompat/findField/findMethod/runSafe） |
| `lifecycle/VirtualConfigurationManager.kt` | 452 | **零** nextvm 依赖 |

**拆完的效果**：`virtualization` **-2 166 行**（17 622 → ~15 456）；`services` 8 539 → ~10 705；
`virtualization/window/` 目录清空。

### V-2：拆出「Java 反射 hook 实现」→ `engine/hook/`

**原来混杂在哪**：`engine` 包的 14 个文件平铺，其中两个各占 ~2 000 行，但职责完全不同：

| 文件 | 行数 | 职责 |
| --- | --- | --- |
| `VirtualEngine` | 2 297 | **编排**（决定何时 launch/stop/attach） |
| **`ActivityThreadHook`** | **1 905** | **hook 实现**（反射替换 `ActivityThread.mH` / `mPackages` / `Instrumentation`） |

**为什么这是"混杂"**：hook 实现是"怎么骗过框架"，编排是"什么时候做什么"。
两者放同一层，读者要在一个 14 文件平铺的目录里区分。

**拆出什么**：`engine/ActivityThreadHook.kt` → `engine/hook/ActivityThreadHook.kt`（只改 package）。

**拆完的效果**：`engine` 根目录 14 → 13 个文件，且新增明确的 `hook/` 子包语义。

### V-3：拆出「引擎协作者」→ `engine/orchestrate/`

**原来混杂在哪**：P2-3 拆出的 6 个协作类与 `VirtualEngine` **平铺在同一层**：

| 类 | 职责 | 与 VirtualEngine 的关系 |
| --- | --- | --- |
| `SlotStateService` | 状态查询/收养/回收 | 被门面调用 |
| `WindowCloser` | L1 关窗 | 被门面调用 |
| `InstalledAppsRepository` | 已安装实例 | 被门面调用 |
| `FrameworkLoadedApkFactory` | LoadedApk/CL 构造 | 被门面调用 |
| `LaunchIntentSpec` / `LaunchIntentBuilder` | Intent 契约 | 被门面调用 |

**为什么这是"混杂"**：它们**都是门面的协作者**（门面调它们，它们不互相调），
平铺在 `engine` 根目录会让"谁是门面、谁是协作"看不出来。

**拆出什么**：6 个类 → `engine/orchestrate/`（只改 package + import）。

**拆完的效果**：`engine` 结构变成：

```
engine/
  VirtualEngine.kt        ← 唯一门面
  hook/                   ← hook 实现
  orchestrate/            ← 6 个协作者
```

---

## 二、六个问题（按危害排序）

| # | 问题 | 证据 |
| --- | --- | --- |
| **1** | `engine` 包里混着"编排"与"hook 实现" | `ActivityThreadHook` 1 905 行是 Java 层 hook（替换 `ActivityThread.mH` / `mPackages`），与 `VirtualEngine` 的编排职责不同 |
| **2** | 三个"系统服务替身"分在两个包 | `VirtualWindowManager`(window/714) / `VirtualResourceManager`(lifecycle/1000) / `VirtualConfigurationManager`(lifecycle/452) 概念同类 |
| **3** | `VirtualApplicationManager` 1 245 行仍是巨石 | 已经过一轮拆分（4 540 → 1 245），剩余仍是"Guest 应用装配"的多职责混合 |
| **4** | `VirtualEngine` 2 297 行 | 已拆 5 个协作类（状态/窗口/Intent/LoadedApk/已安装），剩余是"initialize 编排 + launchApp/stopApp" |
| **5** | `diag` 包 3 056 行里两个探针占 1 071 | `LoginProbes`(575) / `SecNeoLoadProbe`(496) 是特定目标的诊断，与通用 diag 不同生命周期 |
| **6** | 包内没有子包 | 所有包都是扁平结构，`engine` 14 个文件平铺 |

---

## 三、层次迁移：三个"服务替身"下移到 `core:systemserviceproxy`

### 3.1 依赖证据（决定能不能迁）

| 文件 | 对 `com.nextvm.*` 的依赖 | 能否下移 |
| --- | --- | --- |
| `window/VirtualWindowManager.kt` | **仅 `core.common.runSafe`** | ✅ 可 |
| `lifecycle/VirtualResourceManager.kt` | 仅 `core.common`（AndroidCompat/findField/findMethod/runSafe） | ✅ 可 |
| `lifecycle/VirtualConfigurationManager.kt` | **零** nextvm 依赖 | ✅ 可 |
| `engine/ActivityThreadHook.kt` | `core.common` + `core.model` | ⚠️ 可编译，但**语义不合适**（见 3.3） |

`core:systemserviceproxy` 是 L2、`core:virtualization` 是 L4；`virtualization` 已 `implementation(project(":core:systemserviceproxy"))` ⇒ 下移**不产生反向依赖**。

### 3.2 为什么是 `core:systemserviceproxy` 而不是新建包

`core:systemserviceproxy` 已有 8 539 行、内容就是"系统服务的替身"（`VirtualGmsManager` / `VirtualNetworkManager` / `VirtualPermissionManager` / `VirtualPackageManagerService` …）。三个替身与它们同类，放一起概念一致。

**迁移后**：`virtualization` 17 622 → **~15 456**；`services` 8 539 → **~10 705**。

### 3.3 为什么 `ActivityThreadHook` **不**迁 `core:hook`

`core:hook` 是 **C++ native hook**（`hooks_*.cpp` + `NativeHookBridge` + `d_ptr` 补丁），L1 层。
`ActivityThreadHook` 是 **Java 反射 hook**，且要读 `VirtualApplicationManager`/`VAMS` 的状态 ⇒ 迁过去会形成 `hook → virtualization` 反向依赖。

**正确做法**：留在 `virtualization`，但建 **`engine/hook/` 子包**（见 §4）。

---

## 四、继续分包（virtualization 内部）

| 新子包 | 搬入 | 行数 | 理由 |
| --- | --- | --- | --- |
| **`engine/hook/`** | `ActivityThreadHook` + 未来其它 Java 层 hook | 1 905 | 与"编排"分离，`engine/` 根只留 `VirtualEngine` + 协作类 |
| **`engine/orchestrate/`** | `SlotStateService` / `WindowCloser` / `LaunchIntentSpec` / `LaunchIntentBuilder` / `FrameworkLoadedApkFactory` / `InstalledAppsRepository` | ~900 | 这些是"引擎的协作者"，与 `VirtualEngine` 同包会让 14 个文件平铺 |
| `lifecycle/` 保持 | — | 5 133 | 迁走两个替身后降到 ~3 681 |
| `diag/` 保持 | — | 3 056 | 已按类型分目录（dump/trace/probe/suppress） |

**为什么不把 `engine` 拆成多个顶层包**：`engine` 的概念是"虚拟化引擎"，其协作者和 hook 都属于它；用子包表达"引擎内部的分工"，比拆成平级顶层包更准确（顶层包应该是**领域**：process / lifecycle / diag / window / engine）。

---

## 五、执行顺序（四批）

| 批 | 内容 | 判据 | 风险 |
| --- | --- | --- | --- |
| **V-1** | 三个服务替身 → `core:systemserviceproxy`（`services/window/`、`services/resource/`、`services/config/`） | `kotlin-lint` + `check-imports`；`module-deps` 无新环；`VirtualEngine` 行数不变 | 低（纯移包 + import） |
| **V-2** | `ActivityThreadHook` → `engine/hook/` | 同上；`engine` 根目录文件数 14 → 13 | 低 |
| **V-3** | 六个协作类 → `engine/orchestrate/` | 同上；`engine` 根只剩 `VirtualEngine` + `SlotStateFacade` 引用 | 低 |
| **V-4** | `VirtualApplicationManager`(1 245) 再拆（Guest 装配 / LoadedApk 协调 / 进程记录） | 每块 ≤400；golden 12/12 | **中**（行为相关） |
| 可选 | `diag/` 两个大探针 → `diag/probe/secneo/`、`diag/probe/login/` | 文件移动 | 低 |

**V-1..V-3 是纯移包**（不改行为、不加测试），可以连续做、一次 CI 验证。
**V-4 涉及行为**，必须单独一批 + 真机。

---

## 六、不做什么（避免返工）

| 不做 | 理由 |
| --- | --- |
| 把 `VirtualEngine` 拆成 `LaunchOrchestrator`/`StopOrchestrator` 两个顶层类 | `launchApp` 依赖 22 个门面成员、`stopApp` 17 个 —— 拆出去只是"多一层转发"（`encapsulation.mjs` 会抓）；已在 P3-3 决定跳过 |
| 恢复 `registry.byStub` 索引 | 实例 ≤10、stubs ≤5，线性扫描纳秒级；等真出现性能问题再加 |
| 把 `diag` 迁到独立模块 | 它依赖 `virtualization` 的多个类，迁出会形成反向依赖 |
| 为行数而拆 | 规则 7：拆分依据是"职责是否单一"，不是行数 |

---

## 七、预期结果（V-1..V-3 完成后）

| 指标 | 现在 | 之后 |
| --- | --- | --- |
| `core:virtualization` 行数 | 17 622 | **~15 456（-12%）** |
| `core:systemserviceproxy` 行数 | 8 539 | ~10 705 |
| `engine` 根目录文件数 | 14 | **1（`VirtualEngine`）+ 子包 2 个** |
| `window` 包 | 714 | **0（迁走）** |
| 最大单文件 | `VirtualEngine` 2 297 | 不变（V-4 才动） |

**注意**：总行数**不会下降**（移包不减行），收益是"包结构表达职责" + "最大单文件下降"（V-4 后）。
