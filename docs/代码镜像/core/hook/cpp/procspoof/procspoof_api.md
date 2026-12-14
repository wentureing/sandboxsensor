# procspoof/procspoof_api.h

## 职责

procspoof 对外声明：`ProcSpoofKind` 别名 + `PROC_SPOOF_*` 常量 + `match_proc_spoof` / `make_proc_spoof_fd` / `rewrite_virtual_path` / `build_spoofed_maps|status|stat`。

> 设计/总览见 `docs/设计/设计-native目录化与模块化-20261214.md`；本文件由 T0–T8c 目录化重构从 `native-hook.cpp` 拆出。

## 函数

（无顶层函数；纯声明头）

## 偏差登记

- 无行为偏差：函数体逐字照搬（唯一改动：去 `static` 以便跨 TU 调用；默认参数移到声明处；`diag/observe.cpp` 与 `diag/libc_trace.cpp` 各加一条**一次性** LOGI）。
- 与 AOSP 的既有偏差沿用原实现（见相关原始文档），本轮未新增。

## 约束与坑

默认参数（`host_fallback=nullptr` / `src_path=nullptr`）在声明处；定义处不得重复。
