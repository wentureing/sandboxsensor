# javaio/install.cpp

## 职责

RegisterNatives 装配：`install_java_io_hooks`（Linux 8 个 + UnixFileSystem 8 个；逐个注册并 `LOGI/LOGE` 每个结果；`translate=false` 时只记不改）。

> 设计/总览见 `docs/设计/设计-native目录化与模块化-20261214.md`；本文件由 T0–T8c 目录化重构从 `native-hook.cpp` 拆出。

## 函数

- `bool install_java_io_hooks(JNIEnv* env, bool translate)`

## 偏差登记

- 无行为偏差：函数体逐字照搬（唯一改动：去 `static` 以便跨 TU 调用；默认参数移到声明处；`diag/observe.cpp` 与 `diag/libc_trace.cpp` 各加一条**一次性** LOGI）。
- 与 AOSP 的既有偏差沿用原实现（见相关原始文档），本轮未新增。

## 约束与坑

两种类都通过 `find_class_via_forname` 获取（unix 类走 boot classloader）。

> **2026-12-15**：ufsMethods 增加 \delete0\ / \setPermission0\ / \getSpace\ 3 条（骨架注册；签名待首次真机验证确认）。
