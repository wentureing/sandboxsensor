# install/runtime_load.cpp

## 职责

`Runtime.nativeLoad` hook：`hooked_nativeLoad`（null caller 兜底：classLoader → java.lang.Object，否则 Runtime）+ `installNativeLoadHook`（RegisterNatives）+ `NativeLoadFn` typedef。

> 设计/总览见 `docs/设计/设计-native目录化与模块化-20261214.md`；本文件由 T0–T8c 目录化重构从 `native-hook.cpp` 拆出。

## 函数

- `jstring hooked_nativeLoad(JNIEnv* env, jclass runtimeClass, jstring filename, jobject classLoader, jclass caller)`
- `bool installNativeLoadHook(JNIEnv* env)`

## 偏差登记

- 无行为偏差：函数体逐字照搬（唯一改动：去 `static` 以便跨 TU 调用；默认参数移到声明处；`diag/observe.cpp` 与 `diag/libc_trace.cpp` 各加一条**一次性** LOGI）。
- 与 AOSP 的既有偏差沿用原实现（见相关原始文档），本轮未新增。

## 约束与坑

`g_orig_nativeLoad_fn` 在 `state/`；hook 成功后会 `patch_just_loaded(cname)`。
