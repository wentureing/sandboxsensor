# 册：native hook 与 GOT/PLT（2026-11-27）

> ⚠️ **本文 2026-11-27 复核，此后容器经历 P1–P4 大规模重构**（`InstanceRuntimeRegistry` 成为唯一真相、
> `SlotLeaseRegistry` 删除、6 个职责类拆出）。引用本文结论前，先对照 `册-进程与slot.md` §零（当前实现结构）。

- **时效**：2026-11-27 复核。触发复核：① hook 机制变更（换 inline hook）② `NS_*` 开关语义变更 ③ Android 大版本 ④ 容器新增 JNI
- **可信度**：A=实测（探针/日志）；B=代码级；C=推测。本文逐条标注
- **替代**：本文集中 `架构/架构-native*`（6 篇）、`架构/架构-hook*`（5 篇）、`设计/设计-native重构*`、`设计/设计-hook*`、
  `输出/记录/记录-native-hook作用域与污染.md`、`输出/调研/调研-NativeHookBridge可测试性评估.md` 等的**结论**；原文保留为证据
- 一句话：**GOT/PLT patch 只覆盖"app .so 经 PLT 的静态调用"**；`dlsym`/raw syscall/JIT 不可覆盖；运行期加载靠延迟 patch 兜底

---

## 一、现行结论

| # | 结论 | 等级 | 证据 |
| --- | --- | --- | --- |
| **N-a** | 机制 = 改写 `.rela.plt` 的 GOT 槽（`patch_got_entry`：mprotect→写槽），**不改指令** | A | 代码 + `applied/slots` |
| **N-b** | hook 表 **27 条符号**：14 条走路径翻译（open/openat/access/stat/lstat/readlink/fopen/opendir/mkdir(at)/unlink(at)/rename + 64 变体）、13 条不走（属性/dlopen/ptrace/syscall/fork/mmap/mprotect/connect/getaddrinfo） | A | `g_hook_entries` |
| **N-c** | 库过滤四级：容器自身 → 图形栈 → app/沙箱库 → 其余系统库（`NS_HOOK_SYSTEM_LIBS=0` 默认不 patch） | A | `core/lib_filter` + 20 向量 |
| **N-d** | 图形栈六条关键词（libGLES/libEGL/eglSubDriver/libvulkan/vulkan.adreno/libllvm-glnext）**永不 patch** | A | 历史两次崩溃后固化 |
| **N-e** | **`dlsym(RTLD_DEFAULT,"open")` 拿到真实地址后调用 = 绕过 hook**（原理边界） | A | `H1.dlsym_bypass`：`not-translated errno=2` |
| **N-f** | **raw `syscall` 也绕过**（`hooked_syscall` 只记日志） | A | `N09.syscall_openat` |
| **N-g** | 运行期 `System.loadLibrary` 的库，靠绑定后 +5s/+20s 触发延迟 patch 兜底；`applied=1 slots=12`（probe） | A | `现状-native-关键过程基线.md` |
| **N-h** | `patched` ≠ 真正 patch 的库数（它是"过 callback 的库数"）；`applied/slots` 才是 | A | `skipped_graphics 7 + skipped_syslib 404 = 411 = patched` |
| **N-i** | `libs/patched/skipped_*` 是**累计值**，每次延迟 patch pass 累加（`skipped_self = 1+passes`、`skipped_system = 3+3×passes`） | A | 三拍实测 |
| **N-j** | `/proc` 伪造（cmdline/comm/status/maps）**独立于路径翻译**，靠 memfd + `prctl` | A | `ProcSpoofing` + `spoof/maps_*` |
| **N-k** | Java 层 `RegisterNatives`（`Linux` 8 + `UnixFileSystem` 8）**默认关**（`javaIo=0`） | A | 日志 `SKIPPED by debug.nextvm.javaIo=0` |

---

## 一之二、G3 库级白名单（2026-11-28 落地，管理器下发）

| 事项 | 结论 |
| --- | --- |
| **配置通路** | 由 `NativeHookBridge.setupLibAllow(pkg, libs, syms)` 在 **bind 前**下发（JNI `nativeSetLibAllow`），**不读系统属性** —— guest 不该读容器配置 |
| **决策** | `pkgAllow` 命中且 `libAllow` 命中 ⇒ 即使被判为系统库也 patch，但只 patch `symAllow` 的符号（默认 `open/openat/stat/access/readlink`） |
| **匹配语义** | 库名用 `list_matches`（短库名出现在长路径里）；符号用 `list_exact`（`open` ⊄ `openat`）—— 两者都在 `core/lib_filter`，**host 可测** |
| **时序** | 系统库在 Zygote 阶段已映射，配置在 bind 时才下发 ⇒ `g_skipped_libs` 记录被跳过的库，`repatch_loaded_libs()` 在下发后重评 |
| **默认值** | `LibAllowDefaults`：`PKG_ALLOW={mark.via}`、`LIB_ALLOW={libjavacore}`、`SYM_ALLOW={5 个}`；空集合 = 不启用 = 零行为变化 |
| **验证** | `H2.lib_allow_applied`（探针）：期望读 `<instance>/files/lib-allow.json`，实际读容器 `hook stats`；`applied==0` 且期望非空 ⇒ fail |

