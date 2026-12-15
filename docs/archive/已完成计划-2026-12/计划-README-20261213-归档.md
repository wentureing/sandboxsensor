# 计划（`docs/计划/`）

> 回答：**接下来做什么、按什么顺序做。**
> 写作模板（`AGENTS.md` 硬要求）：目标 / 影响范围 / diff 预览 / 风险 / 回退 / 验证方法。
> 最近变更：**2026-12-13 — 按最新认识重写 §零**：新增 §0.0 已完成清单，重排 §0.2.1（A1/A3 已完成、M2 暂缓、A4 待决策），
> 并把"对抗能力逐层盘点"作为事实基线固定引用。

---

## 零、三分视图（2026-12-13 重写，**先看这张**）

> 分档判据：**紧迫** = 有明确证据的缺陷（可能崩溃/静默失败）；
> **要做** = 方向已定、有可验证判据；
> **不紧迫** = 已记录、有理由暂缓（容量限制 / 跨模块 / 收益低 / 需先决策）。
> **事实基线**：`../现状/质量/现状-对抗能力逐层盘点-20261213.md`（已实现 10 项 / 不完善 9 项 / 待实现 7 项）。

### 0.0 最近完成（2026-12-12～13，都有实测证据，**不要再当待办**）

| 项 | 结果 | 证据 |
| --- | --- | --- |
| **A1 `targetSdkVersion`** | ✅ 容器内 `target=35`（原 0）、`getTargetSdkVersion=35` | `记录-20261213-Java层能力容器内外对比.md` §七 |
| **A3 `getPackagesForUid(myUid)`** | ✅ `[com.sandbox.probe]`（原 `[com.nextvm.app]`） | 同上 |
| **探针三通道**（文件 + W 级 logcat + `R\|` 重放） | ✅ 文件 86 行 / logcat 175 条；`I` 级被 vivo 全吞 → 改 `W` | 同上 §七 |
| **Gaia 三方对照**（宿主 / 我们 / Gaia，20 项） | ✅ 判定 8 项反转 | 同上 §六 |
| **分支治理** | ✅ `main` 重置到 `ad79f66`；旧线存 `archive/main-20261125` | `设计-分支治理与CI门禁-20261213.md` |
| **via 离线页面列表** | ✅ **文档更正**：2026-12-05 已修复（`getPackageName()` 在 wrap 后返回 guest） | `../archive/错误结论-2026-12/merged-记录-20261205-via离线页面路径修复机制.md` §三 |
| **文档合并**（4 篇 SDK 拦截主题 + 2 篇身份主题 → 2 篇） | ✅ 归档到 `../archive/已并入-20261213/` | 该目录 `README.md` |
| **native 目录化 T0–T8c**（`native-hook.cpp` 8543 → 1599 行，三级目录） | ✅ 已落地并经真机验证（探针 all：ok 96-97 / fail 4-5 均为已知；via 正常） | `../设计/设计-native目录化与模块化-20261214.md`、`../输出/记录/记录-20261214-目录化重构后实机测试.md` |
| **T9 `bridge/`**（33 个 JNI 导出归一） | ⏳ 不紧急（用户 2026-12-14 定） | `../计划/计划-重构阶段任务总表.md` §R2-7 |

### 0.1 紧迫（P0）

| # | 项 | 证据 | 判据 |
| --- | --- | --- | --- |
| **P0-1** | **manifest 的 stub 声明 slot 5–9 与 `VirtualConstants` 不一致**：常量说每 slot Standard 5 / SingleTop 2 / SingleTask 2，manifest 里 slot 5–9 只有 3 / 1 / 1 | `记录-20261212-stub池容量与task上限.md` §四 | `buildSlotMappings()` 给 slot 5–9 生成的 `Standard03/04`、`SingleTask01` 在 manifest 里不存在 → 启动新 task 抛 `ActivityNotFoundException` |

> 当前**没有**其他 P0：CI 全绿；`ad79f66` 真机 A1/A3 已验证。

### 0.2 要做（P1）

> **排序原则：先测量定方向 → 零风险小改 → 中等工程；Java 层（改返回值、零 native 痕迹）优先于 native。**

### 0.2.1 立即可做（有实测依据、成本低）

| # | 任务 | 层 | 依据 | 成本 |
| --- | --- | --- | --- | --- |
| **1** | **查 `appInfo.flags` 从 551042630 变 8388612**（疑似走了 `buildVirtualApplicationInfo`） | Java（代理） | 本轮 A1 后的新发现 | 小 |
| **2** | **U4 `androidId` 接线**（每 guest 独立） | **Java** | Gaia 给 `57ba5cd4…`，我们仍等于宿主 | 小（1 行 + 落盘） |
| **3** | **maps 探针（M-1）**：`ProbeMapsActivity` 只读测量 | 探针 | 设计就绪（`计划-SDK行为测试靶.md` §七） | 极小 |
| **4** | **CI 门禁 G1/G2/G4**：`ref` 必填 / 白名单 / 产物名断言 | CI | `设计-分支治理与CI门禁-20261213.md` §三 | 小 |
| **5** | **H1 实验**：给 `libapminsighta.so` 加 patch 排除 | native | 唯一能定 deepseek 崩因（`调研-20261213-Gaia容器技术与deepseek差异.md` §4.2） | 1 次构建 |
| **6** | **WebView 本地文件根因验证（P0）**：补通探针 W31（WebView 内部 `ContextUtils.getApplicationContext()` 是 guest 还是容器） | 探针 | 见 `计划-WebView本地根因-ContextUtils-20261214.md`（路径/settings/dataDir 均已否） | 小（1 次探针构建） |

