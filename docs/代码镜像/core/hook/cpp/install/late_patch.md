# install/late_patch.cpp

## 职责

延迟 patch：`request_patch_pass`（去抖 kPatchQuietMs/MaxWaitMs + dirty 标志）+ `patch_thread_main` / `start_patch_thread_once` + `patch_just_loaded`（F1+F2 单库同步）+ `patch_newly_loaded_libraries` + `repatch_loaded_libs` + `should_request_pass_for` / `is_graphics_load`。

> 设计/总览见 `docs/设计/设计-native目录化与模块化-20261214.md`；本文件由 T0–T8c 目录化重构从 `native-hook.cpp` 拆出。

## 函数

- `void request_patch_pass()`
- `bool is_graphics_load(const char* filename)`
- `bool should_request_pass_for(const char* dlopen_name)`
- `void repatch_loaded_libs()`
- `int patch_just_loaded_cb(struct dl_phdr_info* info, size_t, void* data)`
- `bool looks_like_non_elf(const char* filename)`
- `JustLoadedResult patch_just_loaded(const char* filename)`
- `void patch_newly_loaded_libraries()`
- `void patch_thread_main()`
- `void start_patch_thread_once()`

## 偏差登记

- 无行为偏差：函数体逐字照搬（唯一改动：去 `static` 以便跨 TU 调用；默认参数移到声明处；`diag/observe.cpp` 与 `diag/libc_trace.cpp` 各加一条**一次性** LOGI）。
- 与 AOSP 的既有偏差沿用原实现（见相关原始文档），本轮未新增。

## 约束与坑

dlopen 返回点做同步单库 patch，全量遍历只在异步线程；`patch_just_loaded_cb`/`looks_like_non_elf` 只在同文件用。