**为什么只对 `libjavacore`**：诊断模式（`applied=50`）实测 24 条读记录中 22 条来自 `libjavacore.so`（`who=`），
且它在 guest 进程内（多进程模型）⇒ 只 patch 它的 5 个符号即可，远小于全量的 50 库。

## 二、已证伪 / 不要再试

| 路线 | 为什么 |
| --- | --- |
| 打开 `NS_HOOK_SYSTEM_LIBS=1` 覆盖更多 | 历史上导致 RenderThread SIGABRT / WebView popup 闪退；文档明确"不可谈判" |
| 靠 Java 层 hook 覆盖系统库代访问 | `File` 走 libjavacore（系统库，不 patch）；NIO 0/38 未实现 |
| 认为 `patched` 就是"打上的库数" | 见 N-h，语义偏松 |
| 把 GOT patch 当成"能拦所有文件访问" | `dlsym`/raw syscall/JIT 三条绕过（N-e/N-f） |
| **`applied=0` ⇒ hook 坏了** | 2026-11-29 核验：via 是纯 Java（`so count=0`），没有可 patch 的库，`0` 天然成立 |
| **`libcTrace` 无记录 ⇒ hook 没生效** | trace 有过滤条件；且 `dlopen` 前后有时序窗口。见 `../输出/调研/调查-patch时机与动态加载覆盖.md` |
| **`Path redirect:` 日志 ⇒ native 有规则** | 那条日志来自 `dumpPathRedirections`，只打 Kotlin 侧快照；native 侧看 `hook stats` 的 `rules=` |
| **`clear_cache` 是必须补的缺陷** | GOT 是数据、经 `blr` 间接跳转 ⇒ 不需 icache 清理（手册明文 "no cache flush"）。真正缺的是**内存屏障** |
| **引入 shadowhook / bhook 解决加载监视** | 前者违背"不做 inline hook"，且只借"加载通知"需引入 prebuilt `.so`；后者能力 ≈ 现有。见 `../设计/设计-引入shadowhook的路线差异与代价.md` |
| **全量 patch `libart.so`** | 它的 PLT 还含 `open/stat/access/opendir/rename/unlink/mkdir`（设备实测）⇒ 会改变 ART 自身文件访问 |

---

## 二之二、2026-11-29 新增现行结论

| # | 结论 | 证据 |
| --- | --- | --- |
| 1 | **`hook-syms.log`**：每个库实际打上的 GOT 符号清单（只对 app/沙箱库写） | `libprobe.so` → `applied=12 syms=[open,stat,access,fopen,mkdirat,openat,syscall,mkdir,rename,unlink,__system_property_get,dl_iterate_phdr]` |
| 2 | **`hook stats` 新增 `rules=`（native 侧规则数）与 `diag_no_xlat=`** | 实测 `rules=22`；`applied=81` 时 `diag_no_xlat=250` |
| 3 | **`libcTrace` 每行含 `translated=` / `actual=` / `rules=`** | `04df55c`；过滤放宽到 `/data/data/`、`/data/user/`、`libprobe` |
| 4 | **两个真实缺口：`.rela.dyn`（`DT_RELA`）未遍历；GOT 写后无内存屏障** | 实测 `dmb`/`__sync_synchronize` 全 0 命中；手册 §3.6.2 明确 `GLOB_DAT` 在 `DT_RELA` |
| 5 | **两个缺口继承自上游 `7cdcf01`**（上游 `clear_cache` 与 `hooked_dlopen` 均零命中） | `../输出/调研/调查-与xHook的关系及上游继承缺陷.md` |
| 6 | **patch 时机三段式**：`attachBaseContext` 首扫 → `dlopen` 返回后补 → `GuestDiagnosticsRegistration` 的 5s/20s 定时补偿 | 4.3s 窗口实测 |
| 7 | **`System.loadLibrary` 的加载在 `libart.so` 内部**，而 `libart` 从不被 patch ⇒ 现有 `hooked_android_dlopen_ext` 看不到 | `libart.so` 的 PLT 实测含 `android_dlopen_ext` |
| 8 | **加载监视的低成本方案**：允许 `libart.so` 只 patch `android_dlopen_ext`、`libdl.so` 只 patch `__loader_android_dlopen_ext`（各 1 符号） | `../设计/设计-嵌合方案v2-联网核实后完善.md` |
| 9 | **该方案的上限**：patch 发生在 `dlopen` 返回前但**晚于该库的 `.init_array`** | 手册 §4.4；实测 `libprobe.so` 有 3 个构造函数、`libart.so` 331 个 |
| 10 | **PLT hook 的物理上限**：只能拦"经过被 patch 库的 PLT"的调用；`dlsym`/raw syscall/`libart` 内部直调都拦不到 | `../输出/调研/调查-加载即hook的权威实现核对.md` |

