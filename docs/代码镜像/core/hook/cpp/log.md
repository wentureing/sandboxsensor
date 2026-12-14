# log.h

## 职责

native 日志宏：`LOGI/LOGD/LOGW/LOGE`（LOG_TAG="NextVM-Native"）+ `JNI_ENTRY_ONCE(tag)`（每个 JNI 首次调用打一次 `jni: <tag> called`）。

> 设计/总览见 `docs/设计/设计-native目录化与模块化-20261214.md`；本文件由 T0–T8c 目录化重构从 `native-hook.cpp` 拆出。

## 函数

（无顶层函数；纯声明头）

## 偏差登记

- 无行为偏差：函数体逐字照搬（唯一改动：去 `static` 以便跨 TU 调用；默认参数移到声明处；`diag/observe.cpp` 与 `diag/libc_trace.cpp` 各加一条**一次性** LOGI）。
- 与 AOSP 的既有偏差沿用原实现（见相关原始文档），本轮未新增。

## 约束与坑

宏仅一次 bool 判断，不是热路径日志；JNI 导出函数首行统一调用 `JNI_ENTRY_ONCE("短名")`。
