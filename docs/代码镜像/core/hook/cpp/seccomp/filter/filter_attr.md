# seccomp/filter/filter_attr.cpp

## 职责

seccomp 归因工具：`sc_phdr_cb`（dl_iterate_phdr 模块表）、`sc_find`、`sc_strstr`、`sc_streq`、`sc_app/sc_app_dec/sc_app_hex`（手写格式化，handler 安全）、`sc_write_diag`（raw write diag fd）、`sc_is_trapped_nr` / `sc_is_own_apk_path` / `sc_is_v83_open_path` / `sc_is_v84_lib_path`。

> 设计/总览见 `docs/设计/设计-native目录化与模块化-20261214.md`；本文件由 T0–T8c 目录化重构从 `native-hook.cpp` 拆出。

## 函数

- `int sc_phdr_cb(struct dl_phdr_info* info, size_t, void*)`
- `bool sc_streq(const char* a, const char* b)`
- `void sc_app(char* buf, int& len, int cap, const char* s)`
- `void sc_app_dec(char* buf, int& len, int cap, long v)`
- `void sc_app_hex(char* buf, int& len, int cap, unsigned long long v)`
- `void sc_write_diag(long nr, const ScModule* mod, uintptr_t pc, const char* path, long dirfd)`
- `bool sc_is_trapped_nr(long nr)`
- `bool sc_is_own_apk_path(const char* p)`
- `bool sc_is_v83_open_path(const char* p)`
- `bool sc_is_v84_lib_path(const char* p)`

## 偏差登记

- 无行为偏差：函数体逐字照搬（唯一改动：去 `static` 以便跨 TU 调用；默认参数移到声明处；`diag/observe.cpp` 与 `diag/libc_trace.cpp` 各加一条**一次性** LOGI）。
- 与 AOSP 的既有偏差沿用原实现（见相关原始文档），本轮未新增。

## 约束与坑

`#if defined(__aarch64__)` 包裹；不改行为（只记诊断）。