### 0.2.2 需决策或中等成本

| # | 任务 | 卡在哪 |
| --- | --- | --- |
| **6** | **A4 `dataDir.exists=false`** | 根因已定位（`getDataDir` 用 `shouldUseSyntheticMetadata`、`getFilesDir` 用 `shouldUseSyntheticContent`）；**改真路径会让 v147 的 MIME 回归** → 方向依赖 #7 |
| **7** | **M2 调查**：Chromium 判 `file://` MIME 读哪个目录 | ⏸ **用户要求暂缓**；它决定"内容留沙箱 + MIME 正确"是否可行（即"其他 app 读不到"） |
| **8** | **U5/U6**：运营商硬编码 `310/260` 改继承宿主；IMEI 显式 `null` | 无阻塞 |
| **9** | **F6 `maxMemory`** 512MB vs 真机 256MB | 需查 largeHeap 来源 |
| **10** | **U2 `dl_iterate_phdr` 过滤** | 需先验 K4（改名会不会破坏 tombstone 符号化） |
| **11** | **U1 maps 黑名单扩充**（按 #3 的实测命中） | 依赖 #3 |
| **12** | **SDK 测试靶 B-1**（`sdktest` + RootBeer/Emulator/Sentry） | 可做，但优先级低于 #1–#5 |
| **13** | **Java 层身份骨架（C2/C3）**：`GuestProcessIdentity` + `identity.json` + `IDENTITY_GEN/SHOW/SET` | 纯 Java；让身份**可观测/可编辑/可审计**，为将来 A2 的权限表铺路（`设计-设备身份API接线骨架.md` §四/§五） |

### 0.2.3 重构主线（与对抗无关，按原顺序）

`7 张空表 S-1` → `P2-3 VirtualEngine 收口（import 57→≤40）` → `golden 废弃准备`。

### 0.3 已降级 / 明确不做

| 项 | 原因 |
| --- | --- |
| **A2 `PermissionManagerProxy`** | Gaia 同样 `checkSelf=-1 / pm.check=0` 且能把 deepseek 跑到登录页 → 不是阻塞项 |
| **F1 `opPackageName`** | Gaia 也暴露容器包名 → 共性；改它可能让 AppOps 大面积拒绝 |
| **D3（vsandbox 可被其他 app 读）** | 要解决就得回私有目录 → WebView 又读不到（除非 M2 有结论） |
| **自研运行时 / 影子 CL / L4 以上隔离** | 已有实证与结构性矛盾（`设计-SDK拦截与自研native路线.md` §七） |

### 0.4 三处待决策（恢复工作后先定）

| # | 问题 | 建议 |
| --- | --- | --- |
| 1 | **M2 是否恢复**（A4 与"内容不外泄"的共同前置） | 恢复后先做，半天只读调查 |
| 2 | **CI 门禁是否现在实施**（G1 `ref` 必填最有效） | 建议做 |
| 3 | **H1 实验优先级**（deepseek 崩因） | 排在 #1–#2 之后 |

---
| 序 | 项 | 为什么是现在 | 判据 |
| --- | --- | --- | --- |
| **1** | **7 张空表收敛 S-1**：`SystemServiceProxyManager`(4 张) + `ContentResolverProxy`(3 张) 标 `@Deprecated`，四处 "never filled" 注释合并进镜像文档 | 这些表完全空，却逼着每个查表点写兜底分支、四处注释"发丧"、测试跑一条不可达的路（`现状-重复实现与双重真相-20261212.md` §二） | 零行为变化；`grep "never filled"` 只剩 1 处（文档里） |
| **2** | ~~P2-2 内部分工盘点~~ → **改为不紧急（2026-12-12）** | 它的前提是 A-1/A-2（7 张空表）先解；而空表卡在"设备伪装暂不实现"上 —— 前提没到，盘点也没法定论 | 见 §0.3 第 10 项 |
| **3** | **P2-3 门面收口**：`VirtualEngine` 项目内 import **57 → ≤40**（唯一超阈值文件），`initialize` CCN 17 / 176 行 | 门面 import 57 意味着它直接认识 57 个类型，是"职责没切干净"的硬信号 | 门面公开 ≤15；golden 12/12；import ≤40 |
| **4** | ~~命名收尾 2 处~~ | ✅ **2026-12-12 已做**：`hostPkg`→`hostPackageName`（binder:636）、`val pkg`→`packageName`（VirtualEngine:1069/1098） | 约 10 行；`check-imports` + `kotlin-lint` 通过 |
| **5** | ~~`BinderProxyManager.isVirtualPackage` 的 `@Deprecated` 指引修正~~ | ✅ **2026-12-12 已删除**（用户口径：那里在重构中完全废弃）：连同 `ContentResolverProxy.isVirtualPackage` + `BinderProxyManager.virtualApps`（删方法后只写不读的第 8 张表） | 0 调用者，静态检查通过 |
| **6** | **golden 废弃准备** | P2-3 之后 bind 链结构冻结，才能把 golden 从"CI 门禁"降为"参考基线"，届时锁死的日志文本（`v142-redirect` / `v130-watchdog` / `v143-datadir`）才可改 | P2-3 完成 + golden 12/12 复核 |

