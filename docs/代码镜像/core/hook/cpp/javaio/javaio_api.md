# javaio/javaio_api.h

## 职责

javaio 对外声明：`install_java_io_hooks` / `java_io_ensure_real` / `hooked_java_linux_*`（8）/ `hooked_ufs_*`（8）/ 各 helper（throw_* / record / resolve / make_fd / make_struct_stat / stat_impl / get_fd / is_container_diag_path / find_class_via_forname）。

> 设计/总览见 `docs/设计/设计-native目录化与模块化-20261214.md`；本文件由 T0–T8c 目录化重构从 `native-hook.cpp` 拆出。

## 函数

（无顶层函数；纯声明头）

## 偏差登记

- 无行为偏差：函数体逐字照搬（唯一改动：去 `static` 以便跨 TU 调用；默认参数移到声明处；`diag/observe.cpp` 与 `diag/libc_trace.cpp` 各加一条**一次性** LOGI）。
- 与 AOSP 的既有偏差沿用原实现（见相关原始文档），本轮未新增。

## 约束与坑

`install_java_io_hooks(env, translate)` 由 JNI `JavaIoHooks_nativeInstall` 调。
