# path/redirect.cpp

## 职责

路径重定向**薄包装**：`is_path_hidden`（接 `core/path/path_rules`）、`redirect_path`（诊断路径豁免 → `core/path/path_spoof` 的 `redirect_path_with_alias`）、`is_proc_self_path`；诊断根快照 `diag_markers` / `classify_diag_path` / `kDiagMarkerCapacity`。

> 设计/总览见 `docs/设计/设计-native目录化与模块化-20261214.md`；本文件由 T0–T8c 目录化重构从 `native-hook.cpp` 拆出。

## 函数

- `nextvm::diag::DiagPathKind classify_diag_path(const char* path)`
- `bool is_path_hidden(const char* path)`
- `std::string redirect_path(const char* path)`
- `bool is_proc_self_path(const char* path)`

## 偏差登记

- 无行为偏差：函数体逐字照搬（唯一改动：去 `static` 以便跨 TU 调用；默认参数移到声明处；`diag/observe.cpp` 与 `diag/libc_trace.cpp` 各加一条**一次性** LOGI）。
- 与 AOSP 的既有偏差沿用原实现（见相关原始文档），本轮未新增。

## 约束与坑

include `core/diag/diag_channels.inc`（marker 三张表）；`g_diag_roots` 是整体换指针的无锁快照。

> **2026-12-15 迁移**：is_path_hidden(const char*) 改走 core/path/gateway.h 的 esolve（规范化 + hidden **子树**判定，取代旧 exact 集合）。旧 core/path/path_rules.cpp::is_path_hidden(HiddenSet, path) 仍保留（未删，等全部调用方切完再废弃）。
