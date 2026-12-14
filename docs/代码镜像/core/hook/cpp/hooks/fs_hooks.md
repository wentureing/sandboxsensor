# hooks/fs_hooks.cpp

## 职责

fs 写/列举入口：`hooked_opendir / mkdir / mkdirat / unlink / unlinkat / rename`。

> 设计/总览见 `docs/设计/设计-native目录化与模块化-20261214.md`；本文件由 T0–T8c 目录化重构从 `native-hook.cpp` 拆出。

## 函数

- `DIR* hooked_opendir(const char* path)`
- `int hooked_mkdir(const char* path, mode_t mode)`
- `int hooked_mkdirat(int dirfd, const char* path, mode_t mode)`
- `int hooked_unlink(const char* path)`
- `int hooked_unlinkat(int dirfd, const char* path, int flags)`
- `int hooked_rename(const char* oldpath, const char* newpath)`

## 偏差登记

- 无行为偏差：函数体逐字照搬（唯一改动：去 `static` 以便跨 TU 调用；默认参数移到声明处；`diag/observe.cpp` 与 `diag/libc_trace.cpp` 各加一条**一次性** LOGI）。
- 与 AOSP 的既有偏差沿用原实现（见相关原始文档），本轮未新增。

## 约束与坑

失败路径记 `fs_note` 统计（`FsOpStats`）。