### 0.5 不紧迫（P2，记录在案）

> 本表原编号沿用 2026-12-12；`#16 maps 对抗` 已拆入 §0.2.1（#3/#11/#5），`#17 身份骨架` 已升入 §0.2.2（#13）。

| # | 项 | 为什么暂缓 |
| --- | --- | --- |
| **1** | **stub 池容量**（via 第 3 个窗口失败） | 是容量设计上限不是回归；扩容要动 160 个 manifest 组件 + 一轮完整真机回归。已记录 `记录-20261212-stub池容量与task上限.md`（用户 2026-12-12：不紧急修复） |
| **2** | **池空时可读反馈**（现在只有 `E` 日志、UI 无提示） | 可随时做的小改善，但不阻塞 |
| **3** | **`luhnCheckDigit` ×2 合并** | 跨模块（binder / hook），计划 §1.11 记过"上游未完成" |
| **4** | **`checkPermission` 两份业务实现改名区分** | 语义不同（默认 GRANTED vs DENIED），只防误用，无实际缺陷 |
| **5** | **`Diag*` / `Diagnostics*` 与 `*Proxy` / `*Bridge` 命名统一** | 用户明示暂时不改（`设计-包命名规范.md` §9.3） |
| **6** | **注释里的 `vXXX` → 语义标签**（245 行 / 41 文件） | 用户定「用补充代替修改」；纯可读性，零功能收益 |
| **7** | **`check-naming.mjs` 基线**（守"变量名太短"） | 445 处存量需基线豁免；detekt/ktlint 都做不到，只能自写 |
| **8** | **P3-1 / P3-2 / P3-3**（写切换 / `claimStub` 原子 / 接线 P1 契约） | 在 P2 结构就位后才动行为（用户口径：先结构后功能） |
| **9** | **P4-2 / P4-3**（删旧路径 / stub 命名 KSP） | 收尾批次 |
| **12** | **`FileManagerScreen.kt` 的 10 个 `components.*` import 改通配** | import 聚合评估里唯一值得做的一处（纯 UI 组合、无同名风险，省 9 行）；其余位置 import 多说明"职责宽"，见 `../现状/质量/现状-重复实现与双重真相-20261212.md` 附录二 |
| **13** | **crash guard 补诊断**：`installMainLooperCrashGuard` 重抛前把 `类型 + message + 前 8 帧` 写进 breadcrumb | deepseek 崩溃只能从系统 crash buffer 反推；约 10 行、零行为变化（见 `../输出/记录/记录-20261212-deepseek启动崩溃采样.md` P-1） |
| **18** | ~~`PermissionProxy`（C1）~~ → **已降级**（见 §0.3 A2） | Gaia 同样 `checkSelf=-1 / pm.check=0` 且能跑 deepseek → 不是阻塞项 |
| **10** | **P2-2 内部分工盘点**（`SystemServiceProxyManager` 3 374 行 / 10 handler） | **2026-12-12 从不紧急下调**：前提是 7 张空表先解，而空表卡在"设备伪装暂不实现"上 |
| **11** | **B 类零调用保留项**的标注（`AntiDetectionEngine` / `IdentitySpoofingEngine` / `FileAccessInterceptor` / `ensureWebViewResources` / `ProcessLauncher` / `Diagnostics(Sink)`） | 加 `// 零调用但保留：<原因>` KDoc + 能 `internal` 就 `internal`；不删 |
| **14** | ~~`IdentitySpoofingEngine` 接线~~ → **已并入 §0.2.1 #2（U4 androidId）与 §0.2.2 #8（U5/U6）** | 原条目说的"头号嫌疑"已被 Gaia 对照削弱（Gaia 也没给 IMEI 却能跑） |
| **15** | **deepseek 的多进程 bind 链验证** | 它是第一个真正 4 进程的 guest：3 个子进程各走了一次 `allocate`，但**没有子进程 breadcrumb** → 链路是否完整未知（`记录-20261212-deepseek启动崩溃采样.md` §四） |

### 0.6 历史批次（已完成，供对照）

