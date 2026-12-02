# 架构：patch 控制流、时机与条件 + 改机能力讨论（2026-12-02）

- 回答：**patch 到底什么时候发生、以什么条件发生、哪些时机会漏**；以及"改机"（设备指纹伪装）现在覆盖到哪。
- 事实依据：`native-hook.cpp`（`1.0.0-c1f1578`/`052fffb` 基线）、`core/lib_filter.cpp`、`core/proc_spoof.*`、`AntiDetectionEngine.kt`
- 相关：`计划-patch完成信号与库级同步.md`（修时机漏的方案）、`变更-20261201-patch-pass-debounce.md`

## 一、控制流（时序）

```
System.loadLibrary("nextvm-native")
  └─ 无 JNI_OnLoad（设计如此：LoadLibrary 只加载，不初始化）
Kotlin: nativeInit()
  └─ install_plt_hooks()
       ├─ dlsym(RTLD_DEFAULT, ×28)         ← 28 个原始函数指针，缺一个即 return false
       └─ [持 g_patch_mutex] dl_iterate_phdr(install_hooks_callback)   ← ①首次全量 patch
  ├─ g_initialized = true
  └─ start_patch_thread_once()             ← ②异步 patch 线程启动
       patch_thread_main: wait(dirty) → 安静窗口 → patch_newly_loaded_libraries()
                         → dl_iterate_phdr(install_hooks_callback)      ← ③每次 pass 全量遍历

之后（guest 运行期）：
  hooked_dlopen / hooked_android_dlopen_ext / hooked_loader_android_dlopen_ext
       └─ real_dlopen 返回 → should_request_pass_for(filename) → request_patch_pass()  ← ④只置 dirty
  nativeSetLibAllow(...)   → repatch_loaded_libs()   ← ⑤只补 g_skipped_libs 里的库
  nativePatchNewlyLoaded() → request_patch_pass()    ← ⑥Kotlin 手动补一趟
```

## 二、patch 条件（一层套一层，任一关不过就不 patch）

| 层 | 判据 | 位置 | 结论 |
| --- | --- | --- | --- |
| **L1 库级** | `classify_lib(name)` 四级：容器自身 → 图形栈 → app/沙箱库 → 其余系统库 | `lib_filter.cpp:74` | 前两类恒 **skip**；app 库恒 **patch**；系统库看 `NS_HOOK_SYSTEM_LIBS`（默认 0 = skip） |
| **L2 例外** | `should_process_lib(...)`：图形栈/容器自身即使命中监视也不碰；**加载监视库**（`libart.android_dlopen_ext`、`libdl.__loader_android_dlopen_ext`）放行；`openDiag` / `libAllow` 时系统库也 patch | `lib_filter.cpp:39` | 这是"库级 skip 但必须继续"的唯一通道 |
| **L3 硬编码** | `is_hardcoded_skip_lib(name, monitor)`：`libart.so` 例外（非监视时跳过） | `lib_filter.cpp:50` | 历史上 patch libart 全量出过事 |
| **L4 符号级** | `only_symbol` 单符号 pass（CM `libDexHelper.so`）；`ns_open_diag_enabled`/`ns_lib_allow_hit` 时只 patch `ns_allow_symbol` 允许的 | `patch_library_got` | 受限模式 |
| **L5 重定位级** | `should_patch_reloc(table, type, is_aarch64)`：`.rela.plt` 全接受；`.rela.dyn` **只接受 GLOB_DAT(1025)** | `lib_filter.cpp:56` | 其它类型改了会 SIGSEGV（实测） |
| **L6 指针级** | `parse_dynamic` 的 `fix_dyn_ptr` + `ptr_in_window`（256MB） | `core/got_patch.cpp` | 未重定位/越界 → 丢弃该指针，`unrelocated++` |

## 三、时机的三个窗口（**这是当前"漏 patch"的全部来源**）

| 窗口 | 描述 | 现状 | 影响 |
| --- | --- | --- | --- |
| **W1 首次全量 patch 之前** | `nativeInit` 前已加载的库不会被 patch | `nativeInit` 在 guest `Application.onCreate` 之前调用（`GuestDiagnosticsRegistration`），实际很小 | 基本无 |
| **W2 两趟 pass 之间** | guest 在 W2 内 `dlopen` 的库，其 GOT 还是原始值 | **主要问题**。pass 由 `dlopen` 触发，但异步执行 + 安静窗口（最多 300ms）+ 单趟遍历 1.9 万库（数十~数百 ms） | 该库的 `open/stat` 等未翻译 → `ENOENT`（N07/N09 现象） |
| **W3 同库 patch 完成前** | 库已加载、GOT 未改写，期间的调用走真实 libc | W2 的子集 | 同上 |

