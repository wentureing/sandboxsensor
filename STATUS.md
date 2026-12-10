# 项目状态（STATUS）

> 最后更新：**2026-12-10**（容器 `baseline-v150` = **`507e49f`**；探针 **`9d3e87d`**（108 项）；真机 versionCode **241**）
> 本文件只回答「当前状态」。文档怎么找见 `docs/README.md`；
> **历史事实/边界**见 `docs/输出/记录/记录-STATUS20261125-归档.md`；
> **被推翻的结论**见 `docs/archive/`（引用任何结论前先对照一遍）。

---

## 0. 一句话现状

**主线已从"native patch 调优"转到"进程/任务归属与重构准备"**（2026-12-08 ~ 12-10）：

- **三维归属落地并真机验证**：`task` 归属（`baseIntent`）、进程归属（`topComponent → slot`）、栈顶归属三者分开记；
  `taskMismatch` 不再误判 `CONFLICT`，改为 `RUNNING` + `note=shared: task built by <A>, top is <B>`。
- **`adoptOrphans` 收养生效**（手动 `RECONCILE` / `launchApp` 触发路径验证过）。
- **注入契约可观测**：`S hook bind-begin proxy=true` / `bind stubAllocator=true` / `bind onGuestStarted=true`；
  CI 新增 `check-injection-points.mjs`（防"新增注入回调忘了挂"）。
- **跨 guest 启动链补齐**：`onGuestStarted` 已挂到**主路径** `ActivityManagerProxy.handleStartActivity`
  （之前只挂在兜底路径 `ActivityBinderWrap` 上 ⇒ 从来没被调用过，见 `记录-20261203` §17.11）。
- **探针 activity 分割**：`ProbeX1Activity` / `ProbeX2Activity` 可单独命令调用；`X3` 双包名回调用字符串自证（`echoOk=true`）。

**下一步**：重构阶段一（`docs/计划/计划-重构阶段一-钩子注入收敛与启动链拆分.md`），
第一件是 **`handleStartActivity` 拆分**（CCN=31，`onGuestStarted` 漏挂就发生在这段）。

**已知未闭环**：`orphan-remains` 只出现在"**无 task 的空闲进程**"上（`taskStub=-`），
按 `§17.6` 的设计由 `closeSlot` 手动兜底 —— **不是缺口，是设计边界**。

## 0.1 2026-12-08 ~ 12-10 本轮成果

| 项 | 结果 | 证据 |
| --- | --- | --- |
| **三维归属** | ✅ 真机 `note=shared: task built by com.sandbox.probe_<TS>, top is mark.via_<TS>` | `TASKS` 输出 |
| **`adoptOrphans`** | ✅ `adopted orphan slot=0 instance=mark.via_...` | 手动 `RECONCILE` 后 |
| **注入契约插桩** | ✅ `bind-begin proxy=true` / `stubAllocator=true` / `onGuestStarted=true` | `checks.log` |
| **`X3` 跨 guest 回调** | ✅ `X3c cb ok req=4660 res=-1 ... echoOk=true`，三处 token 一致 | `files/x3-result.txt` |
| **`X2` 让 via 开 bing** | ✅ 截图「搜索 - Microsoft 必应」完整渲染 | `probe-reports/shot-x2-2e1.png` |
| **`taskAffinity` 隔离** | ✅ 两个窗口各留一页（百度 / via 主页），切换不丢状态 | 三张截图对比 |
| **`BRING_TO_FRONT`** | ✅ `candidates=[2567,2568]`，按 instanceId 精确切 | `checks.log` |
| **CI 质量检查** | ✅ jscpd **5.27%** / detekt `UnusedParameter 22` / cppcheck `uninitMemberVar 3` / lizard 40+ | `module-test #131` |

## 0.2 更早的成果（保留索引，不再展开）

| 主题 | 入口 |
| --- | --- |
| native patch 同步化（F1+F2）、`sync_patch=9~10` | `记录-20261204-F1F2首测-sync生效但native缺失.md` |
| 加载监视 M1/M2 四个前提 bug | `评估-双份常量表的同类缺陷排查.md` |
| X2 跨应用传参首次打通（2026-11-29） | `记录-20261129-X2跨应用传参打通.md` |
| 探针 `nCreateProxy` 崩溃三层根因 | `调查-探针nCreateProxy崩溃的根本原因.md` |
| process slot 观测/复用/按 task 清理 | `docs/主题/册-进程与slot.md` |

