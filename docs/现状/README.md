# 现状（`docs/现状/`）

> 回答：**现在到底是什么样**——能力是否真的生效、哪些代码是死的。
> 这是「事实快照」，会随代码变化而失效，**每次大改后要回来更新**。

---

## 一、文档

| 文档 | 内容 | 时效 |
| --- | --- | --- |
| **`零调用扫描报告.md`** | 哪些类/方法写了但**从未被调用**（含行数、调用点判定） | 2026-11-24 快照 |
| **`质量/`**（子目录） | **`现状-对抗能力逐层盘点-20261213.md`（已实现 / 不完善 / 待实现 三块 + 每层技术与暴露点）**、`现状-重复实现与双重真相-20261212.md`（7 张空表 / `isVirtualPackage` 6 份 / 真重复 vs 结构性同名）、**`现状-计划删除但受阻清单-20261212.md`**（A 计划删但被依赖卡住 / B 零调用刻意保留 / C 时机未到）、`现状-代码演进度量-20261210.md`（体积·复杂度·依赖基线）、`现状-文档主题词图谱-20261212.md`、`现状-重构进度-20261211.md`、`代码体积基线.tsv`（改名映射见报告附录） | 2026-12-13 |
| **`索引.md`** | 旧版调研索引（历史入口，内容已并入本目录与 `docs/README.md`） | 2026-11-24 |

## 二、能力生效状态（2026-11-25 快照；2026-12-15 补记）

> 判据：**"代码存在" ≠ "生效"**。本表只记"实测/代码证据确认生效"的项。
> **2026-11-29 更新**：新增 B1/G1-G3/档位/`hook-syms.log`/`libcTrace` 三字段/`.rela.dyn` 缺失/加载监视缺失/探针时序 等行。
> **2026-12-15 补记**（下标 `[12-15]` 的行）：PathGateway、javaIo 新增/修正、包白名单与跨包启动门、探针 W40–W45；
> 其余 12 月结论以 `STATUS.md` 与 `docs/输出/记录/` 最新记录为准。

