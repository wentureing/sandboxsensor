# native-hook.cpp

## 职责

**门面**：33 个 `JNIEXPORT` 导出 + 极少量 glue（include 聚合）；T9 会把它们搬进 `bridge/bridge_*.cpp`。

> 设计/总览见 `docs/设计/设计-native目录化与模块化-20261214.md`；本文件由 T0–T8c 目录化重构从 `native-hook.cpp` 拆出。

## 函数

（无顶层函数）

## 偏差登记

- 无行为偏差：函数体逐字照搬（唯一改动：去 `static` 以便跨 TU 调用；默认参数移到声明处；`diag/observe.cpp` 与 `diag/libc_trace.cpp` 各加一条**一次性** LOGI）。
- 与 AOSP 的既有偏差沿用原实现（见相关原始文档），本轮未新增。

## 约束与坑

改 JNI 必须保住：`extern "C"`、`JNIEXPORT`、函数名（`Java_com_nextvm_core_hook_*`）、签名（Kotlin `external fun`）。
