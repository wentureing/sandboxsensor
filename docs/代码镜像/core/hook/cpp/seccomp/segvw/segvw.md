# seccomp/segvw/segvw.cpp

## 职责

SEGV 保护：`kSegvwSigs[3]`（SIGSEGV/SIGBUS/SIGILL）+ `struct SegvwKAct` + `segvw_raw_sigaction/raw_query/record_saved/index/read_maps/resolve/append_resolved/line_at/read_comm/handler/install_one/install/reassert`。

> 设计/总览见 `docs/设计/设计-native目录化与模块化-20261214.md`；本文件由 T0–T8c 目录化重构从 `native-hook.cpp` 拆出。

## 函数

- `long segvw_raw_sigaction(int sig, const SegvwKAct* act, SegvwKAct* old)`
- `void segvw_raw_query(int sig, SegvwKAct* old)`
- `void segvw_record_saved(int idx, const struct sigaction& sa)`
- `int segvw_index(int sig)`
- `long segvw_read_maps()`
- `bool segvw_resolve(const char* buf, long n, unsigned long long addr, unsigned long long* base_out, char* path_out, int pcap)`
- `void segvw_append_resolved(char* line, int& len, int cap, const char* tag, const char* maps, long total, unsigned long long addr)`
- `bool segvw_line_at(const char* buf, long n, unsigned long long addr, int which, char* out, int ocap)`
- `void segvw_read_comm(char* out, int ocap)`
- `void segvw_handler(int sig, siginfo_t* si, void* uct)`
- `void segvw_install_one(int idx, bool log_it)`
- `void segvw_install()`
- `void segvw_reassert()`

## 偏差登记

- 无行为偏差：函数体逐字照搬（唯一改动：去 `static` 以便跨 TU 调用；默认参数移到声明处；`diag/observe.cpp` 与 `diag/libc_trace.cpp` 各加一条**一次性** LOGI）。
- 与 AOSP 的既有偏差沿用原实现（见相关原始文档），本轮未新增。

## 约束与坑

`#if defined(__aarch64__)`；`SegvwSlot` 数组 `g_segvw[3]` 在 state；`struct SegvwKAct` 在 seccomp_internal.h 只是前置声明。