| 能力 | 状态 | 证据 / 备注 |
| --- | --- | --- |
| **B1 诊断路径前缀豁免** | ✅ **生效** | `[诊断路径]` 默认 `/data/user/0/com.nextvm.app/files/`；`diag_no_xlat` 在 `applied=81` 时达 **250**。见 `../输出/变更/20261128-分层开关与日志配置计划.md` §十一 |
| **G1 旧配置缺新节自动补默认** | ✅ **生效** | 删掉 `[诊断路径]` 整节 → 重启 → 自动重建，其它节保留 |
| **G2 native 诊断落文件** | ✅ **生效** | `checks.log` 出现 `diag roots set: count=1 csv=…` |
| **G3 `hook stats` 诊断字段** | ✅ **生效** | 含 `rules=<native 规则数>`（实测 `22`）与 `diag_no_xlat=<n>` |
| **A 符号级诊断 `hook-syms.log`** | ✅ **生效** | `libprobe.so` → `applied=12 syms=[open,stat,access,fopen,mkdirat,openat,syscall,mkdir,rename,unlink,__system_property_get,dl_iterate_phdr]` |
| **`libcTrace` 三字段** | ✅ **生效（`04df55c`）** | 每行含 `translated=` / `actual=` / `rules=`；过滤放宽到 `/data/data/`、`/data/user/` 与 `libprobe` |
| **`[层级档位]` 四级档位** | ✅ **生效** | `bare/isolate/content/full` + `TIER_SET/TIER_LIST`；首次生成的 conf 即含该节；`mark.via=content` 与旧模板等价 |
| **via 主页（B 态 + `content`）** | ✅ **生效** | 干净安装后生成 `homepage2.html`(6349)/`homepage.css`(5661)/`features`(751)，截图正常 |
| **via 离线页面列表** | ✅ **已修复（2026-12-05）** | 修复点 = **`getPackageName()`**：`wrapBaseContext` 之前 `Application.getPackageName()` 返回**宿主**（`ContextImpl` → `LoadedApk.mPackageName` 被 patch），之后返回 guest ⇒ via 用它拼的离线路径从 `/data/data/com.nextvm.app/...` 变成沙箱内的正确路径。证据：`../archive/错误结论-2026-12/merged-记录-20261205-via离线页面路径修复机制.md` §三（用户观察「8 个百度一下 + 2 个 bing」的路径被修复）。<br>⚠️ **本条曾被误记为「未解决（via 侧）」**（依据 `../输出/调研/结论-干净安装后离线保存异常的定位.md`，2026-11-29）—— 那份结论已被上述 2026-12-05 记录推翻。 |
| **native GOT patch 覆盖范围** | ⚠️ **默认只覆盖 app 库 + 加载入口两符号** | `openDiag=0` + `LibAllowDefaults` 空 ⇒ 其它系统库不 patch；加载监视 M1/M2 例外：`libdl.__loader_android_dlopen_ext` + `libart.android_dlopen_ext` |
| **patch 时机（F1+F2，2026-12-04）** | ✅ **`dlopen` 返回点同步 patch 单库** | 尾匹配定位 + `try_lock`（拿不到锁退化异步）；`sync_patch=9~10`、`sync_slow=0`（单库 <5ms）。**`late_passes` 仍 19~34** —— 非 ELF 路径（`.dex/.oat`）尾匹配失败后各投一趟异步，待 **F3**（非 ELF 后缀 skip）。见 `计划-patch损耗优化.md`、`代码镜像/core/hook/cpp/seccomp.md` |
| **GOT patch 崩溃（`d_ptr` 未重定位）** | ✅ **已修（A）** | `p < base → p + base` 归一化 + 256MB 窗口校验 + `patch skip: unrelocated` 诊断；真机 `unrelocated=0`（是修对而非跳过），探针零崩溃。见 `../输出/记录/记录-20261130-A-B双路线真机对照.md` |
| **GOT patch 纯逻辑已下沉 `core/got_patch`** | ✅ **R2-6（`9945ea1`）** | `fix_dyn_ptr` / `ptr_in_window` / `parse_dynamic` 可 host 测（G1–G7）；合并原 `ns_fix_dyn_ptr` + `ns_dyn_ptr_ok` + `rebase_ptr` 三份等价实现；**执行层（mprotect/写 GOT/屏障）仍留 native-hook**；遍历段待 R2-6b。见 `../代码镜像/core/hook/cpp/core/lib/got_patch.md` |
| **`.rela.dyn`（`DT_RELA`）遍历** | ✅ **已补（`04df55c` 起）** | `hook-syms.log` 增 `jmprel=<n> rela_dyn=<n>`；与 `DT_JMPREL` 共用打槽逻辑 |
| **GOT 写后内存屏障** | ⚠️ 未加（评估为非必需） | 实测屏障类调用全 0 命中；GOT 是数据经 `blr` 间接跳转，`__builtin___clear_cache` 非必需（见计划 §四"已否决"） |
| **加载监视（`System.loadLibrary`）** | ✅ **已生效（M1/M2）** | `hook-syms.log` 有 `load monitor allow libdl/libart` + `hit` 行；`applied=2→3`、`slots=17→29` |
| **`dlsym` 直调 / raw syscall 兜底** | ❌ **不存在（且明确不做）** | `dlsym` 是原理边界（探针 `H1` 固定为"预期绕过"）；`hooked_syscall` 只记日志；seccomp 只作诊断。见 `现状-dlsym直调与raw-syscall的兜底现状与代价.md` |
| **加载监视规则表 ↔ hook 表一致性** | ✅ **已加 CI 守卫** | `check-hook-tables.mjs` 断言三方一致；缺陷 #18 存档见 `../../STATUS.md` §2.1 |
| **探针 `N03–N09`** | ✅ **全 ok（2026-12-01）** | `lm=1` 下 `awaitHooksPatched` 等到 patch 完成再跑 native 项；`suite=all` 105 项 ok=100 |
| Binder 代理（AM/PM/系统服务） | ✅ 生效 | `installAllProxies` 在 `VirtualEngine.initialize()`（每进程） |
| `VirtualContext` 路径改写（26 个 override） | ✅ 生效 | 探针 W36：`getFilesDir()` 返回沙箱真路径 |
| native GOT/PLT patch（被 patch 的 so） | ✅ 生效 | 架构文档 + `NS_HOOK_SYSTEM_LIBS=0` 日志 |
| **路径重定向规则（guest 进程）** | ✅ **v142 起生效** | 之前 `rules=0`（规则只在主进程注册） |
| **native hook 覆盖面** | ✅ 已实现，但**默认生效面有限** | 27 条符号（2026-12-14 native 目录化后位于 `core/hook/src/main/cpp/` 各 `hooks/` 目录，行号失效）+ 16 个 Java `RegisterNatives` 方法（`debug.nextvm.javaIo` 控制）。库级过滤：容器自身/图形栈永不 patch，系统库默认不 patch（`NS_HOOK_SYSTEM_LIBS=0`）。见 `../架构/架构-hook实现现状-代码为准.md` |
| **`[12-15]` PathGateway（多级翻译）** | ✅ | `core/path/gateway.{h,cpp}`（normalize → terminal 根 PASS → hidden 子树 DENY → 规则 MAP → 越界 DENY）；via B 态 vsandbox 双前缀消失、javaIo `translated=0`、用户确认离线页面恢复 |
| **`[12-15]` javaIo 修复** | ✅（真机 W41/W42 通过） | `Linux.remove/chmod/link/symlink/readlink`、`UnixFileSystem.setPermission0/getSpace0`、observe-only 守卫；`debug.nextvm.libTranslate=1` 运行时开关；`link` 返回 EACCES（宿主同 → 平台行为） |
| **`[12-15]` 包白名单 + 跨包启动门** | ✅ 代码/单测通过；真机 W45 待跑 | `<guest files>/package-config.json` 的 `visibleHostPackages`；`PackageVisibilityPolicy`；`CrossPackageLaunchPolicy`；`PackageManagerProxy`（S4a–S4c 拆出 `PmTracer`/`GmsPackagePolicy`/`PackageInfoFactory`） |
| **`[12-15]` 探针 W40–W45** | ✅ 已交付 | W40 合成 dataDir / W41 javaIo 缺陷面 / W42 delete-chmod-symlink / W43 绘制链 / W44 窗口几何 / W45 包白名单＋跨包启动门（独立 Activity `ProbePackageActivity`） |
| **多实例** | ⏸ **开发暂停** | 合成路径不含 instanceId（`ProcessSlot.kt:193`），同包两份会互串；用户 2026-11-25 决定暂停，B 阶段不加 slot 签名 |
| **跨进程文件选择器** | ❌ **未接管（会跳出容器）** | via 设置「默认下载目录」时拉起了**系统** `DocumentsUI`，用户可选宿主真实目录 → 后续下载写容器外。`ACTION_OPEN_DOCUMENT(_TREE)` / `GET_CONTENT` / `CREATE_DOCUMENT` 目前**完全没拦截**。计划见 `../计划/计划-容器内文件选择器.md`（仅计划，暂不实现） |
| **NIO（`java.nio.file.Files`）路径翻译** | ⏸ **暂不实现**（2026-12-15 已有骨架 `javaio/nio2_hooks.cpp`，未注册） | `UnixNativeDispatcher` 0 覆盖（38 个路径相关 native）。用户 2026-11-25 决定：NIO 用得少，除严重危害权限外不做。见 `../输出/调研/调研-AOSP-hook契约对照.md` |
| **路径欺骗豁免（A 阶段，`6b5cfbe`）** | ✅ 已真机验证（后续多轮；旧「未装包验证」已过时） | `PathSpoofConfig` / `PathPolicy`：豁免 = 不产生合成路径、**保留**沙箱隔离；配置 `<filesDir>/path_spoof.conf`（首次生成默认含 `mark.via`）；`CmdReceiver` 三命令 `SPOOF_EXEMPT_ADD/REMOVE/LIST`；改完需重启。见 `../代码镜像/core/model/PathPolicy.md` |
| **合成路径的「族根」翻译** | ✅ **已修（`11f23d5` / `031eba8`）** | ROOT_FORM 匹配语义：以 `/` 结尾的规则同时拥有"去尾斜杠的根形态"，Java 与 C++ 同改；T39/T41/T42/T43 全绿（CI `45579005086`）。规则集合未变 |
| **G3 库级白名单（`libAllow=libjavacore`）** | ⛔ **默认关闭（2026-12-04 回退）** | 曾于 2026-12-03 默认启用，2026-12-04 用户复测发现引入两个缺陷：① **via 首页不加载** ② **via 无法用返回键退出**（最后一页不退出、主页也退不出）。实验改动保留在容器分支 **`feature/g3-libjavacore`**。恢复前须先解决上述偏移，并把 `SYM_ALLOW` 收窄到只读探测（写操作 `mkdir/unlink/rename` 风险最高）。历史归档 `../archive/错误结论-2026-12/` |
| **Java 层文件 I/O 重定向（v141）** | ⚠️ **默认关闭；12-15 修复后 `javaIo=1` 下 via 恢复** | `RegisterNatives` 替换 `libcore.io.Linux.open/access` 能装上（W38 曾通过），但历史问题会让 Via **完全不能交互**；PathGateway 修复后用户确认 via 离线页面恢复（当前工作状态 `javaIo=1`/`libTranslate=1`）。旧结论见 `../输出/记录/记录-JavaIoHook导致Via不可交互.md`。开关：`debug.nextvm.javaIo`。**注意与本表的 G3 是两套不同机制**：G3 是 GOT patch `libjavacore`，v141 是 `RegisterNatives` 替换 |
| `/proc/self` spoof、进程名、seccomp | ✅ 生效 | `ensureGuestApplicationBooted`（guest） |
| **native 关键过程插桩 + 基线** | ✅ 生效（`1.0.0-4f0e9d7` 首次实测；`1.0.0-edf2dbe` 复核） | `[Dbg/native]` 三阶段（bind/+5s/+20s）。**回归判据按同一 guest、同一阶段取值**：<br>· `1.0.0-4f0e9d7`（YESPDF，bind 时刻）`libs=415 patched=411 skipped_self=1 skipped_system=3`<br>· `1.0.0-edf2dbe`（探针 guest，bind 时刻）`libs=830 patched=823 skipped_self=2 skipped_system=5 applied=2`<br>两个数字都对 —— **不要跨 guest 比 `skipped_*`**。见 `现状-native-关键过程基线.md`、`../架构/架构-native模块关系与技术路线.md`、`../输出/记录/记录-20261130-加载监视异步化真机验证.md` |
| **native 重构（N1a `path_spoof`）** | ⏳ 计划就绪 | 抽 `synthetic_*` / `rewrite_virtual_path` / `maps_line_visible` / `transform_maps_line`（包名参数化）；原计划文档已归档：`../archive/已完成计划-2026-11/计划-native-N1a-path-spoof.md` |
| `WebViewWarmup`（provider 预热/修复） | ✅ 生效 | guest bind complete 时调度 |
| v138 进程 Application → guest | ✅ 生效 | 探针 W32：`currentApplication()` 的 class 是 `ProbeApplication` |
| **WebView `file://` 的 MIME** | ❌ **未解决** | 沙箱 `.html` → `text/plain`（Via 主页显示源码） |
| **process slot 观测 + 会话复用 + 按 task 清理（Step 0a–3）** | ⚠️ **核心链路已真机验证，UI 待人工** | `core/virtualization/process/`（`SlotStatus` / `SlotLeaseRegistry` / `SlotReconciler` / `SlotStatusProbe` / `SlotUsage` / `SessionReusePolicy` / `LaunchPlanner`）；`slotStatus()` 只读、`reconcileSlots()` 回收 STALE、`cleanupTask/cleanupSlot` 按 task 清理（不杀进程）、`launchApp(forceNewSession)` 开新会话；设置页计数 = 真跑的 slot。**实测**（`1.0.0-291aab7`）：再点同一 guest `Reused live session`（pid 不变）、STOP 后 `released stubs slot=0 killed=1/1`、池子可循环。见 `../输出/变更/20261127-process-slots-会话复用与UI解绑.md`、`../架构/架构-slot租约与进程术语.md` |
| `AntiDetectionEngine`（805 行 / 40+ 处 hide/spoof） | ❌ **零调用** | 见 `零调用扫描报告.md` |
| `IdentitySpoofingEngine`（`Build.SERIAL` 等） | ❌ **零调用** | README 明示"未应用" |
| `FileAccessInterceptor`（fake content / listFiles） | ❌ **零调用** | v141 另写了 native 实现 |
| `ensureWebViewResources`（WebView 资源注入） | ❌ **零调用，且刻意不调** | 接线过，导致 Via boot loop，已回退 |

