# state/native_state.cpp

## 职责

全局状态**唯一定义 TU**（定义原文照搬自 native-hook.cpp，初始化值不变）。

> 设计/总览见 `docs/设计/设计-native目录化与模块化-20261214.md`；本文件由 T0–T8c 目录化重构从 `native-hook.cpp` 拆出。

## 函数

（无顶层函数）

## 偏差登记

- 无行为偏差：函数体逐字照搬（唯一改动：去 `static` 以便跨 TU 调用；默认参数移到声明处；`diag/observe.cpp` 与 `diag/libc_trace.cpp` 各加一条**一次性** LOGI）。
- 与 AOSP 的既有偏差沿用原实现（见相关原始文档），本轮未新增。

## 约束与坑

新增全局状态一律加在 `native_state.h` 声明 + 这里定义 + 按域分区；不要在其他 .cpp 里再定义 `g_*`。
