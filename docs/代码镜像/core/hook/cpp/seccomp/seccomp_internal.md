# seccomp/seccomp_internal.h

## 职责

seccomp **内部**跨文件声明 + `SC_NOTIF_*` ioctl 宏 + `namespace mapsline = nextvm::mapsline;` + `struct SegvwKAct;` 前置。

> 设计/总览见 `docs/设计/设计-native目录化与模块化-20261214.md`；本文件由 T0–T8c 目录化重构从 `native-hook.cpp` 拆出。

## 函数

（无顶层函数；纯声明头）

## 偏差登记

- 无行为偏差：函数体逐字照搬（唯一改动：去 `static` 以便跨 TU 调用；默认参数移到声明处；`diag/observe.cpp` 与 `diag/libc_trace.cpp` 各加一条**一次性** LOGI）。
- 与 AOSP 的既有偏差沿用原实现（见相关原始文档），本轮未新增。

## 约束与坑

`sc_install_filter_ex*` 的默认参数（`with_signals=true, tsync=true`）在这里；定义处不要再写默认值。
