# seccomp/handler/sc_handle.cpp

## 职责

SIGSYS handler 主体 `sc_handle(sig, siginfo_t*, uctx)`：归因到模块/调用方，白名单放行 trampoline，诊断记录，再经 `nv_seccomp_svc` 转发。

> 设计/总览见 `docs/设计/设计-native目录化与模块化-20261214.md`；本文件由 T0–T8c 目录化重构从 `native-hook.cpp` 拆出。

## 函数

- `void sc_handle(int sig, siginfo_t* info, void* uctx)`

## 偏差登记

- 无行为偏差：函数体逐字照搬（唯一改动：去 `static` 以便跨 TU 调用；默认参数移到声明处；`diag/observe.cpp` 与 `diag/libc_trace.cpp` 各加一条**一次性** LOGI）。
- 与 AOSP 的既有偏差沿用原实现（见相关原始文档），本轮未新增。

## 约束与坑

`#if defined(__aarch64__)`；不得调 libc（只 `nv_seccomp_svc` + 手写格式化）。
