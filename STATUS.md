# 项目状态（STATUS）

> 最后更新：**2026-12-04**（容器 `baseline-v150` = **`59702e3`**：G3 回退 + **F1+F2 同步单库 patch** + `N-2a` seccomp 安装段收敛 + `state.h`；
> 真机 versionCode **193**；探针 `da040d4`（107 项）；
> 真机（重启后）：**106 项 ok=97 / skipped=7 / fail=2(P28 预期、H8)**、`sync_patch=9~10`、`sync_slow=0`、`applied=2~3 slots=17~29`；
> **G3（`libAllow=libjavacore`）已默认关闭**，实验保留在容器分支 `feature/g3-libjavacore`；
> 见 `docs/输出/记录/记录-20261204-F1F2首测-sync生效但native缺失.md`、`docs/架构/架构-首次启动异常.md`）
> 本文件只回答「当前状态」。文档怎么找见 `docs/README.md`；
> **历史事实/边界**见 `docs/输出/记录/记录-STATUS20261125-归档.md`；
> **被推翻的结论**见 `docs/archive/`（引用任何结论前先对照一遍）。

---

## 0. 一句话现状

**patch 系统已从"异步 + 全量"改为"`dlopen` 返回点同步 patch 单库"**（F1+F2）：
`sync_patch=9~10`、`sync_slow=0`（单库均 <5ms）、探针 106 项 `ok=97`。
**但 `late_passes` 仍 19~34** —— 因为非 ELF 路径（`.dex/.oat`）的 `dlopen` 会尾匹配失败并各投一趟异步（待 **F3**）。

**G3（patch `libjavacore`）已回退**：它让 Java 层 I/O 也被翻译（`J26/J27` 转 ok），
但引入 **via 首页不加载** 与 **via 无法用返回键退出** 两个缺陷，且冷启动 patch 窗口更长。
实验保留在容器分支 `feature/g3-libjavacore`。

**首次启动异常**是当前最重要的测试方法学风险：干净安装后**第一次**启动可能卡死或缺 native 项，**重启即恢复**
（见 `docs/架构/架构-首次启动异常.md`）⇒ 干净安装基线必须跑两次取第二次。

**下一步**：F3（非 ELF 后缀 skip）→ `late_passes` 降到个位数；然后回到 native 重构主线（R2 剩余 / R1 启动链）。

## 0.1 2026-12-01 结果（A 合入 + 两处 ring 迁移）

| 判据 | 结果 | 证据 |
| --- | --- | --- |
| A 修崩溃（`d_ptr` 归一化） | ✅ | `patch skip: unrelocated` 计数=0（是"修对了"而非"跳过"）；零崩溃 |
| 探针 `suite=all` | ✅ **105 项 ok=100 / skip=4 / fail=1** | fail 仅 `P28.sdcard_write`（预期：沙箱无测试文件、宿主文件未改写） |
| `applied/slots` | ✅ `applied=3 slots=29`（+5s） | 与 A 单独验证一致 |
| `lm=1` 生效 | ✅ | `load monitor allow libdl/libart` + `hit` 多行 + `patch async pass #1 done` |
| `X1` / `X2` | ✅ 双 ok | `X1 dispatched target=mark.via/mark.via.Shell`；`X2 action=VIEW data=https://www.bing.com` |
| X2 真实效果 | ✅ bing 完整渲染 | 标题「搜索 - Microsoft 必应」+ 中文/图片/布局全对（`probe-reports/shot-x2.png`） |
| `core/diag_ring.h`（v148 + FsRecord 迁移） | ✅ 无回归 | 同版本三轮 + 回退对照 `defbe15` 结果完全一致 |
| 遗留偶发 | ⚠️ `Scudo: corrupted chunk header`（`probe-runner` 线程，3 轮中 1 次） | 已登记队列，非 FsRecord 迁移引起（同版本 run3 全绿） |

## 0.2 2026-11-29→30 上一轮成果（保留）


