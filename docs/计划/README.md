# 计划（`docs/计划/`）

> 回答：**接下来做什么、按什么顺序做。**
> 写作模板（`AGENTS.md` 硬要求）：目标 / 影响范围 / diff 预览 / 风险 / 回退 / 验证方法。

---

## 一、近期目标：**重构**（2026-12-10 更新）

> **用户口径（2026-12-10）**：近期只做重构，不夹带功能与缺陷修复。
> 主线两段：**阶段一 = 注入收敛 + 启动链拆分** → **阶段二 = 状态收敛（`InstanceRuntime`）**。
> **与下面旧行冲突时以本节为准**（旧行保留作历史）。

### 1.1 阶段一：注入收敛 + 启动链拆分（**✅ 已完成，2026-12-10**）

主计划：`计划-重构阶段一-钩子注入收敛与启动链拆分.md`

| 序 | 项 | 状态 | 判据 |
| --- | --- | --- | --- |
| 1 | **1.2 `handleStartActivity` 拆分**（170 → 67 行） | ✅ `552280b` | 12 条契约全过（`docs/现状/golden/baseline-552280b.txt`） |
| 2 | **1.1 `bindEngineHooks()`**（只收 4 项，另 4 项因 Step 顺序留原位） | ✅ `822e16a` | 四项静态检查全过；`check-injection-points` 仍「2 个回调全挂」 |
| 3 | 镜像文档 / 计划 §1.1 的**语义**同步（4 收 / 4 留的原因表） | ✅ 同批提交 | 文档能说清"为什么另 4 项不能收" |
| 4 | 两条 CI 检查**首次在 CI 跑**（`check-injection-points`、`check-golden-contract`） | ✅ `module-test #48566098901` success | 两个 step 绿 |
| 5 | **真机验证新包**（`container-baseline-v150-972e6d5.apk`，versionCode 245） | ✅ 2026-12-10 晚 | X1/X2/X3 全通 + **A 类 12 条契约 12/12**（`baseline-972e6d5.txt`） |

**golden 两份并存（不是替代）**：

| 基线 | 定位 |
| --- | --- |
| `baseline-552280b.txt`（143 行） | **重要测试参考**：1.2 拆分后的完整样本 |
| `baseline-972e6d5.txt`（108 行） | **成功证据**：1.1 + M3-1 落地后零行为影响 |

详见 `../现状/golden/README.md`（含**采集前提**：必须重启容器 + 有活孤儿，否则缺 4 条契约）。

**行号口径**（用户 2026-12-10）：镜像文档**不要求每时每刻精确**，**只在重要开发阶段核对**；价值在**语义正确**，代码不动就不必更新。`check-doc-lines.mjs` 只作阶段性本地工具，**不进 CI**。

**变更计划**：`../输出/变更/20261210-阶段一收尾-bindEngineHooks.md`（已执行，`.actual.diff` 待补）。

### 1.1b 阶段一之后：M3（**进行中**）

| 步 | 内容 | 落点（模块/文件） | 状态 |
| --- | --- | --- | --- |
| **M3-1** | 新增 `InstanceRuntime` / `ProcessRuntime` / `InstanceRuntimeRegistry` + 单测 R1–R6 | `core:virtualization` / `process/` | ✅ `972e6d5`（`module-test` 绿） |
| **M3-2** | 影子双写：旧状态照写，同时写 registry；**读还是旧状态** | `engine/VirtualEngine.kt`（5 处调用点） | 📋 待做 |
| **M3-3** | 读切换：`slotStatus` / `TASKS` / `adoptOrphans` 改读 registry | `VirtualEngine.kt` + `process/SlotReconciler.kt` | 📋 待做 |
| **M3-4** | 写切换：`launchApp` / `stopApp` / `closeSlot` / `uninstallApp` 只写 registry，**并删旧状态**（`slots[]` / `runningApps` / `VirtualApp.processSlot` 运行时用途） | `VirtualEngine.kt` + `engine/VirtualProcessManager.kt` | 📋 待做 |
| **M3-5** | `claimStub` 原子领取（`candidatesFor` + `markInUse` 合一） | `process/InstanceRuntimeRegistry.kt` + `engine/StubRegistry.kt` | 📋 待做 |

