# seccomp/arm/sc_supervisor.cpp

## 职责

`sc_slogf`（raw write 日志）+ `sc_tid_is_own_thread` + `sc_supervisor_thread`（USER_NOTIF 监听循环）。

> 设计/总览见 `docs/设计/设计-native目录化与模块化-20261214.md`；本文件由 T0–T8c 目录化重构从 `native-hook.cpp` 拆出。

## 函数

- `void sc_slogf(const char* fmt, ...)`
- `bool sc_tid_is_own_thread(long tid)`
- `void* sc_supervisor_thread(void*)`

## 偏差登记

- 无行为偏差：函数体逐字照搬（唯一改动：去 `static` 以便跨 TU 调用；默认参数移到声明处；`diag/observe.cpp` 与 `diag/libc_trace.cpp` 各加一条**一次性** LOGI）。
- 与 AOSP 的既有偏差沿用原实现（见相关原始文档），本轮未新增。

## 约束与坑

`#if defined(__aarch64__)`。
