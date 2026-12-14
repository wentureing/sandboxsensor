# diag/fs_stats.cpp

## 职责

`fs_record`（写 `g_fs_recent_ring`，持 `g_fs_recent_mu`）+ `fs_note`（累加 FsOpStats total/translated/fail，命中或失败时记环；前 24 条 LOGD）。

> 设计/总览见 `docs/设计/设计-native目录化与模块化-20261214.md`；本文件由 T0–T8c 目录化重构从 `native-hook.cpp` 拆出。

## 函数

- `void fs_record(const char* op, const char* from, const char* to, int err)`
- `void fs_note(FsOpStats* st, const char* op, const char* from, const char* to, int err)`

## 偏差登记

- 无行为偏差：函数体逐字照搬（唯一改动：去 `static` 以便跨 TU 调用；默认参数移到声明处；`diag/observe.cpp` 与 `diag/libc_trace.cpp` 各加一条**一次性** LOGI）。
- 与 AOSP 的既有偏差沿用原实现（见相关原始文档），本轮未新增。

## 约束与坑

统计对象 `g_fs_*_stats` 在 `state/`；热路径只做原子加。
