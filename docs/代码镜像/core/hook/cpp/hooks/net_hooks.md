# hooks/net_hooks.cpp

## 职责

`hooked_connect` / `hooked_getaddrinfo` + `v148_wall_ms`（失败事件写 `g_v148_ring`，JNI `nativeDumpConnectProbe` 取走）。

> 设计/总览见 `docs/设计/设计-native目录化与模块化-20261214.md`；本文件由 T0–T8c 目录化重构从 `native-hook.cpp` 拆出。

## 函数

- `int64_t v148_wall_ms()`
- `int hooked_connect(int sockfd, const struct sockaddr* addr, socklen_t addrlen)`
- `int hooked_getaddrinfo(const char* node, const char* service, const struct addrinfo* hints, struct addrinfo** res)`

## 偏差登记

- 无行为偏差：函数体逐字照搬（唯一改动：去 `static` 以便跨 TU 调用；默认参数移到声明处；`diag/observe.cpp` 与 `diag/libc_trace.cpp` 各加一条**一次性** LOGI）。
- 与 AOSP 的既有偏差沿用原实现（见相关原始文档），本轮未新增。

## 约束与坑

只记录、不改行为（v148）。