| 批 | 提交 | 内容 |
| --- | --- | --- |
| R-1 / R-2 | `fc6e7e6` / `299d4be` | 3 个缩写包改全称；`engine` 拆 7 个对象包、门面留根 |
| V-4 | `6a9569b` | `VirtualApplicationManager` 1 342 → 门面 109 + `guestapp/` 三类 |
| R-3 A/B/C | `80f8786` / `6e6df41` / `3b1eda3` | `lifecycle/` 消失；`diag` → `diagnostics` |
| R-4 | `9d3eb16` | `core:services` → `core:systemserviceproxy`（模块+包名+目录） |
| 命名统一 | `4e8ac5e` | `pkg`/`guestPkg`/`hostPkg`/`vctx`/`instId` → 全称（13 文件 59 行） |
| watchdog 抽取 | `1a88724` | `startWatchdog` → `diagnostics/MainThreadStallWatchdog.kt` |
| **A1/A3** | `ad79f66` | `targetSdkVersion` 两条通道 + `getPackagesForUid` uid 映射（真机已验证） |
| 真机验证 | — | vc256：六条契约全对、`applied=3 slots=29`、`hook-syms applied=12` 与基线一致 |

---

## 一、近期目标：**重构**（2026-12-11 更新）

> **用户口径**：近期只做重构，不夹带功能与缺陷修复。
> **与下面旧行冲突时以本节为准**（旧行保留作历史）。

### 1.0 近期重构顺序（**唯一执行表**，2026-12-11 按用户口径重排）

> **用户口径（2026-12-11）**：**先分割和重构，后完善进程生命周期**；
> **允许契约先行**（可以先提交"编译通过但未接线"的源码）；最后由**集中替换**旧功能。
>
> **为什么先结构后功能**：在干净结构上做行为变更，出错容易定位、回退范围小；
> 反之（边改结构边改行为）一旦 golden 变红，分不清是"搬迁错了"还是"功能改错了"。

#### ⚠ 判据修正（2026-12-12，用户口径，覆盖下文所有"体积/行数"目标）

> **原话**：「单个大包只要内部分工合理，可以分为小包，文档清晰，即使整体体积大，也不在重构范围内。」

| 判据 | 现在还算不算重构理由 |
| --- | --- |
| 单文件/单包**行数大**（>800、>3500） | ❌ **不算**。只作"职责是否单一"的提示，不是达标线 |
| **内部分工是否合理**（职责单一、命名确切、依赖单向） | ✅ **算**，这是唯一的结构判据 |
| **文档是否清晰**（镜像文档四节齐全、模块表可读） | ✅ **算**，与分工并列 |
| **重复实现 / 双重真相 / 死状态**（0 调用者、空表、两份等价实现） | ✅ **算**，见 `../现状/质量/现状-重复实现与双重真相-20261212.md` |
| 为压 jscpd weak 重复率而合并接口镜像骨架 | ❌ 不算（那是 AOSP 接口的必然形状） |

**对下面 P2-2 / P2-3 的影响**：它们的**动机**从"文件太大"改为"内部分工不清 / 文档缺失 / 存在双重真相"。
若改完判定"内部分工其实合理"，**允许不拆**，只要写清理由（这比硬拆成 5 个人人看不懂的小文件更有价值）。

#### P1 契约层（**可先写、不接线**）

| 序 | 批次 | 内容 | 判据 |
| --- | --- | --- | --- |
| **P1-1** | `SlotStateFacade` 契约 + 实现骨架 🟡 **已实现（`ab79499`，未接线）** | 持有 `InstanceRuntimeRegistry`，暴露 `attachState/detachState/leases()/records()/detachSlot()`；**先不接到 `VirtualEngine`** | 编译通过 + `SlotStateFacadeTest` **R7–R10** 绿；生产路径 `grep` = 0 |
| **P1-2** | `ProcessLauncher` + `LaunchHandle` 契约（§10.2 的句柄模型） 🟡 **已实现（`56100c7`，未接线）** | start/stop 唯一入口，外部只拿句柄、看不到 slot；**先不接线** | 纯 JVM 契约测试 **L1–L5** 绿；生产路径 `grep` = 0 |
| **P1-3** | `InstanceRuntime` 补齐后续功能需要的字段（`attachedAtMs` 已有；评估是否要 `lastActiveMs`） | 数据类 | 单测 |

**契约先行的三条约定**（避免"死代码"被误用）：

| # | 约定 |
| --- | --- |
| 1 | 未接线的类在 KDoc 首行写 **`// 未接线（P1 契约层，Phase 3 接入）`**，并在镜像文档「偏差登记」登记 |
| 2 | 必须有**纯 JVM 测试**固定语义（不能测的要写明原因） |
| 3 | **不得**在生产路径被引用（`grep` 可验证）；接线在 P3 集中做 |

#### P2 分割（**结构就位，行为不变**）