| 项 | 状态 |
| --- | --- |
| 容器代码 | **`9945ea1`**（`baseline-v150`：A 修崩溃 + `core/diag_ring`（v148/FsRecord/JavaIo）+ **R2-6 `core/got_patch`**） |
| 探针 | **`edf2dbe`**，静态 **106 项**（含 `X2`、`H7`） |
| 设备包 | **`container-baseline-v150-9945ea1.apk`**（versionCode **178**；`versionName` 取主仓库 sha，正常不一致） |
| 探针可跑性 | ✅ **105 项 ok=97 / skipped=7 / fail=1(P28)**（`lm=1`，`unrelocated=0`，零崩溃） |
| via | ✅ 主页正常；**`X2` 打开 bing 已复验并完整渲染** |

> 口径（**2026-11-30 更正**）：**asset 名**取容器仓库 HEAD（`container-<branch>-<容器sha>.apk`）；
> **APK 内 `versionName` 仍取主仓库 `GITHUB_SHA`**（本轮 `1.0.0-edf2dbe`）—— 两者不一致是正常现象，
> 不要用 `versionName` 反推容器 sha。容器代码看 `git -C _ref/ShitJumpingVM log -1`。

---

## 1. 能力状态

**唯一权威表**：`docs/现状/README.md`「能力生效状态」+ `docs/现状/容器能力清单与回归方法.md`（14 项）
+ `docs/现状/容器自测覆盖矩阵.md` + `docs/现状/现状-启动链测试覆盖与可测试性.md` + `docs/现状/现状-native-关键过程基线.md`。

| 能力 | 状态 |
| --- | --- |
| Binder 代理 / `VirtualContext` 路径改写 / native GOT patch | ✅ |
| guest 路径重定向规则（v142 起） | ✅ |
| Java 层 I/O 重定向（默认 `debug.nextvm.javaIo=0`） | ✅ 开关可切 |
| 路径欺骗豁免（via 零欺骗、仍隔离） | ✅ |
| 合成路径「族根」翻译（ROOT_FORM，Java+C++） | ✅ |
| **process slot 观测 / 会话复用 / 按 task 清理** | ✅ 真机验证（`released stubs slot=0 killed=1/1`） |
| **三维归属（task / 进程 / 栈顶分开记）** | ✅ **2026-12-10 真机**（`note=shared: task built by <A>, top is <B>`） |
| **孤儿收养（`adoptOrphans`）** | ✅ **已覆盖**（2026-12-10 实证）：`adopt-scan orphans=[slot=0:pm=mark.via_<TS>, slot=1:pm=com.sandbox.probe_<TS>]` ⇒ **`processManager` 有记录**；有 task 的（slot 0）`adopted orphan` 成功；无 task 的（slot 1）`orphan-remains taskStub=-` 属"空闲进程"，按设计留给 `closeSlot` 兜底 |
| **注入契约可观测 + CI 静态检查** | ✅ `S hook bind-*` + `check-injection-points.mjs` |
| **跨 guest 回调（`startActivityForResult`）** | ✅ `X3` 字符串自证 `echoOk=true` |
| **多窗口 `taskAffinity` 隔离** | ✅ 两个窗口各留一页，切换不丢状态 |
| 容器自检（8 项 × 双进程）/ 诊断通道 | ✅ |
| 实例停止（STOP，真杀进程） | ✅ |
| 启动链顺序断言（C1–C12 × 8 样本） | ✅ |
| 干净安装一键冒烟 | ✅ |
| native 关键过程插桩 + 基线 | ✅（`[Dbg/native]` 三阶段；`spoof=0` 有解释） |
| WebView `file://` MIME | ❌ |
| 跨进程文件选择器 / NIO / 多实例 / 反检测接线 | ❌ / ⏸ |

---

## 2. 未决问题与下一步

