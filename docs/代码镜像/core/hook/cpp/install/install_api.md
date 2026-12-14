# install/install_api.h

## 职责

install 对外声明：`install_plt_hooks` / `install_hooks_callback` / `patch_library_got` / `JustLoadedResult` + `patch_just_loaded` / `patch_newly_loaded_libraries` / `repatch_loaded_libs` / `request_patch_pass` / `start_patch_thread_once` / `is_graphics_load` / `should_request_pass_for` / `installNativeLoadHook`。

> 设计/总览见 `docs/设计/设计-native目录化与模块化-20261214.md`；本文件由 T0–T8c 目录化重构从 `native-hook.cpp` 拆出。

## 函数

（无顶层函数；纯声明头）

## 偏差登记

- 无行为偏差：函数体逐字照搬（唯一改动：去 `static` 以便跨 TU 调用；默认参数移到声明处；`diag/observe.cpp` 与 `diag/libc_trace.cpp` 各加一条**一次性** LOGI）。
- 与 AOSP 的既有偏差沿用原实现（见相关原始文档），本轮未新增。

## 约束与坑

`patch_library_got(..., only_symbol=nullptr)` 的默认参数在声明处。