| 序 | 批次 | 内容 | 判据 |
| --- | --- | --- | --- |
| **P2-1（原 M3-3c）** | 胶水收口 ✅ **已实现（`430beff`）** | `shadowAttach/Detach` / `currentLeases` / `slotRecords` + 5 个 detach 点**搬进 `SlotStateFacade`**；`VirtualEngine` 只调它 | `VirtualEngine` 3 075 → **3 012（-63）**；门面 `grep shadow` = **0**；golden 待 CI |
| **P2-2（原 S-1）** | 拆代理族 | `SystemServiceProxyManager` 3 502 行 → 按**系统服务**分文件（Notification/Device/Ui/System/门面）🟡 **第一步已完成**：`invokeOriginal` ×12 → 1（`d7ba7b6`）；**拆文件待做**（10 个 handler 已盘点）。⚠ **动机修正（2026-12-12）**：不因"3502 行"而拆，而因**7 张空表 + 4 份双重真相**（见 `../现状/质量/现状-重复实现与双重真相-20261212.md`）——先收敛死状态，再看是否需要拆文件 | 内部分工能一屏列清（每个文件一句话职责）；`proxyDefaultFor` 单测；`module-deps` 无环；空表按 S-1/S-2 收敛 |
| **P2-3（原 S-2）** | 拆 `VirtualEngine` | 4 块：`LaunchOrchestrator` / `StopOrchestrator` / `InstalledAppsRepository` / `SlotStateService`。⚠ **动机修正（2026-12-12）**：不因"2544 行"而拆，而因**门面 import 57 个项目内类型**（唯一超阈值 40）且 `initialize` CCN 17/176 行 | 门面公开 ≤15；golden 12/12；**门面项目内 import ≤40**（当前 57） |
| P2-4 | 4 个无归属大文件判定（S-3） | `VirtualResourceManager` / `VirtualWindowManager` / `VirtualConfigurationManager` / `StateProbe` | 能拆则拆；不拆写"为什么内聚" |

#### P3 功能引入（**在 P2 的结构上做**）

| 序 | 批次 | 内容 | 判据 |
| --- | --- | --- | --- |
| **P3-1（原 M3-4）** | 写切换 | `launchApp`/`stopApp`/`closeSlot`/`uninstallApp` **只写 registry**；旧状态停写 | `slot-mismatch` 消失；golden 12/12；**体积首次下降** |
| **P3-2（原 M3-5）** | `claimStub` 原子领取 | `candidatesFor` + `markInUse` 合一 | 并发单测 + `LAUNCH_NEW ×3` 不折叠 |
| P3-3 | 接线 P1 契约 | `ProcessLauncher` 接入启动/停止路径 | `TASKS`/`X1/X2/X3` 不变 |

#### P4 集中替换（**删旧功能**）

| 序 | 批次 | 内容 | 判据 |
| --- | --- | --- | --- |
| **P4-1** | 删旧状态 | `slots[]` / `runningApps` / `VirtualApp.processSlot` 运行时用途 | `grep` 归零（或仅剩安装期写入）；`module-deps` 体积下降 |
| **P4-1 进度（2026-12-11）** | 🟡 **部分完成** | ✅ `runningApps` 已删（`150774c`）；✅ 槽位读切 registry（`b884aef`，`slotOf`）；✅ 槽位分配切 registry（`5d5a3fd`，`allocateSlot` 2 处）；`processManager` 标记为 **pid 映射专用**（`@deprecated`）；⏳ `releaseSlot` 保留（它同时清 pid 映射，职责不同） | — |
| P4-2 | 删旧路径 | `launchApp` 里的旧租约写、`slotLeases` 与 registry 双写 | 读切换全部完成；`slot-source` 打点只剩 registry |
| P4-3 | stub 命名 KSP | 注解 + 生成 catalog + 构建期校验 manifest | 改名字/数量/删组件**构建失败** |

#### 其他（与主线并行，不阻塞）

| 项 | 内容 | 说明 |
| --- | --- | --- |
| CmdReceiver C-1..C-5 | 接口 + 注册表 + 逐批迁移，最终 ≤80 行 | 落在 `app/`，与 P1/P2 无冲突 |
| D-1′ ✅ | `StateProbe.fieldOf` 归位（已完成 `46cb88a`） | — |
| 阶段三 | `native-hook.cpp` / `ActivityThreadHook` / 纯膨胀 | 不在近期 |

### 1.1 阶段一：注入收敛 + 启动链拆分（**✅ 已完成，已归档**）

主计划（已归档）：`../archive/已完成计划-2026-12/计划-重构阶段一-钩子注入收敛与启动链拆分.md`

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

### 1.2 阶段二：状态收敛（**当前主线，M3**）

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

### 1.7 被吸收/作废/已归档的旧计划

**2026-12-11 归档 7 篇到 `../archive/已完成计划-2026-12/`**（见该目录 README 的登记表）：

| 文档 | 原因 |
| --- | --- |
| `计划-重构阶段一-钩子注入收敛与启动链拆分.md` | **已完成**（1.1 + 1.2，真机 12/12） |
| `计划-新一轮重构-注册表收束与代理拆分.md` | 研究稿，结论已被第二阶段计划吸收 |
| `计划-当前主线-嵌合方案与native补缺.md` | 11-29 旧主线 |
| `计划-阶段0与测试体系补齐.md` | 已被 `module-test` matrix 替代 |
| `计划-目标导向路线评估.md` / `计划-可运行优先与C-dual.md` / `计划-GOT白名单黑名单与WebView.md` | 评估稿/路线稿，结论已进主题册与现状文档 |

**仍在 `docs/计划/` 根目录的"已吸收"条目**（保留文件，勿单独执行）：

