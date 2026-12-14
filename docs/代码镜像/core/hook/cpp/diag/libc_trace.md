# diag/libc_trace.cpp

## 职责

`diag_caller`（dladdr 取 so 基名）+ `wv_read_trace`（wvprobe 路径专用落盘）+ `ns_libc_trace_enabled`（`debug.nextvm.libcTrace=1`）+ `ns_trace_libc_call`（写 libc-trace.log）+ `javacore_*_syms` + `ns_write_diag_line` + `javacore_dump_io_syms`。

> 设计/总览见 `docs/设计/设计-native目录化与模块化-20261214.md`；本文件由 T0–T8c 目录化重构从 `native-hook.cpp` 拆出。

## 函数

- `void diag_caller(void* ret_addr, char* buf, size_t len)`
- `void wv_read_trace(const char* fn, const char* path, int fd, int err, void* caller_ret)`
- `bool ns_libc_trace_enabled()`
- `void ns_trace_libc_call(const char* fn, int dirfd, const char* path, int flags, int ret, int err, void* caller_ret, const char* actual)`
- `std::unordered_set<std::string>& javacore_hooked_syms()`
- `std::unordered_set<std::string>& javacore_unhooked_syms()`
- `void ns_write_diag_line(const char* file, const char* line)`
- `void javacore_dump_io_syms(const char* lib_name)`

## 偏差登记

- 无行为偏差：函数体逐字照搬（唯一改动：去 `static` 以便跨 TU 调用；默认参数移到声明处；`diag/observe.cpp` 与 `diag/libc_trace.cpp` 各加一条**一次性** LOGI）。
- 与 AOSP 的既有偏差沿用原实现（见相关原始文档），本轮未新增。

## 约束与坑

**新增一次性日志**：首次进入追踪打 `LOGI("diag/libc_trace: active (libcTrace=1)")`；写文件用 raw syscall（避免再进 hook）。
