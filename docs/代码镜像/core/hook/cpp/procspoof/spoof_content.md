# procspoof/spoof_content.cpp

## 职责

`/proc` 伪造**内容**：`rewrite_virtual_path`（门面）、`build_spoofed_maps`（v86 走 real maps 分支）、`read_whole_file`、`build_spoofed_status`、`build_spoofed_stat`、`match_proc_spoof`。

> 设计/总览见 `docs/设计/设计-native目录化与模块化-20261214.md`；本文件由 T0–T8c 目录化重构从 `native-hook.cpp` 拆出。

## 函数

- `bool rewrite_virtual_path(const std::string& path, std::string& out, bool* host_fallback)`
- `std::string build_spoofed_maps()`
- `std::string read_whole_file(const char* path)`
- `std::string build_spoofed_status(const char* src_path)`
- `std::string build_spoofed_stat(const char* src_path)`
- `ProcSpoofKind match_proc_spoof(const char* path)`

## 偏差登记

- 无行为偏差：函数体逐字照搬（唯一改动：去 `static` 以便跨 TU 调用；默认参数移到声明处；`diag/observe.cpp` 与 `diag/libc_trace.cpp` 各加一条**一次性** LOGI）。
- 与 AOSP 的既有偏差沿用原实现（见相关原始文档），本轮未新增。

## 约束与坑

纯文本变换在 `core/proc/proc_spoof.h`；这里只做读文件与状态绑定（g_spoofed_package_name / g_spoofed_pid / g_proc_spoof_suspended）。