**M3-4 的"删旧状态"是硬要求**（度量结论：`core:virtualization` 已占全仓 33.2%、9 天净增 +3 486 行）；
只加不删会让模块继续涨。见 `../现状/质量/现状-代码演进度量-20261210.md` §三。

### 1.2 阶段二：状态收敛（**阶段一之后立刻开始**）

主计划：`计划-第二阶段-进程与生命周期治理.md` **§零（唯一执行入口）**

| 序 | 项 | 状态 | 说明 / 判据 |
| --- | --- | --- | --- |
| **C1-1** | 验 `P0-2`：`uninstallApp` 补 `slotLeases.release` | 🟡 **代码已做**（`VirtualEngine.kt:1145`），**未单独验证** | `UNINSTALL --es pkg` → `Released slot N` + 租约清空 |
| **C1-2** | 验 `BRING_TO_FRONT` 多窗口 | 🟡 代码已做（`8b2ca59`） | `LAUNCH_NEW ×2` → `TASKS` 取第二个 taskId → `front=<第二个>` |
| — | `P0-3` `pendingContextWraps` 键改 `(instanceId, slot)` | ⚠️ **不适用** | 该字段**已不存在**；`ActivityThreadHook` 现用 `lastLaunchInstanceId/ApkPath/PackageName` 三个 volatile。多进程前置另议（§12，不紧急） |
| **C2** | **`InstanceRuntime` 收敛五份状态**（`processSlot` / `slots[]` / `SlotLeaseRegistry` / `inUseStubs` / `runningApps`） | 📋 待做（大） | 一并解决 `candidatesFor` + `markInUse` 竞态（`§17.10` D-6，`claimStub` 原子领取） |
| **C2 验收** | `X1` / `X2` / `X3` 跑完 | — | `TASKS` 里**不再出现 `ORPHAN`** ⇒ D-4 自然关闭 |

> **为什么 C1 先做**：计划 §13.3 定过"释放语义完全正确之后再做对象设计，否则对象设计会错"。
> C1 是**只读取证**，不改代码。

### 1.3 阶段二之后才决定的事

| 项 | 什么时候 |
| --- | --- |
| 状态层搬到 `core:slot`、`EngineHooks` 是否独立成模块 | C2 之后（现在搬会形成 `virtualization → enginehooks → virtualization` 循环） |
| 多进程接入（上游 `VirtualMultiProcessManager` 942 行已就绪未接线） | C2 之后，且用户定"不紧急" |
| 多实例 / 改名 R1–R3 / 多包名分发 | 均为备忘：主计划 §12 / §14 / §15 |

### 1.4 明确**不在**近期（防止被拉走）

| 项 | 理由 |
| --- | --- |
| **D-3** `uninstallApp` 不 SIGKILL（`killed=0/0`）、`oat/` 不回收 | 用户定"不紧急"；属清理矩阵，随 C2 |
| **P2-2 剩两场景**（guest 内跳转 / 跨 guest 跳转） | L2 已于 2026-12-08 实测取消（容器启动路径走 `not rewritten`），剩余场景不是重构前置 |
| **`alternateStandardStub`** | 已修但不可达（`code=3` 只在 `not-rewritten` 出现），代码保留、KDoc 已标 |
| 探针加固 / WebView `file://` MIME / F3 非 ELF 后缀 skip | 功能与缺陷线，不在重构主线 |
| **R2-3 seccomp 归因 / R2-6b 遍历段 / R2′-3·4·5** | 属 `计划-重构阶段任务总表.md` 的**长周期**重构，不是近期 |
| `docs/计划` 其余 11 月计划逐篇核对 | 规划类只调分区、不归档（用户口径） |

### 1.5 已完成（2026-12-08 ~ 12-10，保留追溯）

