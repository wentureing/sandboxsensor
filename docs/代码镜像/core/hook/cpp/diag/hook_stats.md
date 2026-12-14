# diag/hook_stats.cpp

## 职责

`diag_format_hook_stats(buf, cap)`：把 `g_native_stats` / `g_path_redirects.size()` / `g_diag_no_xlat` / `g_patch_requests` / `g_patch_passes` 组装成一行 key=value（原 JNI `nativeGetHookStats` 的 snprintf 逐字搬出）。

> 设计/总览见 `docs/设计/设计-native目录化与模块化-20261214.md`；本文件由 T0–T8c 目录化重构从 `native-hook.cpp` 拆出。

## 函数

- `void diag_format_hook_stats(char* buf, size_t cap)`

## 偏差登记

- 无行为偏差：函数体逐字照搬（唯一改动：去 `static` 以便跨 TU 调用；默认参数移到声明处；`diag/observe.cpp` 与 `diag/libc_trace.cpp` 各加一条**一次性** LOGI）。
- 与 AOSP 的既有偏差沿用原实现（见相关原始文档），本轮未新增。

## 约束与坑

JNI 函数体改为 `diag_format_hook_stats(buf, sizeof buf); return env->NewStringUTF(buf);`。
