# seccomp/arm/sc_arm.cpp

## 职责

`sc_arm(const char* log_path)`：**arm 入口**（在全局作用域，非匿名 namespace，供 JNI `nativeArmSeccompDiag` 调）。

> 设计/总览见 `docs/设计/设计-native目录化与模块化-20261214.md`；本文件由 T0–T8c 目录化重构从 `native-hook.cpp` 拆出。

## 函数

- `int sc_arm(const char* log_path)`

## 偏差登记

- 无行为偏差：函数体逐字照搬（唯一改动：去 `static` 以便跨 TU 调用；默认参数移到声明处；`diag/observe.cpp` 与 `diag/libc_trace.cpp` 各加一条**一次性** LOGI）。
- 与 AOSP 的既有偏差沿用原实现（见相关原始文档），本轮未新增。

## 约束与坑

内部按 `#if !defined(__aarch64__)` 返回 -1；否则锁 `g_sc_arm_mutex` → 刷新模块 → 选 USER_NOTIF / TRAP → 装 filter → `g_sc_armed=1`。