| 项 | 结果 | 证据 |
| --- | --- | --- |
| **X2 跨应用传参打通** | 探针 → 容器内 via 打开 bing，截图确认标题「搜索 - Microsoft 必应」、中文/图片/布局全对 | `docs/输出/记录/记录-20261129-X2跨应用传参打通.md` |
| **加载监视 M1/M2 生效** | `applied=2 slots=17`；`hook-syms.log` 有 `libart.so/android_dlopen_ext` + `libdl.so/__loader_android_dlopen_ext` | 同上 |
| **4 个使 M1/M2 失效的 bug** | ①`classify_lib` 库级 skip 短路 ②重定位表判空未算 `rela_dyn` ③`install_hooks_callback` 硬编码跳过 `libart.so` ④hook 表缺 `__loader_android_dlopen_ext` | `docs/输出/调研/评估-双份常量表的同类缺陷排查.md` |
| **探针崩溃根因（三层）** | ①`UiProbe` 在 `onCreate` show `PopupWindow`→`enableHardwareAcceleration` ②hook 在 EGL/GLES `dlopen` 返回路径全量 patch ③本质是把重活放进 `dlopen` 返回点 | `docs/输出/调研/调查-探针nCreateProxy崩溃的根本原因.md` |
| **修法（待验证）** | 加载监视**异步化 B′**（hook 内只 dirty+notify，遍历移到 `patch_thread_main`）+ 图形栈加载不触发 + `UiProbe` 移到 `onWindowFocusChanged` | `docs/输出/变更/20261129-加载监视异步化与探针时机.md` |
| **A/B 开关** | `debug.nextvm.loadMonitor=0` → `applied` 0↔2、`hook-syms.log` 有↔无、崩次数 1↔6 | 同上 |
| **诊断增强** | `hook-syms.log`（符号级清单 + `jmprel=/rela_dyn=` + `load monitor hit/allow/skip`）；`hook stats` 增 `rules=`/`diag_no_xlat=`/`patch_req=`/`patch_pass=` | 同上 |
| **CI 守卫** | `check-hook-tables.mjs`（规则表 ↔ hook 表 ↔ Kotlin 常量三方一致性） | `.github/workflows/module-test.yml` |
| **CI 产物命名** | `container-<branch>-<container-sha>.apk`（sha 取容器仓库 HEAD） | 同上 |
| **层级档位** | `bare/isolate/content/full` + `TIER_SET/LIST`；`mark.via=content` 与旧模板等价 | `docs/设计/设计-白名单分级与hook生效矩阵.md` |
| **缺陷登记** | #18（规则表 ↔ hook 表缺校验）已登记，CI 守卫已补 | 本文件 §2.1 |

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
| **process slot 观测 / 会话复用 / 按 task 清理** | ✅ 真机验证（pid 不变、`released stubs slot=0 killed=1/1`） |
| 容器自检（8 项 × 双进程）/ 诊断通道 | ✅ |
| 实例停止（STOP，真杀进程） | ✅ |
| 启动链顺序断言（C1–C12 × 8 样本） | ✅ |
| 干净安装一键冒烟 | ✅ |
| **native 关键过程插桩 + 基线** | ✅（`[Dbg/native]` 三阶段；`spoof=0` 有解释） |
| WebView `file://` MIME | ❌ |
| 跨进程文件选择器 / NIO / 多实例 / 反检测接线 | ❌ / ⏸ |

---

## 2. 未决问题与下一步

