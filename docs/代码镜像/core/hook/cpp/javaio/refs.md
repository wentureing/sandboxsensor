# javaio/refs.cpp

## 职责

引用缓存与助手：`find_class_via_forname`（FindClass 失败 → Class.forName 兜底）、`java_io_refs`（缓存 FileDescriptor/ErrnoException 构造器）、`java_io_throw_errno/throw_ioexception/throw_npe`、`java_io_record`、`java_io_make_fd`、`java_io_resolve`、`java_io_ensure_real`、`java_io_make_struct_stat`、`java_io_get_fd`、`java_io_stat_impl`、`marker_list_hit` / `is_container_diag_path`。

> 设计/总览见 `docs/设计/设计-native目录化与模块化-20261214.md`；本文件由 T0–T8c 目录化重构从 `native-hook.cpp` 拆出。

## 函数

- `jclass find_class_via_forname(JNIEnv* env, const char* slashName)`
- `bool java_io_refs(JNIEnv* env)`
- `void java_io_throw_errno(JNIEnv* env, const char* functionName, int err, const char* path)`
- `void java_io_throw_npe(JNIEnv* env, const char* msg)`
- `void java_io_throw_ioexception(JNIEnv* env, const char* path, int err)`
- `void java_io_record(const char* op, const char* path, int err, int flags)`
- `jobject java_io_make_fd(JNIEnv* env, int fd)`
- `void java_io_resolve(JNIEnv* env, jstring path, std::string* out, bool* translated)`
- `void java_io_ensure_real()`
- `jobject java_io_make_struct_stat(JNIEnv* env, const struct stat& st)`
- `int java_io_get_fd(JNIEnv* env, jobject jfd)`
- `jobject java_io_stat_impl(JNIEnv* env, jstring jpath, int mode)`
- `bool marker_list_hit(const std::string& p, const char* const* arr, size_t n)`
- `bool is_container_diag_path(const std::string& p)`

## 偏差登记

- 无行为偏差：函数体逐字照搬（唯一改动：去 `static` 以便跨 TU 调用；默认参数移到声明处；`diag/observe.cpp` 与 `diag/libc_trace.cpp` 各加一条**一次性** LOGI）。
- 与 AOSP 的既有偏差沿用原实现（见相关原始文档），本轮未新增。

## 约束与坑

include `core/diag/diag_channels.inc`（marker 表）；语义对齐 AOSP（失败抛 ErrnoException，不是 FileNotFoundException）。