| 事项 | commit | 结果 |
| --- | --- | --- |
| **M1** `SlotLeaseRegistry` 加 stub 1:N 索引 | `b96b707` | 单测 L10–L13 通过 |
| **顺序修复** `reconcileSlots` 先清 task/stub 再释放租约 | `58de2bc` | 真机验证 |
| **P0-1** `reconcileSlots` 补 `releaseSlot` / **P0-2** `uninstallApp` 补租约 / **P1-1** 关窗口归还 stub / **P1-2** `closeSlot` 升为"停实例"（委托 `stopApp`） / **P1-3** `TASKS` 补视图 | `32bce05` | P0-1/P1-1/P1-2/P1-3 真机验证；**P0-2 未单独验** |
| **三维归属**（task / 进程 / 栈顶分开记） | `016eff2` | `note=shared: task built by <A>, top is <B>` |
| **`onGuestStarted` 挂到主路径** | `507e49f` | `hook guest-start-result cb=true` ×3 |
| **`hook` 双写** | `2e05104` | 三进程可见 |
| **`handleStartActivity` 拆分** | `552280b` | 12 契约全过 |
| **golden 契约检查进 CI** / **注入点静态检查** | `34ff9e8` / `e41e1e2` | 负例已验证（本地） |
| **P2-1（L2）取消** | — | 实测容器启动路径 `flags` 从未被清（`8b2ca59` 观测） |

### 1.6 ⚠️ 数据过时提示

`计划-重构阶段任务总表.md`（2026-12-01 立）里的**规模数据已过期**：它写 `VirtualApplicationManager` 1 633 行、
`native-hook.cpp` 8 133 行、`VirtualEngine` 2 427 行；**2026-12-10 实测**分别是
**1 340 / 8 496 / 2 945** 行（`ActivityManagerProxy` 拆分后 1 388 行）。
**阶段划分（R1–R4）与 DoD 判据仍然有效，行数需重测后再引用。**

### 1.7 被吸收/作废的旧计划

| 文档 | 处置 |
| --- | --- |
| `计划-process-slot缺陷登记-20261127.md` | **已被主计划吸收**（§九 三个缺陷、§十三 stub 泄漏）；保留作历史，勿单独执行 |
| `计划-多实例支持缺口清单.md` | **已被主计划吸收**（§12 / §14）；保留作历史 |
| 原 `计划-第二阶段-槽位缺陷与代理拆分.md` | **2026-12-08 更名为** `计划-第二阶段-进程与生命周期治理.md` |

---

### 1.8 从模块数据看下一步（2026-12-10 度量，`../现状/质量/现状-代码演进度量-20261210.md`）

**全仓 51 890 行 / 15 个模块；依赖无环、无逆向边**（分层健康）。真正的信号在"聚合点"和"无归属的大文件"。

| 模块（行数） | 现状 | 与本计划的关系 |
| --- | --- | --- |
| **core:virtualization 17 220（33.2%）** | 唯一聚合点，依赖 8 个 core 模块 | **M3 的全部改动都在这里**；也是"必须删旧状态"的原因 |
| core:services 8 539 / core:binder 7 883 | 第二大两块；`SystemServiceProxyManager` 2 530 NLOC 是全仓最大单文件 | 计划排在**阶段三**（纯膨胀），本轮不动 |
| core:hook 3 263（native 另计 7 305） | C++ 热点 `sc_serve_notif` CCN **155** | 阶段三；规则 21 冻结 JNI/hook 入口 |

**`core:virtualization` 内部 Top 6（占 54%）与归属**：

| 文件 | 行数 | 归属 |
| --- | --- | --- |
| `engine/VirtualEngine.kt` | 2 959 | **M3（正在动）** |
| `engine/ActivityThreadHook.kt` | 2 123 | 明确不拆（§三 #2），CCN 热点留阶段三 |
| `lifecycle/VirtualApplicationManager.kt` | 1 341 | R1 目标已达成，不再动 |
| `lifecycle/VirtualResourceManager.kt` | 1 128 | ⚠️ **无归属**（登记） |
| `process/VirtualMultiProcessManager.kt` | 943 | 多进程，不紧急 |
| `ui/VirtualWindowManager.kt` | 816 | ⚠️ **无归属**（登记） |

