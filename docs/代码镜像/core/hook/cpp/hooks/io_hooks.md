# hooks/io_hooks.cpp

## 职责

libc I/O 入口：`hooked_open/openat/access/stat/lstat/readlink/fopen`。

> 设计/总览见 `docs/设计/设计-native目录化与模块化-20261214.md`；本文件由 T0–T8c 目录化重构从 `native-hook.cpp` 拆出。

## 函数

- `int hooked_open(const char* path, int flags, ...)`
- `int hooked_openat(int dirfd, const char* path, int flags, ...)`
- `int hooked_access(const char* path, int mode)`
- `int hooked_stat(const char* path, struct stat* buf)`
- `int hooked_lstat(const char* path, struct stat* buf)`
- `ssize_t hooked_readlink(const char* path, char* buf, size_t bufsiz)`
- `FILE* hooked_fopen(const char* path, const char* mode)`

## 偏差登记

- 无行为偏差：函数体逐字照搬（唯一改动：去 `static` 以便跨 TU 调用；默认参数移到声明处；`diag/observe.cpp` 与 `diag/libc_trace.cpp` 各加一条**一次性** LOGI）。
- 与 AOSP 的既有偏差沿用原实现（见相关原始文档），本轮未新增。

## 约束与坑

每个入口首部先 `ns_observe_only(返回地址)` 快路径：命中则 real_* 原样调用 + trace（不改路径），否则走 is_path_hidden → proc spoof → redirect_path。
