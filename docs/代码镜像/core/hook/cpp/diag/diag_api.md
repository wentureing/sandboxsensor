# diag/diag_api.h

## 职责

diag 对外声明：`ns_open_diag_enabled` / `ns_lib_allow_*` / `ns_allow_symbol` / `ns_observe_only`；`diag_caller` / `wv_read_trace` / `ns_trace_libc_call` / `ns_write_diag_line` / `javacore_*_syms`；`hooked_system_property_get`；`fs_record` / `fs_note`；`diag_format_hook_stats`。

> 设计/总览见 `docs/设计/设计-native目录化与模块化-20261214.md`；本文件由 T0–T8c 目录化重构从 `native-hook.cpp` 拆出。

## 函数

（无顶层函数；纯声明头）

## 偏差登记

- 无行为偏差：函数体逐字照搬（唯一改动：去 `static` 以便跨 TU 调用；默认参数移到声明处；`diag/observe.cpp` 与 `diag/libc_trace.cpp` 各加一条**一次性** LOGI）。
- 与 AOSP 的既有偏差沿用原实现（见相关原始文档），本轮未新增。

## 约束与坑

`ns_trace_libc_call` 的 `actual = nullptr` 默认参数在声明处。
