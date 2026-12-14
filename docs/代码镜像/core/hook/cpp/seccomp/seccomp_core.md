# seccomp/seccomp_core.cpp

## 职责

seccomp 的**宏定义**（AUDIT_ARCH_AARCH64 / SECCOMP_FILTER_FLAG_TSYNC / SECCOMP_SET_MODE_FILTER / SYS_SECCOMP）+ `nv_seccomp_svc` 汇编 trampoline（`__.asm__`，x8=nr; x0..x3=args; svc #0）+ 两个 `extern "C"` 声明。

> 设计/总览见 `docs/设计/设计-native目录化与模块化-20261214.md`；本文件由 T0–T8c 目录化重构从 `native-hook.cpp` 拆出。

## 函数

（无顶层函数）

## 偏差登记

- 无行为偏差：函数体逐字照搬（唯一改动：去 `static` 以便跨 TU 调用；默认参数移到声明处；`diag/observe.cpp` 与 `diag/libc_trace.cpp` 各加一条**一次性** LOGI）。
- 与 AOSP 的既有偏差沿用原实现（见相关原始文档），本轮未新增。

## 约束与坑

全部在 `#if defined(__aarch64__)` 内；其它 seccomp 代码已拆到 `filter/ handler/ arm/ segvw/ notify/`。