| 文档 | 处置 |
| --- | --- |
| `计划-process-slot缺陷登记-20261127.md` | **已被主计划吸收**（§九 三个缺陷、§十三 stub 泄漏）；保留作历史，勿单独执行 |
| `计划-多实例支持缺口清单.md` | **已被主计划吸收**（§12 / §14）；保留作历史 |
| 原 `计划-第二阶段-槽位缺陷与代理拆分.md` | **2026-12-08 更名为** `计划-第二阶段-进程与生命周期治理.md` |
| 8 篇"⚠ 本文件已并入主题册"的存根 | **故意保留**，只用于维持旧引用路径（移动会破坏引用） |

---

### 1.8 从模块数据看下一步（2026-12-10 度量，`../现状/质量/现状-代码演进度量-20261210.md`）

**全仓 51 890 行 / 15 个模块；依赖无环、无逆向边**（分层健康）。真正的信号在"聚合点"和"无归属的大文件"。

| 模块（行数） | 现状 | 与本计划的关系 |
| --- | --- | --- |
| **core:virtualization 17 220（33.2%）** | 唯一聚合点，依赖 8 个 core 模块 | **M3 的全部改动都在这里**；也是"必须删旧状态"的原因 |
| core:systemserviceproxy 8 539 / core:binder 7 883 | 第二大两块；`SystemServiceProxyManager` 2 530 NLOC 是全仓最大单文件 | 计划排在**阶段三**（纯膨胀），本轮不动 |
| core:hook 3 263（native 另计 7 305） | C++ 热点 `sc_serve_notif` CCN **155** | 阶段三；规则 21 冻结 JNI/hook 入口 |

**`core:virtualization` 内部 Top 6（占 54%）与归属**：

| 文件 | 行数 | 归属 |
| --- | --- | --- |
| `engine/VirtualEngine.kt` | 2 959 | **M3（正在动）** |
| `engine/ActivityThreadHook.kt` | 2 123 | 明确不拆（§三 #2），CCN 热点留阶段三 |
| `lifecycle/VirtualApplicationManager.kt` | 1 341 | R1 目标已达成，不再动 |
| `lifecycle/VirtualResourceManager.kt` | 1 128 | ⚠️ **无归属**（登记） |
| `process/VirtualMultiProcessManager.kt` | 943 | 多进程，不紧急 |
| `window/VirtualWindowManager.kt` | 816 | ⚠️ **无归属**（登记） |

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

### 1.11 计划的自我检查：职责分割 / 可测试性 / 重复实现（**2026-12-10，诚实评估**）

> 用户提问：当前计划是否**职责清晰地分割了大文件**、**加强了可测试性**、**尽量消除了重复**。
> 结论：**三项都没做到**。M3 只解决"五份状态"这一个问题，下面是缺口与补的批次。

#### 1.11.1 缺口一：大文件职责分割 —— 计划里**没有**

| 文件 | 行数 | 函数（公开/私有） | 职责是否单一 | 计划里有没有 |
| --- | --- | --- | --- | --- |
| `SystemServiceProxyManager.kt` | **3 532** | 141（31/110） | ❌ 几十个系统服务代理的分发混在一个文件 | 只有旧计划 §二 P2 的"按族拆 5 文件"，**未排期** |
| `VirtualEngine.kt` | 2 959 | 71（**46 公开**） | ❌ 门面 + 初始化编排 + 启动/停止 + 槽位/租约 + 诊断 | M3 动它，但**不拆** |
| `ActivityThreadHook.kt` | 2 123 | 32（11/21） | ⚠️ 内聚（public 少），但 CCN 热点集中 | 明确"不拆"（有理由，保留） |
| `VirtualResourceManager.kt` | 1 128 | 30（17/13） | ❓ 未判定 | **没有** |
| `VirtualWindowManager.kt` | 816 | 39（**37 公开**） | ❓ 未判定 | **没有** |

**⇒ 补批次 S（职责分割）**：

| 批 | 目标 | 判据 | 前置 |
| --- | --- | --- | --- |
| **S-1** | `SystemServiceProxyManager` 按代理族拆 5 个文件（Notification / Device / Ui / System / 门面） | 每文件 ≤800 行；每个族可对 `proxyDefaultFor` 纯 JVM 单测 | 无（属 `core:binder`，与 M3 不冲突） |
| **S-2** | `VirtualEngine` 拆 `LaunchOrchestrator` / `StopOrchestrator` / `InstalledAppsRepository` / `SlotStateService` | 公开函数 ≤15；每块有 Test；golden 12/12 | **M3-4 之后**（M3 正在改它，同时拆会互相踩）。**设计见 `../设计/设计-引擎门面扇出与拆分边界.md`** |
| **S-3** | 判定 `VirtualResourceManager` / `VirtualWindowManager` / `VirtualConfigurationManager` / `StateProbe` 的职责 | 能拆则拆；不拆的必须写"为什么内聚"（镜像文档「职责」节） | 无 |

#### 1.11.2 缺口二：可测试性 —— 只有 M3-1 沾了一点边

现状：纯 JVM 测试集中在 `process/`（`LaunchPlanner` / `SlotReconciler` / `SlotLeaseRegistry` / `StubRegistry` / `InstanceRuntimeRegistry`）。
**反例**：`VirtualEngine` 71 个函数、`SystemServiceProxyManager` 141 个函数，几乎无纯 JVM 测试（全依赖 Android/Binder）。

