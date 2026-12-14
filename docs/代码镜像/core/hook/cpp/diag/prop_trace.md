# diag/prop_trace.cpp

## 职责

PropTrace：`pt_now_ms` / `pt_try_lock`（自旋锁，4096 次放弃）/ `pt_note_name` / `pt_emit` / `pt_emit_summary` + `hooked_system_property_get`（属性读取 hook：记录 + 查 `g_property_spoofs` 替换，否则 real_*）。

> 设计/总览见 `docs/设计/设计-native目录化与模块化-20261214.md`；本文件由 T0–T8c 目录化重构从 `native-hook.cpp` 拆出。

## 函数

- `long long pt_now_ms()`
- `bool pt_try_lock()`
- `int pt_note_name(const char* name, long long* out_rel_ms)`
- `void pt_emit(const char* name, long long rel_ms, const char* value, int len)`
- `void pt_emit_summary()`
- `int hooked_system_property_get(const char* name, char* value)`

## 偏差登记

- 无行为偏差：函数体逐字照搬（唯一改动：去 `static` 以便跨 TU 调用；默认参数移到声明处；`diag/observe.cpp` 与 `diag/libc_trace.cpp` 各加一条**一次性** LOGI）。
- 与 AOSP 的既有偏差沿用原实现（见相关原始文档），本轮未新增。

## 约束与坑

无堆分配/无 std 容器（handler 安全性见原注释）；PT_* 常量在 `state/native_state.h`。