**根因**：patch 是"**异步 + 全量**"模型 —— 请求与执行解耦，执行要遍历全部库。
**已尝试且失败的缓解**：固定去抖（44→22）、安静窗口（→21）、条件请求（→19）。原因：`dlopen` 的 `filename` 多为相对名，`classify_lib` 判不出系统库，条件请求拿不到信息。
**真正的解**（见 `计划-patch完成信号与库级同步.md`）：**W2 内同步 patch 单库**（`dlopen` 返回前只 patch 这一个库），异步线程降级为补漏。

## 四、"改机"（设备指纹伪装）现状

| 维度 | 覆盖 | 位置 | 备注 |
| --- | --- | --- | --- |
| `/proc/self/cmdline` | ✅ 包名 | `proc_spoof::kCmdline` | memfd 伪造 |
| `/proc/self/maps` | ✅ 逐行改写（合成路径） | `proc_spoof::transform_maps_text` | `maps_lines` 有真实计数 |
| `/proc/self/comm` | ✅ 包名截断 15 字符 | `kComm` | |
| `/proc/self/status` | ✅ 只改 `Name:` 行（Uid/TracerPid 保真） | `kStatus` | 有意保真，避免与 `getuid()` 冲突 |
| `/proc/<pid>/stat` | ✅ 只改 `(comm)` | `kStat` | |
| 进程名（`argv[0]`） | ✅ `setArgV0` 伪装成 guest 包名 | `nativeSetProcessName` | 顺序契约：`cacheProcessSlotFromCurrentName` 必须更早 |
| 系统属性读取 | ✅ `__system_property_get` 拦截 + `g_property_spoofs` 表 | `hooked_system_property_get` | 只覆盖**表里登记的键** |
| root 痕迹 | ✅ `hidePath`（su/magisk 路径） | `AntiDetectionEngine.hookRootChecks` | 路径级隐藏 |
| 包可见性 | ✅ PackageManager 结果过滤（root 包） | `AntiDetectionEngine` | |
| **JDK `Build.*`** | ⚠️ 部分（`AntiDetectionEngine` 改 Build 属性），但 **Java 层读取路径未必全覆盖** | — | 需实测哪些字段仍露真值 |
| **IMEI / AndroidID / Serial / MAC** | ❌ **未覆盖** | — | 属 Telephony/WiFi/Settings.Secure 域 |
| **传感器 / CPU / 电池** | ❌ 未覆盖 | — | 指纹维度 |
| **`/proc/version`、`/proc/cpuinfo`、`/sys/**`** | ❌ 未覆盖 | — | 内核/硬件指纹 |
| **SELinux context** | ⚠️ 只读观测（探针 J24 有记录），未伪装 | — | |

**结论**：当前"改机"能力集中在**路径与进程身份**（`/proc` 五叶子 + 进程名 + root 路径 + 属性表），
**不含硬件/设备 ID 类指纹**。对"只想隐藏容器痕迹"的场景够用；对"过反作弊/风控"的场景不够。

## 五、P0（对外启动拦不住）是否严重危害开发

| 评估项 | 结论 |
| --- | --- |
| 是否阻断编译/测试主链路 | ❌ 不阻断（容器编译、探针跑、H8/105 项都能进行） |
| 是否会污染宿主 | ✅ **会**：guest 对"PM 有记录但无实例"的包发 intent → 拉到宿主真实 app（已实测 `mark.via u0_a347`） |
| 触发条件 | 目标包被 UNINSTALL 但 PM 记录/实例目录残留（本轮已见**两个 via 实例目录**） |
| 真实 app 是否会踩 | 会（探测性跳转、"打开其他 app"按钮），但频率低于测试场景 |
| 修复成本 | 中（`VirtualActivityManager` resolve + UNINSTALL 清理）；半天量级 |

**判定**：**不严重危害开发主链路，但必须修**（它污染宿主，且违背"容器不落地"的设计底线）。
建议 **P0 单独排一个批次（不阻塞重构）**，重构并行推进。

## 六、建议的下一步顺序

| 优先 | 事项 | 理由 |
| --- | --- | --- |
| **P0（独立、不阻塞）** | 容器：`startActivity` 对无活跃实例的 guest 包必须失败/先起实例；UNINSTALL 清 PM 记录 + 实例目录 | 污染宿主，设计底线 |
| **R 重构主线** | R1 启动链收尾（VAM 1633→≤900）/ R2 剩余（`native-hook.cpp` 只留 JNI + 入口 + 执行层） | 已铺好路，收益最大 |
| 时机修复（可缓） | `计划-patch完成信号与库级同步.md` 的批 1→2 | 只影响探针 `N07/N09` 覆盖度，不影响真实 app 可用性 |
| 改机扩展（可缓） | 设备 ID / 传感器 / `/sys` 指纹 | 当前需求边界未明确，先不扩 |
