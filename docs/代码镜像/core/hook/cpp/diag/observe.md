# diag/observe.cpp

## 职责

白名单与 observe-only：`ns_open_diag_enabled`（`debug.nextvm.openDiag=1`，静态缓存）+ `ns_lib_allow_hit_locked/ns_lib_allow_hit`（包级+库级 `nextvm::libfilter::list_matches`）+ `ns_lib_allow_configured` + `ns_allow_symbol` + `ns_observe_only`（atomic 快路径 `g_observe_armed` → diag_caller → `caller_is_observe_lib`）。

> 设计/总览见 `docs/设计/设计-native目录化与模块化-20261214.md`；本文件由 T0–T8c 目录化重构从 `native-hook.cpp` 拆出。

## 函数

- `bool ns_open_diag_enabled()`
- `bool ns_lib_allow_hit_locked(const char* lib_name)`
- `bool ns_lib_allow_hit(const char* lib_name)`
- `bool ns_lib_allow_configured()`
- `bool ns_allow_symbol(const char* sym_name)`
- `bool ns_observe_only(void* caller_ret)`

## 偏差登记

- 无行为偏差：函数体逐字照搬（唯一改动：去 `static` 以便跨 TU 调用；默认参数移到声明处；`diag/observe.cpp` 与 `diag/libc_trace.cpp` 各加一条**一次性** LOGI）。
- 与 AOSP 的既有偏差沿用原实现（见相关原始文档），本轮未新增。

## 约束与坑

**新增一次性日志**：首次命中打 `LOGI("diag/observe: observe-only hit who=... libs=...")`；`g_allow_mutex` 必须持有后再调 `_locked` 版本。

> **2026-12-15 新增运行时开关**：\debug.nextvm.libTranslate=1\ → \
s_observe_only\ 返回 false（白名单库走正常 translate 路径，不再只观测）；按进程缓存，改属性后需重启 guest 进程（STOP+LAUNCH）生效。