> **2026-12-10 精简**：已结案/已修的从表里移除（#10 `N16`、#13 `(deleted)` 后缀、#18 规则表校验）；
> 完整历史见 `docs/archive/已完成过程记录-2026-12/`。

| # | 问题 | 现状 / 下一步 |
| --- | --- | --- |
| **0（最优先）** | **重构阶段一**（`docs/计划/计划-重构阶段一-钩子注入收敛与启动链拆分.md`） | **第一件：`handleStartActivity` 拆分**（CCN=31；`onGuestStarted` 漏挂就发生在这段的"主路径 vs 兜底路径"）。**第二件：`EngineHooks` 降级为私有函数**（8 个注入点，规模不足以独立模块；运行时断言与静态检查已由本轮插桩 + CI 覆盖） |
| **1** | **阶段二：`InstanceRuntime` 状态收敛** | 五份状态（`processSlot` / `slots[]` / `SlotLeaseRegistry` / `StubRegistry.inUseStubs` / `runningApps`）收敛 ⇒ **D-4 孤儿的终结**。收敛时一并解决 `candidatesFor` + `markInUse` 的竞态（`§17.10`） |
| **2** | **D-3 `uninstallApp`** | **2026-12-10 实测修正**：运行中卸载 `killed=1/1`、进程确实退出（`pidof` 空）⇒ **"不杀进程"的旧结论作废**（那次 `killed=0/0` 是进程本来没跑）；**仅剩 `apks/oat/` 的 `.cur.prof` 不回收**（3 个已卸载实例残留）。见 `记录-交接-20261210.md` §6.3 |
| **3** | **D-2 guest 能读容器真实目录** | 设计边界（`File.exists("/data/data/com.nextvm.app")` 即可判定）；只记录不改 |
| 4 | L2 两实例共用 slot | 属多实例缺口；用户已同意顺序但**暂缓** |
| 5 | WebView MIME | 未解决（两种出路均未做） |
| 6 | `J19/J20` 早期窗口 | 容器启动 10s 内 `getApplicationInfo(自己)` `NameNotFound`；见 `架构-就绪依赖与早期窗口.md` |
| 7 | 探针 `J26/J27` fail = 设计故意 | `javaIo=0` → Java 层不翻译 → `ENOENT`；判读跳过 |
| 8 | **native 职责分割（R2）** | `core/diag_ring.h` 已收编 v148/FsRecord；剩 `JavaIoRecord` 与 PropTrace；然后 `proc_spoof` / `seccomp_attr` / `got_patch`。见 `计划-重构阶段任务总表.md` R2 |
| 9 | **`native-hook.cpp` 8496 行** | 与当前问题无关，**明确不做**（阶段三） |
| 10 | **`detekt` 22 处 `UnusedParameter`** | 多为接口重写误报，已登记；不处理 |
| 11 | **探针 `suite` 默认值 / `setprop` 失效** | 已结案：磁盘 `getFilesDir()/probe-suite.txt` 可行，之前是"写了 A 实例、跑的是 B 实例"（`§17.9`） |


---

## 3. 设备与构建环境

| 项 | 值 |
| --- | --- |
| 测试设备 | `10AFA8169Z0039G`（vivo V2463A / Android 15 / arm64-v8a） |
| 设备时钟 | 比 PC 快约 2 分钟；日志按**设备时间**切片 |
| **干净安装后的日志** | logcat 拿不到该 uid 的 I 级日志 → 判定只读 `run-as` 下的文件 |
| 容器 | `1.0.0-<主仓库7位sha>`（与 asset 名的容器 sha 不同，见 §0 口径）；设备当前 `1.0.0-edf2dbe` |
| 探针 | 静态 **106 项**；运行时条数以报告为准（本轮探针未跑完，无法核对重复 id 数）；探针包 `edf2dbe` |
| appops | 干净安装清 `MANAGE_EXTERNAL_STORAGE` → 装后必须重授（脚本已做） |
| 签名 | 固定 keystore（`apksigner` SHA-256 校验） |
| 工具链 | Gradle 8.9 / NDK 27.1.12297006 / CMake 3.22.1 |

### CI 纪律