**⇒ 对计划的 3 条修正**（已写进第二阶段计划 §0.8.3 / §0.9）：

1. **重构目标是"职责清晰 + 可测"，不是减行数** —— 1.2 拆分后 `VirtualEngine` 仍 2 945 行（同期新增抵消）；
2. **M3-4 必须删旧状态**，否则两套并存、模块继续涨；
3. **4 个 >500 行文件（`VirtualResourceManager` 1 128 / `VirtualWindowManager` 816 / `VirtualConfigurationManager` 513 / `StateProbe` 558）没有批次归属** —— 已登记，避免"重构完还剩 4 个没人管的 500+ 行"。

### 1.9 CI 实测证据（`module-test #48568604369`，2026-12-10）

新增的两个 step 已在 CI 真跑，`fast-checks-report` 里可见：

```
== 生产代码行数（物理行，src/main）==
    17220  core:virtualization      ...      51890  TOTAL
== 环检测 ==  无环 ✓
== 逆向边（依赖同层或更高层）==  无 ✓
== 体积变化（基线 docs/现状/质量/代码体积基线.tsv）==  51890 → 51890 (+0)
  与基线完全一致
```

顺带修了两处报告缺陷：

| 缺陷 | 修法 |
| --- | --- |
| `行数 all=/prod=` 那行没 `tee` ⇒ 报告里只有标题没有数字 | 加 `tee -a` |
| 标题写"行数"，统计的其实是 **lizard CSV 行数 = 函数个数**（1932 / 1817） | 标题改"函数数"，并注明代码体积看 `module-deps` |

**⇒ 以后每次 `module-test` 都会回答"这次改动让哪个模块长了多少、有没有引入跨层依赖"，不用再人工跑脚本。**

### 1.10 当前计划的执行顺序（按模块排）

| 序 | 批次 | 涉及模块 / 文件 | 为什么排这里 | 验收 |
| --- | --- | --- | --- | --- |
| 1 | **M3-2 影子双写** | `core:virtualization`：`VirtualEngine.kt`（5 处调用点） | 零行为变化，先把新状态接上电 | `TASKS`/`LIST` 逐字不变；registry 快照与旧状态一致 |
| 2 | **验 P0-2 / BRING_TO_FRONT**（若还没验） | — | 纯只读，确认释放语义 | ✅ P0-2 已验（`killed=1/1`）；`BRING_TO_FRONT` 可补 |
| 3 | **M3-3 读切换** | `VirtualEngine.kt` + `SlotReconciler.kt` | 读新状态，写仍走旧 | `TASKS` 的 `top=`/`note=`/`slot=` 不变；X1/X2 不回归 |
| 4 | **M3-4 写切换 + 删旧状态** | `VirtualEngine.kt` + `VirtualProcessManager.kt` | **体积真正下降的唯一一步** | `slot-mismatch` 消失；golden C4/C5/C10 重采后 12/12 |
| 5 | **M3-5 `claimStub` 原子化** | `InstanceRuntimeRegistry.kt` + `StubRegistry.kt` | 竞态收敛，依赖前四步定型 | 并发单测 + `LAUNCH_NEW ×3` 不折叠 |
| — | 阶段三（不做） | `core:binder`（`SystemServiceProxyManager` 2 530 NLOC）、`core:hook`（`sc_serve_notif` CCN 155） | 与本轮问题无关 | — |

---

## 二、待执行（**历史，2026-11 立项，不在近期**）

> 与 §一 冲突时以 §一 为准。这些是 11 月的老计划，重构主线完成后才回头评。