**⇒ 补两条贯穿性要求**：

| 要求 | 说明 |
| --- | --- |
| **决策逻辑不得写在 Android 依赖类里** | 已有正例：`LaunchPlanner`（纯决策）、`rewriteTarget`（拆分时抽出）、`SlotReconciler`（纯判定）。新代码照此办理 |
| **拆分必须带纯 JVM 测试**（规则 9 已有） | 补一条量化判据：**每个新文件的公开函数中，至少一个被 `*Test.kt` 直接调用**；做不到就在镜像文档「约束与坑」写明原因 |

**⇒ 补批次 T（可测试性）**：

| 批 | 目标 | 判据 |
| --- | --- | --- |
| **T-1** | 把 `SystemServiceProxyManager` 的 `proxyDefaultFor`（17 NLOC / CCN 18）抽成纯函数 + 单测 | 纯 JVM 测 5 类返回值的默认值 |
| **T-2** | `ActivityBinderWrap.handleStart`（173 NLOC）的**参数改写决策**外移（像 `rewriteTarget` 那样） | 改写前后 Intent 的纯函数测试 |

#### 1.11.3 缺口三：重复实现 —— **计划里零批次**，但「该不该消除」要按文档分类

CI 的 jscpd 只能抓 token ≥30 的复制；**2 行的短复制全漏**。新增 `tools/metrics/dup-funcs.mjs` 后实测：

```
Kotlin 函数: 1962 个，文件: 212 个
同签名 + 同实现体: 30 组 / 涉及 72 处 / 可消除约 170 行（保留 1 份）
```

**但"能删"不等于"该删"。** 按 `架构-迭代史与设计意图.md`（12 条「已做过不要再做」）与
`调研-重复定义与代码膨胀-20261130.md`（已有分类）的判据，逐组定性：

| 组 | 份数 | 定性 | 依据 |
| --- | --- | --- | --- |
| **`invokeOriginal(method, args)`** | **13** | **上游模板批量生成 ⇒ 不单独改，并入 S-1** | 11 处在 `SystemServiceProxyManager` 的独立 handler 内部类里；调研 §五 结论 3：「同模板批量生成……不是失控，是**没有抽象**」。抽基类要动 13 个类的继承结构 |
| **`fieldOf(cls, name)`** | 2 | ✅ **可消除**（违反自家约定） | `diag/Reflect.kt` 的 KDoc 明写「诊断代码**共用一份**」；`StateProbe` 又复制一份。两者同模块（`internal` 可见） |
| `findFieldInHierarchy` | 2 | ❌ **不能合并**（跨模块） | `ActivityBinderWrap`（`core:binder` L3）与 `WebViewWarmup`（`core:virtualization` L4）。合并会让 binder 反向依赖 virtualization ⇒ **分层约束优先于消除重复** |
| `luhnCheckDigit` | 2 | ⏸ **不轻动**（跨模块 + 上游未完成） | `SystemServiceProxyManager`(binder) 与 `IdentitySpoofingEngine`(hook) 各一份；要合并得挪到 `core:model`，属"上游没有抽象"的遗留 |
| `getBitmap(icon)` | 2 | ❌ **故意重复，保留** | `ShortcutProbe` 是 v110/v112 的 **gate witness**，KDoc 明写"bypasses Timber entirely"——**诊断不能依赖被测代码**，否则测的是自己 |
| `nestedKeys(key)` | 2 | ❌ **故意重复，保留** | 另一份在 `LoginProbes` 内是**局部函数**，同属诊断独立实现 |
| `persist()` / `freshLoad()` | 各 2 | ⏸ **低优先** | `NotifPolicy` / `PathSpoofConfig` 两个策略类同构；抽基类收益小、会让两个策略类绑在一起 |

**⇒ 按"能删 + 该删"收敛后，30 组里真正可动的只有 1 组（`fieldOf`）+ 上游抽象（并入 S-1）。**

**⇒ 修正我之前的判断**（诚实记录）：

| 我先前说 | 文档纠正 |
| --- | --- |
| "D-1：`invokeOriginal` ×13 → 一个内部函数，40 行零风险" | **错**：那是 13 个独立 handler 类的模板，抽公共基类属于 S-1 的工作量，不是"零风险小改" |
| "D-3：`nestedKeys` / `getBitmap` 抽公共工具" | **错**：这两组是**诊断刻意独立**（规则 14：探针只读观测，不能依赖被测实现） |
| "D-2：`findFieldInHierarchy` 也收敛" | **错**：跨模块，合并会制造逆向边（CI 的 `module-deps` 门禁会直接红） |

**⇒ 处置（替代原 D 批）**：

| 批 | 动作 | 判据 |
| --- | --- | --- |
| **D-1′** | `StateProbe.fieldOf` → 改用 `diag/Reflect.fieldOf`（删 11 行） | `grep "fun fieldOf"` 只剩 1 处；`StateProbe` 行为不变 |
| **D-2′** | `invokeOriginal` ×13 的收敛**并入 S-1**（拆代理族时统一基类） | S-1 完成后该组消失，不单独立项 |
| **D-3′** | `dup-funcs.mjs` 接 CI（report only），**只报告不判定** | 每次 PR 能看到组数变化；不做 `--strict` |
| — | 诊断独立实现（`getBitmap`/`nestedKeys`）与跨模块重复（`findFieldInHierarchy`/`luhnCheckDigit`） | **在各自镜像文档「偏差登记」写一行"必要重复 + 原因"**，避免下次又当新问题 |