## 三、设备/构建环境快照

| 项 | 值 |
| --- | --- |
| 测试设备 | `10AFA8169Z0039G`（vivo V2463A / Android 15 / arm64-v8a / PAGESIZE=4096） |
| 容器版本 | `1.0.0-<7位sha>`（`versionCode = GITHUB_RUN_NUMBER`，递增） |
| 容器 uid | 每次干净安装会变（如 `u0_a333` → `u0_a341`）→ **vivo 的日志管控按 uid 生效，guest 的 `Log.i` 可能被吞** |
| **appops 授权** | ⚠️ **干净安装会清掉** `MANAGE_EXTERNAL_STORAGE` / `WRITE_EXTERNAL_STORAGE` 等授权 → 干净安装前后的**权限类测试结果不可对比**；需要授权的通道（`/sdcard/Download/`）要重新授予，或改用 `/data/local/tmp/`（无需授权） |
| 签名 | 固定 keystore，SHA-256 `60:AD:A6:…:40:B3:2C` |
| WebView | Chrome/126.0.6478.71（`/product/app/WebViewGoogle64/`） |
| Gradle / NDK | Gradle 8.9 / NDK 27.1.12297006 / CMake 3.22.1 |
| **Release 产物下载** | ✅ **`GH_TOKEN_PURPOSE=content`（`token.txt` 第 2 行）+ 代理**；走 `releases/download` 浏览器式 URL。用默认 token（第 1 行）做内容读取会 `ECONNRESET … before secure TLS connection`（2026-12-12 实测，见 `../主题/册-测试与CI.md` C-j） |
| 代理 | `127.0.0.1:12450`（`7897` 已废弃）；`GH_PROXY_MODE=proxy|direct` 切换 |

## 四、维护约定

1. 本目录只放**可核对的事实**（带命令/日志/探针编号），不放推测
2. 状态从 ✅ 变 ❌、或反之，**必须在同一提交里更新本表**
3. 快照要写日期；超过一个大版本（Android 大版本或容器大改）就重扫
