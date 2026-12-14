# seccomp/handler/sc_v91.cpp

## 职责

v91 快照实验：`sc_v91_record_fd` / `sc_v91_lookup_fd` / `sc_v91_contains` / `sc_v91_lib_tag` / `sc_v91_snapshot`（用 `mapsline`）。

> 设计/总览见 `docs/设计/设计-native目录化与模块化-20261214.md`；本文件由 T0–T8c 目录化重构从 `native-hook.cpp` 拆出。

## 函数

- `void sc_v91_record_fd(long fd, int lib)`
- `int sc_v91_lookup_fd(long fd)`
- `bool sc_v91_contains(const char* p, const char* needle)`
- `int sc_v91_lib_tag(const char* p)`
- `void sc_v91_snapshot(const char* lib)`

## 偏差登记

- 无行为偏差：函数体逐字照搬（唯一改动：去 `static` 以便跨 TU 调用；默认参数移到声明处；`diag/observe.cpp` 与 `diag/libc_trace.cpp` 各加一条**一次性** LOGI）。
- 与 AOSP 的既有偏差沿用原实现（见相关原始文档），本轮未新增。

## 约束与坑

`mapsline` 别名来自 seccomp_internal.h。