```powershell
node tools/release/gh-api.mjs --dispatch container-build.yml main ref="baseline-v150"  # 容器
node tools/release/gh-api.mjs --dispatch probe-build.yml main                          # 探针
node tools/release/gh-api.mjs --dispatch module-test.yml main ref="baseline-v150" `
  modules=":core:virtualization" test_filter="com.nextvm.core.virtualization.*"
```

- `push` 不触发编译；**一次只 dispatch 一个**（同 workflow 不许两个 run）；
- `module-test` 的 `compile-app` job 只编 `:app`（带上全部 `:feature:*`），防 app/feature 层编译错误漏到 container-build；
- 假绿守卫：每个 matrix job 校验 `tests>0`。

---

## 4. 文档导航（本轮新增已标注）

| 想了解 | 去哪 |
| --- | --- |
| 文档总索引 / 写作约定 | `docs/README.md` |
| **系统怎么运作** | `docs/架构/README.md`；**新增** `架构-native模块关系与技术路线.md`、`架构-进程名与包名身份模型.md`、`架构-slot租约与进程术语.md`；旧有 `架构-启动链契约.md`、`架构-两条bind路径的由来.md` |
| **为什么这么设计** | `docs/设计/README.md`；**新增** `设计-native重构与临时适配器.md`（含性能评估/选型）、`设计-process-slot测试分层与matrix.md` |
| **现在什么生效** | `docs/现状/README.md`、`现状-容器能力清单与回归方法.md`、**新增 `现状-native-关键过程基线.md`**、`现状-容器自测覆盖矩阵.md` |
| **native 全景（描述+计划一张表）** | **`docs/现状/现状-native全景与计划台账.md`**（2026-11-27 整理：代码事实、生效面、缺口、R2/N1a 状态、旧文档过时清单） |
| **hook 摸底 / 能力边界 / 功能使用频次** | **`docs/现状/现状-hook摸底与能力边界.md`**（9 类 hook、IO 八条缺陷、L3 欺骗代价、"一层全骗"只有 seccomp 可行、真机频次与未使用清单） |
| **下一步路线（可运行优先 + 欺骗可选）** | **`docs/计划/计划-可运行优先与C-dual.md`**（C-dual 真路径、`EnvSampler` 采样层、L0–L3 欺骗分级、MT 文件管理为第一验收） |
| **接下来做什么** | `docs/计划/README.md`；**新增** `计划-重构阶段任务总表.md`（R1–R4 + DoD）、`计划-native-N1a-path-spoof.md`、`计划-多实例支持缺口清单.md`；旧有 `计划-B4-4剩余批次边界.md`、`计划-启动链已知缺陷（重构后修复）.md` |
| **做过什么/证据** | `docs/输出/变更/20261127-process-slots-会话复用与UI解绑.md`、`docs/输出/记录/记录-诊断通道与零代码调试手段.md`、`docs/输出/探针-检测项清单.md`、**`docs/输出/记录/记录-20261130-加载监视异步化真机验证.md`（最新一次真机判据 + crash 符号定位方法）** |
| **单轮改完怎么测（等待时间表 / 五阶段）** | **`docs/输出/操作/操作-单轮开发测试流程.md`**（容器固定 10s、guest 只轮询 golden、判定只读文件） |
| **崩溃偏移 → 函数名怎么查** | `tools/tmp/locate-crash.py`（从 APK 解 `.so` 解析 ELF 函数符号表；`python tools/tmp/locate-crash.py dist/c.apk 480ac`） |
| 哪些结论是错的 | `docs/archive/错误结论-2026-11/README.md` |

---

## 5. 排查第一站

1. guest 行为异常但没崩溃/没栈 → `GuestBreadcrumb`（`<沙箱>/files/breadcrumb-<pid>.log`，tag `BootCrumb`）；
2. 判是否"早期窗口"（`docs/架构/架构-就绪依赖与早期窗口.md`）；
3. **native 相关** → `docs/现状/现状-native-关键过程基线.md` + `files/debug-trace.log` 的 `[Dbg/native]`；
4. 最后才看探针 P/N/W 系列与 native 栈。
5. **干净安装后不要用 logcat 判定** —— 读 `files/checks.log` / `files/debug-trace.log`。
