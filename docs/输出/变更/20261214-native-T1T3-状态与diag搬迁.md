# 实际变更：native T1 状态收口 + T2 core 二级目录 + T3 diag 搬迁（2026-12-14）

- 设计：`docs/设计/设计-native目录化与模块化-20261214.md`
- 用户确认（2026-12-14）：两级目录 + seccomp 三级；状态先集中 `state/`；顺序 T0 → T1 → T2。
- 本轮口径（用户 2026-12-14 补充）：**先不管 golden，能编译 + 能出容器即可**；关键路径用已有日志系统补日志以验证产物中功能实际执行；最后阶段再集中真机测试。

## T1 状态收口（容器仓库 `0736e47`）

| 项 | 内容 |
| --- | --- |
| 新增/改写 | `state/native_state.h`（extern 声明 134 + 类型/typedef 定义）、`state/native_state.cpp`（唯一定义 TU）、删 `state.h` |
| 迁移 | 134 个顶层变量（原 `static`/匿名 namespace 内）全部收口；5 个匿名 namespace 类型（`NvTidSlot`/`SegvwSlot`/`DiagRootsStore`/`ScModule`/`ScTidState`）提到头文件 |
| 分区 | core / real_ptrs / install / seccomp / segvw / prop_trace / fs_stats / java_io / diag |
| 等价性 | 定义原文照搬（只去 `static`），初始化值不变；`extern 134 ↔ 定义 134` 校验通过 |
| 行数 | `native-hook.cpp` 8544 → 8342 |
| 守卫 | `native-map --compare`（T0 快照）缺失 0 |

## T2 core/ 二级目录（容器仓库 `79522fa`）

- `core/` → `core/{path,proc,lib,diag}/`（git mv，内容不变）
  - path: path_rules / path_pattern / path_spoof / diag_path
  - proc: proc_spoof / maps_line
  - lib: lib_filter / lib_name / got_patch / observe_filter
  - diag: diag_ring.h / diag_channels.inc
- 同步：`native-hook.cpp` / `state/native_state.h` / core 内部跨目录 include（`../path/path_spoof.h`）/ `CMakeLists.txt` / 测试 include / `.github/workflows/module-test.yml`（`$CORE/<sub>/...`）/ 4 个工具脚本路径 / 8 篇镜像文档移到 `docs/代码镜像/core/hook/cpp/core/<sub>/`
- 静态检查：`check-diag-channels`、`check-hook-tables`、`verify-deleted-suffix --strict` 全过

## T3 diag/ 搬迁（容器仓库 `4309521`）

| 新文件 | 搬入内容 |
| --- | --- |
| `diag/libc_trace.cpp` | diag_caller / wv_read_trace / ns_libc_trace_enabled / ns_trace_libc_call / javacore_* / ns_write_diag_line |
| `diag/observe.cpp` | ns_open_diag_enabled / ns_lib_allow_hit(_locked) / ns_lib_allow_configured / ns_allow_symbol / ns_observe_only |
| `diag/prop_trace.cpp` | pt_now_ms / pt_try_lock / pt_note_name / pt_emit / pt_emit_summary / hooked_system_property_get |
| `diag/fs_stats.cpp` | fs_record / fs_note |
| `diag/hook_stats.cpp` | `diag_format_hook_stats(buf, cap)`（原 `nativeGetHookStats` 的 snprintf 组装；JNI 函数改为调它） |

- `diag/diag_api.h`：模块对外声明（`ns_trace_libc_call` 的默认参数 `actual = nullptr` 移到声明处）
- 新增 `log.h`：LOG 宏原样搬出（`native-hook.cpp` 改 `#include "log.h"`）
- **关键路径一次性日志**（已有日志系统 `LOGI`，均只打一次、非热路径）：
  - `diag/observe.cpp`：`ns_observe_only` 首次命中 → `diag/observe: observe-only hit who=… libs=…`
  - `diag/libc_trace.cpp`：`ns_trace_libc_call` 首次进入 → `diag/libc_trace: active (libcTrace=1)`
  - 其余沿用既有日志（`PropTrace:` / `fs_note` 前 24 条 LOGD / hook stats 经 `DebugTrace` 落盘）
- 行数：`native-hook.cpp` 8342 → 8059；`--compare` 缺失 0

## 回退

每批一个 commit，`git -C _ref/ShitJumpingVM revert <sha>` 即可。

## 待办（下一批）

T4 install/（PLT 安装 + 延迟 patch + runtimeLoad）、T5 hooks/、T6 procspoof/、T7 javaio/、T8 seccomp/、T9 bridge/。
