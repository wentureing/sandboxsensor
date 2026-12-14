# seccomp/filter/filter_install.cpp

## 职责

BPF 安装：`sc_install_prog`（seccomp syscall 装 filter）+ `sc_install_filter_ex` / `_v89` / `_v91` / `_v92`（四版 BPF 程序，参数 `(notif, with_signals, tsync)`）。

> 设计/总览见 `docs/设计/设计-native目录化与模块化-20261214.md`；本文件由 T0–T8c 目录化重构从 `native-hook.cpp` 拆出。

## 函数

- `long sc_install_prog(const struct sock_filter* f, size_t n, bool notif, bool tsync, const char* ver)`
- `long sc_install_filter_ex(bool notif, bool with_signals, bool tsync)`
- `long sc_install_filter_ex_v89(bool notif, bool with_signals, bool tsync)`
- `long sc_install_filter_ex_v91(bool notif, bool with_signals, bool tsync)`
- `long sc_install_filter_ex_v92(bool notif, bool with_signals, bool tsync)`

## 偏差登记

- 无行为偏差：函数体逐字照搬（唯一改动：去 `static` 以便跨 TU 调用；默认参数移到声明处；`diag/observe.cpp` 与 `diag/libc_trace.cpp` 各加一条**一次性** LOGI）。
- 与 AOSP 的既有偏差沿用原实现（见相关原始文档），本轮未新增。

## 约束与坑

四版各自有 `#if !defined(__aarch64__)` 的 `return -1` 分支；`sc_install_filter_ex` 参数带默认值（见 seccomp_internal.h）。
