# seccomp/handler/sc_serve_maps.cpp

## 职责

`sc_path_is_maps` + `sc_serve_maps`（为 /proc/self/maps 真读改写）+ `sc_redirect_shell_lib` + `sc_rewrite_fd_target`（fd 目标改写）+ `kScMapsCap`（768*1024）。

> 设计/总览见 `docs/设计/设计-native目录化与模块化-20261214.md`；本文件由 T0–T8c 目录化重构从 `native-hook.cpp` 拆出。

## 函数

- `bool sc_path_is_maps(const char* p)`
- `long sc_serve_maps(long oflags)`
- `bool sc_redirect_shell_lib(const char* path, char* out, int cap)`
- `int sc_rewrite_fd_target(const char* in, char* out, int cap)`

## 偏差登记

- 无行为偏差：函数体逐字照搬（唯一改动：去 `static` 以便跨 TU 调用；默认参数移到声明处；`diag/observe.cpp` 与 `diag/libc_trace.cpp` 各加一条**一次性** LOGI）。
- 与 AOSP 的既有偏差沿用原实现（见相关原始文档），本轮未新增。

## 约束与坑

读文件用 `nv_seccomp_svc` 直发 syscall（不经过 libc hook）。
