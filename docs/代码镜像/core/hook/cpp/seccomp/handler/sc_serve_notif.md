# seccomp/handler/sc_serve_notif.cpp

## 职责

USER_NOTIF 服务端：`sc_serve_notif(seccomp_notif*, seccomp_notif_resp*)`（最长的一块，570 行）。

> 设计/总览见 `docs/设计/设计-native目录化与模块化-20261214.md`；本文件由 T0–T8c 目录化重构从 `native-hook.cpp` 拆出。

## 函数

- `bool sc_serve_notif(struct seccomp_notif* req, struct seccomp_notif_resp* resp)`

## 偏差登记

- 无行为偏差：函数体逐字照搬（唯一改动：去 `static` 以便跨 TU 调用；默认参数移到声明处；`diag/observe.cpp` 与 `diag/libc_trace.cpp` 各加一条**一次性** LOGI）。
- 与 AOSP 的既有偏差沿用原实现（见相关原始文档），本轮未新增。

## 约束与坑

需 `SC_NOTIF_*` 宏（在 seccomp_internal.h）与 `struct seccomp_notif*`（linux/seccomp.h）。
