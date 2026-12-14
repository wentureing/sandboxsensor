# bridge/jni_selfcheck.cpp

## 职责

JNI 导出符号自检：`nativeInit` 里一次性 `dlopen("libnextvm-native.so", RTLD_NOLOAD|RTLD_NOW)` → 逐个 `dlsym` 33 个导出名；`LOGI("jni-selfcheck: %d/%d ...")`，缺哪个 `LOGE("MISSING export %s")`。

> 设计/总览见 `docs/设计/设计-native目录化与模块化-20261214.md`；本文件由 T0–T8c 目录化重构从 `native-hook.cpp` 拆出。

## 函数

- `void jni_selfcheck()`

## 偏差登记

- 无行为偏差：函数体逐字照搬（唯一改动：去 `static` 以便跨 TU 调用；默认参数移到声明处；`diag/observe.cpp` 与 `diag/libc_trace.cpp` 各加一条**一次性** LOGI）。
- 与 AOSP 的既有偏差沿用原实现（见相关原始文档），本轮未新增。

## 约束与坑

**不调 `dlclose`**（RTLD_NOLOAD 不增引用计数，dlclose 可能把本库卸掉）。
