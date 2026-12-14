# hooks/proc_hooks.cpp

## 职责

`hooked_ptrace` / `hooked_syscall` / `hooked_fork` / `hooked_mmap` / `hooked_mprotect` + `nv_tid_acquire/nv_tid_release`（tid 槽，seccomp 也调用）。

> 设计/总览见 `docs/设计/设计-native目录化与模块化-20261214.md`；本文件由 T0–T8c 目录化重构从 `native-hook.cpp` 拆出。

## 函数

- `long hooked_ptrace(int request, ...)`
- `long hooked_syscall(long number, ...)`
- `pid_t hooked_fork()`
- `void* hooked_mmap(void* addr, size_t length, int prot, int flags, int fd, off_t offset)`
- `int hooked_mprotect(void* addr, size_t length, int prot)`
- `NvTidSlot* nv_tid_acquire(NvTidSlot* table)`
- `void nv_tid_release(NvTidSlot* s)`

## 偏差登记

- 无行为偏差：函数体逐字照搬（唯一改动：去 `static` 以便跨 TU 调用；默认参数移到声明处；`diag/observe.cpp` 与 `diag/libc_trace.cpp` 各加一条**一次性** LOGI）。
- 与 AOSP 的既有偏差沿用原实现（见相关原始文档），本轮未新增。

## 约束与坑

`nv_seccomp_svc` 用 asm trampoline（`seccomp/seccomp_core.cpp`）避免递归进 hooked_syscall。
