# javaio/linux_hooks.cpp

## 职责

`libcore.io.Linux` 的 JNI 替换实现：`hooked_java_linux_open/access/mkdir/unlink/rename/fstat/stat/lstat`。

> 设计/总览见 `docs/设计/设计-native目录化与模块化-20261214.md`；本文件由 T0–T8c 目录化重构从 `native-hook.cpp` 拆出。

## 函数

- `jobject hooked_java_linux_open(JNIEnv* env, jclass, jstring path, jint flags, jint mode)`
- `jboolean hooked_java_linux_access(JNIEnv* env, jclass, jstring path, jint mode)`
- `void hooked_java_linux_mkdir(JNIEnv* env, jclass, jstring path, jint mode)`
- `void hooked_java_linux_unlink(JNIEnv* env, jclass, jstring path)`
- `void hooked_java_linux_rename(JNIEnv* env, jclass, jstring oldPath, jstring newPath)`
- `jobject hooked_java_linux_fstat(JNIEnv* env, jclass, jobject jfd)`
- `jobject hooked_java_linux_stat(JNIEnv* env, jclass, jstring jpath)`
- `jobject hooked_java_linux_lstat(JNIEnv* env, jclass, jstring jpath)`

## 偏差登记

- 无行为偏差：函数体逐字照搬（唯一改动：去 `static` 以便跨 TU 调用；默认参数移到声明处；`diag/observe.cpp` 与 `diag/libc_trace.cpp` 各加一条**一次性** LOGI）。
- 与 AOSP 的既有偏差沿用原实现（见相关原始文档），本轮未新增。

## 约束与坑

每个都先 `java_io_resolve` 翻译；失败按 AOSP 抛 `ErrnoException`。
