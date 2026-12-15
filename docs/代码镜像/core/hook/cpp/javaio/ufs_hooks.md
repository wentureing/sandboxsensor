# javaio/ufs_hooks.cpp

## 职责

`java.io.UnixFileSystem` 的 JNI 替换：`ufs_get_path` / `canonicalize_logically` / `hooked_ufs_canonicalize0/list0/createDirectory0/createFileExclusively0/getBooleanAttributes0/getLastModifiedTime0/setLastModifiedTime0/setReadOnly0`。

> 设计/总览见 `docs/设计/设计-native目录化与模块化-20261214.md`；本文件由 T0–T8c 目录化重构从 `native-hook.cpp` 拆出。

## 函数

- `jstring ufs_get_path(JNIEnv* env, jobject file)`
- `std::string canonicalize_logically(const std::string& p)`
- `jstring hooked_ufs_canonicalize0(JNIEnv* env, jclass, jstring jpath, jboolean /*ignore*/)`
- `jobjectArray hooked_ufs_list0(JNIEnv* env, jclass, jobject file)`
- `jboolean hooked_ufs_createDirectory0(JNIEnv* env, jclass, jobject file)`
- `jboolean hooked_ufs_createFileExclusively0(JNIEnv* env, jclass, jstring jpath)`
- `jint hooked_ufs_getBooleanAttributes0(JNIEnv* env, jclass, jstring jpath)`
- `jlong hooked_ufs_getLastModifiedTime0(JNIEnv* env, jclass, jobject file)`
- `jboolean hooked_ufs_setLastModifiedTime0(JNIEnv* env, jclass, jobject file, jlong time)`
- `jboolean hooked_ufs_setReadOnly0(JNIEnv* env, jclass, jobject file)`

## 偏差登记

- 无行为偏差：函数体逐字照搬（唯一改动：去 `static` 以便跨 TU 调用；默认参数移到声明处；`diag/observe.cpp` 与 `diag/libc_trace.cpp` 各加一条**一次性** LOGI）。
- 与 AOSP 的既有偏差沿用原实现（见相关原始文档），本轮未新增。

## 约束与坑

`::open` 需 `<fcntl.h>`（文件顶部已有）。

> **2026-12-15 骨架**：新增 \hooked_ufs_delete0\ / \hooked_ufs_setPermission0\ / \hooked_ufs_getSpace\（W41 实测缺口；函数体为 \//TODO\ 占位，返回 AOSP 失败值），对应 \install.cpp\ 的 ufsMethods 3 条注册。

> **2026-12-15 已填内容**：delete0（翻译后 unlink）/ setPermission0（chmod mode&07777，4 参 (File;IZZ)Z）/ getSpace（statvfs → f_blocks/f_bfree/f_bavail * f_frsize）；失败计数走 g_java_io_fs_fail + java_io_record。