| 优先 | 篇 | 工作量 | 风险 | 状态 |
| --- | --- | --- | --- | --- |
| 1 | `archive/.../P0-4-P0-5-隐藏容器.md` | 1.5 天 | 中–高 | 待做（含 `readdir` 过滤） |
| 2 | `计划-三问回答-异常率与开关与缺陷.md` | — | — | 待做（异常率 / 开关 / 缺陷三问的答复与拆解） |
| 3 | `archive/.../P1-1-SelfCheckRunner.md` | 1.5 天 | 中 | 已被 `diag/ContainerSelfCheck` 替代 |
| 4 | `计划-长期/P2-长期重构.md` | 2–3 天/项 | 中高 | 待做 |
| 5 | `验收与流程.md` | — | — | 验收标准与发布流程 |

### 2.1 旧主线（2026-12-04，已完成/暂停，保留作历史）

| 优先 | 事项 | 状态 | 文档 |
| --- | --- | --- | --- |
| ✅ | **F1+F2：同步单库 patch** | 已真机验证 `sync_patch=9~10` | `../输出/变更/20261204-F1F2-sync-patch-single-lib.md` |
| 📋 | **F3：非 ELF 后缀 skip** | 未做 | `计划-patch损耗优化.md` §F3 |
| ⚠️ | **G3（`libAllow=libjavacore`）** | 已回退（via 首页不加载） | `../输出/记录/记录-20261203-G3启用后的行为偏移.md` |
| P1 | **探针加固**：首次启动缺 native 项 | 待做 | `../架构/架构-首次启动异常.md` |
| P2 | **native 重构 R2 剩余**：R2-3、R2-6b | 未开始 | `计划-重构阶段任务总表.md` §二 |
| P3 | 清理型 S1：`BIND_TIMEOUT_MS` 改名 / GMS 包名收敛 / `splitTabs` | 待做 | `../输出/调研/调研-重复定义与代码膨胀-20261130.md` |
| ⏸ | **目标①的离线列表**（已定位为 via 侧逻辑） | 暂停 | `../输出/调研/结论-干净安装后离线保存异常的定位.md` |
| ⏸ | B4-4 启动链拆分（a–e 已完成）、ActivityThreadHook、C++ 拆 TU | 用户已暂停 | `计划-重构阶段任务总表.md` |
| 登记 | 启动链已知缺陷 10 条 + L3/L11 | 只登记 | `计划-启动链已知缺陷（重构后修复）.md` |

---

## 三、已完成（保留作参考）

| 篇 | 内容 |
| --- | --- |
| `已完成-P0P1.md` | P0-1 `DiagnosticsSink`、P0-2 `probe-out`、P1-2 `HostReadPolicy` |
| `P0-3-主进程去hook.md` | **已落地**（容器 `b4e85a4` + 修复 `de50a82`/`1631541`）：主进程零 hook |
| `计划-WebView修复.md` | WebView 修复的原计划（方案 A/B/C 已被实测修正，现行结论见 `../输出/记录/记录-W2-text-plain机制收敛.md`） |

## 四、已归档（结论被推翻，勿再按它执行）

| 文档 | 原因 |
| --- | --- |
| `P1-3-WebView代读.md` | 前提"等 Gaia 机制研究"已消失 → 见 `../archive/错误结论-2026-11/` |

## 五、明确放弃

| 项 | 原因 |
| --- | --- |
| `:probe` 独立进程 | guest 进程本身就是全 hook 环境，测试直接跑那里 |
| 删除 `syscall`/`fork`/`mmap`/`mprotect` 的 hook | 只打日志 ≠ 无用途；改为加 `NS_DIAG_ONLY` 开关而非删除 |

## 六、约束

1. 所有代码改动走 `../输出/变更/` 流程（落盘计划 → 等确认 → 改 → 追加实际 diff）
2. **一次只 dispatch 一个编译 CI，明确指定容器或探针**（见 `../../AGENTS.md`）
3. 计划里引用"已验证"的结论时，必须指向 `../输出/记录/` 里的实测证据，不能只引计划本身
