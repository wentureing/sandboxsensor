# hooks/loader_hooks.cpp

## 职责

`hooked_dlopen` / `hooked_android_dlopen_ext` / `hooked_loader_android_dlopen_ext` / `hooked_dl_iterate_phdr` + `resolve_dlinfo` / `diag_probe_dlinfo`。

> 设计/总览见 `docs/设计/设计-native目录化与模块化-20261214.md`；本文件由 T0–T8c 目录化重构从 `native-hook.cpp` 拆出。

## 函数

- `DiDlinfoFn resolve_dlinfo()`
- `void diag_probe_dlinfo(void* handle, const char* filename)`
- `void* hooked_dlopen(const char* filename, int flags)`
- `void* hooked_android_dlopen_ext(const char* filename, int flags, const android_dlextinfo* extinfo)`
- `void* hooked_loader_android_dlopen_ext( const char* filename, int flags, const android_dlextinfo* extinfo, const void* caller_addr)`
- `int hooked_dl_iterate_phdr(int (*callback)(struct dl_phdr_info*, size_t, void*), void* data)`

## 偏差登记

- 无行为偏差：函数体逐字照搬（唯一改动：去 `static` 以便跨 TU 调用；默认参数移到声明处；`diag/observe.cpp` 与 `diag/libc_trace.cpp` 各加一条**一次性** LOGI）。
- 与 AOSP 的既有偏差沿用原实现（见相关原始文档），本轮未新增。

## 约束与坑

加载新库后走 `patch_just_loaded` / `request_patch_pass`（install_api）；`RTLD_DI_LINKMAP` 定义在本文件顶部。