| # | 问题 | 现状 / 下一步 |
| --- | --- | --- |
| **0（最优先）** | **native 职责分割（R2）** | A 修崩溃后 native 是唯一主线：`core/diag_ring.h` 已收编 v148/FsRecord，剩 `JavaIoRecord`（→ `OverwriteRing`）与 PropTrace（语义不同，先评估）；然后 `proc_spoof` / `seccomp_attr` / `got_patch`。判据见 `docs/计划/计划-重构阶段任务总表.md` R2 |
| **1** | **B4-4 剩余 f′/g/g′/h** | a–f 已完成（VAM 1 633 行）。下一步 **B4-4f′**：`attachBaseContext` 编排 + `disableCheckJniForGuest`（叶子已搬成 object → 零注入）。见 `docs/计划/计划-重构阶段任务总表.md` R1 |
| **2** | **native 重构第一轮（N1a）** | ✅ **已落地**：`core/path_spoof.{h,cpp}` + 33 条 golden 向量 + host 测试。下一步 **N1b**（`proc_spoof` 拆"读 + 转"） |
| 3 | L2 两实例共用 slot | 属多实例缺口（M4）；用户已同意顺序但**暂缓**，见 `计划-多实例支持缺口清单.md` |
| 4 | L3 legacy 回退崩溃可诊断 | `bin.mt.plus` 崩溃；先补"framework bind FAILED 完整栈 + 明确原因" |
| 5 | L4/L5/L6 两条路径不一致 | provider 成功率 / `mInitialApplication` / legacy 三段 patch；**行为变更，逐条走变更流程** |
| 6 | WebView MIME | 未解决（两种出路均未做） |
| 7 | L11 `Standard00` 与 guest 内部固定名重叠 | 已登记；修法候选：`getStubForApp` 改 `Standard04` 或按活跃 task 避让 |
| 8 | `J19/J20` 早期窗口 | 容器启动 10s 内 `getApplicationInfo(自己)` `NameNotFound`；见 `架构-就绪依赖与早期窗口.md` |
| 9 | 探针 `J26/J27` fail = 设计故意 | `javaIo=0` → Java 层不翻译 → `ENOENT`；判读跳过 |
| 10 | 探针 `N16` **已结案（2026-11-27）** | 换探针 `2e7e675` 后实测 `N16.libc_maps lines=3252 pkg_hit=18`，与 `N10`（`fopen` 路径）一致；`spoof/maps_lines` 仍 0 且解释成立（无 native 读者）。见 `docs/输出/变更/20261127-golden重采与探针2e7e675.md` |
| 11 | 探针报告 `106` 条 / `99` 唯一 id | `ContentProvider.onCreate` 与 `Activity.onCreate` 各跑一轮 → `N11..N16`、`P28` 重复；首轮处于早期窗口故 N 系列首轮 fail。合并时按 id 去重或 provider 阶段不跑 native 项 |
| 12 | `P25/P26` 取样时机 | `UiProbe` 在 `ProbeActivity.onCreate` 跑，`P27` 同时显示 `token=false attached=false` → `BadTokenException`。改到 `onWindowFocusChanged`/`onResume` 之后再跑（探针侧改动） |
| 13 | `(deleted)` 后缀剥离 **已修（2026-11-27）** | 上游 fork 前遗留（`a1871a6`/`e590c32`，woand）：长度手写 11（实际 10）⇒ 剥离永不生效 ⇒ maps 里带该后缀的 guest apk 行被整行丢弃（实测零触发）。已改为 `kDeletedSuffixLen`（`sizeof - 1`，两处共用）+ 3 条向量 + 3 条不变量 + CI 静态守卫。见 `docs/输出/变更/20261127-deleted-suffix-11to10.md` |
| 14 | **`Runtime.nativeLoad` hook 从未装成功**（待诊断） | 上游 `7cdcf01` 就有（本意修 CheckJNI null caller 崩溃），但 logcat/debug-trace 无 `SUCCESS` 痕迹。批 3 先补"失败分支落盘"，不直接修 |
| 15 | **5 个 JNI 导出无调用方**（待清理） | `nativeGetRecent`/`nativeClearRecent`/`nativeGetStats`/`nativeResetStats`/`nativeInstall`；`check-jni-contract` 一直提示，批 3 删除 |
| 16 | **slot 释放误杀**（未复现，待观测） | 派发 `P1$Standard00` 后 `checks.log` 记 `S slot released stubs slot=1 killed=1/1` ⇒ Activity 未进 `onCreate`（首次 W-ext 失败的根因）。批 3 先加 slot 生命周期观测 |
| 17 | **容器内多级返回直接退出**（暂不修复，仅登记） | `enableOnBackInvokedCallback=true` + `StubActivity : Activity()`（缺 `ComponentActivity` 的 `OnBackPressedDispatcher` 桥接）⇒ 用旧返回 API 的 guest（如 YESPDF）在多级页面按返回一次退到底；via 因自实现 `OnBackInvokedDispatcher` 而正常。证据与修复方案（A 改 manifest / B 换父类）见 `docs/输出/调研/调查-容器内返回键直接退出.md` |
| **18** | **加载监视规则表与 hook 表缺一致性校验**（2026-11-29 登记，暂不编码） | 见下方 §2.1 |

### 2.1 缺陷 #18 详情：规则表 ↔ hook 表缺交叉校验

| 项 | 内容 |
| --- | --- |
| **现象** | `LibAllowDefaults.LOAD_MONITOR` / `kLoadMonitorRules` 里放行了 `libdl.__loader_android_dlopen_ext`，但 **`g_hook_entries` 里没有这个符号** ⇒ `strcmp(sym_name, g_hook_entries[h].symbol)` 永不匹配 ⇒ M2 **白放行**，`applied` 恒为 0 |
| **为什么难发现** | 两份常量分属两个文件（`core/lib_filter.cpp` 的 `kLoadMonitorRules` vs `native-hook.cpp` 的 `g_hook_entries`），**没有编译期或测试期交叉校验**；症状与"库级 skip 短路"完全一样（都是 `applied=0`），本轮排查时被前一个 bug 掩盖 |
| **已发生的代价** | 本轮为它多跑了一轮真机（`3e0d9e3` 时只有 `load monitor allow` 没有 `patch syms:`），并误判过两次 |
| **建议修法（择一）** | ①**单一来源**：把规则表与 hook 表都定义在 `lib_filter` 可访问的头里，规则表直接引用 hook 表的符号名；②**启动期断言**：`nativeInit` 末尾遍历 `kLoadMonitorRules`，每个 `sym_exact` 必须能在 `g_hook_entries` 找到，否则 `ns_write_diag_line(hook-syms.log)` 打 `load monitor CONFIG ERROR`；③**host 测试**：导出一个 `const char* const kHookSymbols[]`，测试断言"规则表符号 ⊆ hook 符号集" |
| **推荐** | **②+③**：② 保证真机上立刻可见，③ 保证 CI 上能拦。①改动面最大但最彻底 |
| **优先级** | **P2**：不阻塞当前验证，但**下次给加载监视加规则前必须先做**（否则同一个坑会再踩） |
| **同类风险（顺带登记）** | `LibAllowDefaults.SYM_ALLOW`（G3）与 `g_hook_entries` 也是两份常量，存在同样的漏配风险 |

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