---

## 三、待确认 / 可能错

| # | 事项 | 现状 |
| --- | --- | --- |
| 1 | "含包名/不含包名"这类**字符串判定**在别的 ROM 是否一致 | 只在本机（vivo Android 15）验证 |
| 2 | **`Runtime.nativeLoad` hook 为何从未装成功** | **2026-11-29 部分解答**：现有 hook 挂在 `libart`/`libdl` 之外的 app 库上，而 `nativeLoad` 在 `libart` 内部直调 ⇒ 天然看不到。修法见册 §二之二 第 8 条 |
| 3 | `libs=415` 是"回调次数"还是"唯一库数" | 观测上是累计回调（`415→843→1271`），未在代码里确认计数点语义 |
| 4 | seccomp 作为"一层全骗"的可行性 | 已实现 SIGSYS + USER_NOTIF，但**性能/可检测性未评估**（只作诊断） |
| 5 | `libprobe.so` 的 3 个 `.init_array` 构造函数里是否有 I/O | 待用 `libcTrace` 实测（看是否有 open 早于 `patch syms:`） |

---

## 四、重构与观测现状

| 项 | 状态 |
| --- | --- |
| `core/path_spoof.{h,cpp}`（N1a） | ✅ 已落地（27 轮向量 + 不变量） |
| `core/lib_filter.{h,cpp}`（N2-A/B） | ✅ 已落地（20 向量 + 3 个新计数） |
| `core/proc_spoof` / `seccomp_attr` | ⏳ 未开始（N1b/N3 已降优先级） |
| 契约工具 | ✅ `check-jni-contract`（Kotlin 25 ↔ C++ 30，5 个旧符号待删） |
| 基线 | ✅ `现状-native-关键过程基线.md`（含增量判据） |

---

## 五、原始文档索引（结论以本文为准）

| 文档 | 用途 |
| --- | --- |
| `架构/架构-hook实现现状-代码为准.md` | **代码级事实**（27 符号/16 RegisterNatives/缺口清单）— 改 hook 前必读 |
| `架构/架构-native模块关系与技术路线.md` | 六层路线与插桩设计 |
| `架构/架构-多层hook该拦几层与幂等前提.md` | 该 hook 哪一层的三条判据 |
| `架构/架构-native-hook覆盖不到Java层.md` | 为什么 Java 层必须另走 RegisterNatives |
| `架构/架构-主原生guest全hook.md` | 架构主张（**建议未执行**，"21 符号砍到 14"没做） |
| `架构/架构-hook关键路径.md` / `架构-hook路径覆盖矩阵与缺口.md` | 12 种 hook 的注入点（后者的 §一 已被代码推翻） |
| `设计/设计-native重构与临时适配器.md` | 适配器三形式、性能评估、选型 |
| `现状/现状-native全景与计划台账.md` | 全景 + 计划台账（R2 状态） |
| `现状/现状-native-关键过程基线.md` | **判据表**（每批对照） |
| `输出/记录/记录-native-hook作用域与污染.md` | 污染面实测（RenderThread SIGABRT 等） |
| **`设计/设计-嵌合方案v2-联网核实后完善.md`** | **2026-11-29 现行加载监视方案**（唯一执行依据） |
| `设计/设计-嵌合方案-加载监视与GOT hook.md` | v1，**已被 v2 取代**，仅作演进记录 |
| `设计/设计-引入shadowhook的路线差异与代价.md` | 为什么**不引入** inline hook（否决依据） |
| `输出/调研/评估-待补缺陷的官方性与性能影响.md` | 四个候选缺陷的真伪/官方性/性能判定 |
| `输出/调研/调查-与xHook的关系及上游继承缺陷.md` | 血缘：两缺口继承自上游 `7cdcf01` |
| `输出/调研/调查-patch时机与动态加载覆盖.md` | 三段式时机 + 三层根因 |
| `输出/调研/调查-加载即hook的权威实现核对.md` | shadowhook 真实机制 + PLT hook 物理上限 |
| `输出/调研/调研-init_array技术形态与对patch时机的影响.md` | 方案上限的量化说明 |
| `输出/调研/结论-探针N03-N09是测试早于延迟patch.md` | 4.3s 窗口实测与归因方法 |
| `输出/调研/研判-三个修复方向与xHook对照.md` | 三方向研判（⚠️ 其中 `clear_cache` 判断已被修正） |
