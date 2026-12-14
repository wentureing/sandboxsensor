# seccomp/arm/sc_watchdog.cpp

## 职责

`sc_refresh_modules`（`extern "C"`，被 install/late_patch 调）+ `sc_watchdog_threads` / `sc_watchdog_main`（watchdog 线程，监控 SigBlk）。

> 设计/总览见 `docs/设计/设计-native目录化与模块化-20261214.md`；本文件由 T0–T8c 目录化重构从 `native-hook.cpp` 拆出。

## 函数

- `void sc_refresh_modules()`
- `void sc_watchdog_threads()`
- `void* sc_watchdog_main(void*)`

## 偏差登记

- 无行为偏差：函数体逐字照搬（唯一改动：去 `static` 以便跨 TU 调用；默认参数移到声明处；`diag/observe.cpp` 与 `diag/libc_trace.cpp` 各加一条**一次性** LOGI）。
- 与 AOSP 的既有偏差沿用原实现（见相关原始文档），本轮未新增。

## 约束与坑

`sc_refresh_modules` 不带 `#if` 包裹；watchdog 两函数在 `#if defined(__aarch64__)` 内。