**目标**：`dup-funcs` 从 30 组降到 **29 组**（只消灭 `fieldOf`）—— **不是 15 组**。
**理由**：这个项目的重复大多是"上游未抽象"或"诊断刻意独立"，**为数字好看去合并会违反分层与诊断独立性**。

#### 1.11.4 排期（插进现有顺序）

```
现在        M3-2 影子双写（core:virtualization，动 VirtualEngine）
可并行      D-1′（StateProbe.fieldOf，删 11 行，与 M3 不冲突）
M3-4 之后   S-2（拆 VirtualEngine）、S-1（拆 SystemServiceProxyManager，顺带收 invokeOriginal ×13）
随时        S-3（判定 4 个无归属文件）、T-1 / T-2
不做        D-3′ 之外的重复消除（诊断独立 / 跨模块重复一律保留并登记）
```

**⇒ 建议下一轮先做 D-1′**：只有 11 行、零行为变化、消灭"违反自家唯一实现约定"这一处；
其余重复按 §1.11.3 的分类**保留或并入 S-1**，不为数字好看去合并。

**另有一项不在本节能覆盖、但已单独设计**：**stub 命名三方一致（类 / manifest / 名字表）** —
本应"从编译器解决"，方案见 `../设计/设计-stub组件命名编译期一致性.md`
（KSP 注解槽对象 → 生成 `StubCatalog` → 构建期校验 manifest；改名字/数量/删组件都会构建失败）。
它不属于"重复消除"，但它和 S-1（拆代理族）一样是"结构性收敛"，排在 M3 之后、S-1 之前或并行。

#### 1.11.5 判断重复可否消除的四问（新增，防止下次再误判）

| # | 问 | 若"是" |
| --- | --- | --- |
| 1 | 是不是**诊断/探针**代码？（`diag/*`、`ShortcutProbe`、gate witness） | **保留** —— 探针必须独立于被测实现，否则测的是自己 |
| 2 | 合并会不会造成**跨层依赖**？（如 binder → virtualization） | **保留** —— 分层优先，CI 的 `module-deps` 门禁会红 |
| 3 | 是不是**上游同模板批量生成**（GMS 代理 8 个、handler 13 个）？ | **不单独立项** —— 并入对应族的拆分批次 |
| 4 | 是不是**同名异值**（如 `BIND_TIMEOUT_MS` 8000 vs 5000）？ | **只改名/加注释，不合并** —— 值不同就是语义不同（调研 §七 待确认项） |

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
   - **例外（用户 2026-12-11）**：**较大改动可以同时 dispatch `module-test` 与 `container-build`**，
     不必等测试绿再打包 —— 两者并行，产物到了先验真机、测试结果后到再核对。
     判据：改动涉及 ≥3 文件或触碰 hook/路径/槽位状态（如 M3-2/M3-3/M3-4）
3. 计划里引用"已验证"的结论时，必须指向 `../输出/记录/` 里的实测证据，不能只引计划本身
4. **文档 / 计划 / 设计提交不触发 CI**：四个 workflow 的 `on:` 都只有 `workflow_dispatch`，
   **不要为纯文档提交去 dispatch 编译**；需要验证时才显式 dispatch 一次。
4b. **非核心模块的重构不触发容器编译**（用户 2026-12-11）：
   | 改动范围 | 跑什么 |
   | --- | --- |
   | `docs/` / `tools/` / `.github/` / `probe/` | **不跑**（工具脚本有本地毫秒检查） |
   | `app/` / `feature/` 的**非核心**重构（如移包、改名） | **只跑 `module-test`**（它含 `compile-app` job，能查编译） |
   | `core/*`（尤其 hook/路径/槽位状态） | `module-test` + `container-build`（需要真机产物） |
   **理由**：容器编译 4–5 分钟、只产 APK；而 `app` 层编译错误由 `module-test` 的 `compile-app` job 已经覆盖。

5. **改 `.github/workflows/*.yml` 必须本地 YAML 校验后再 push**：

   ```powershell
   python -c "import yaml;yaml.safe_load(open('.github/workflows/module-test.yml',encoding='utf-8'))"
   ```

   **为什么加这条（2026-12-10 踩过，5 次）**：给 `module-test.yml` 加 step 时，step 名写成
   `- name: Duplicate function bodies (jscpd blind spot: short copies)` —— 未加引号的标量里出现
   `: ` ⇒ YAML 解析成嵌套映射 ⇒ **整份 workflow 无效**。GitHub 对无效 workflow 的处理是：
   **每次 push 都记录一个 `event=push`、无 job、conclusion=failure 的 run**（名字显示为文件路径），
   看起来像"文档提交也触发了 CI"，实际是**每次 push 都在校验这份坏文件**。
   修复：step 名加引号或去掉冒号；修好后 push 不再产生 push run。
