# install/plt_install.cpp

## 职责

GOT/PLT 安装：`HookEntry` 表 `g_hook_entries` + `g_hook_count` + `patch_got_entry` + `patch_library_got`（RELA/REL 两分支）+ `install_hooks_callback` + `install_plt_hooks` + `v90b_*` 诊断。

> 设计/总览见 `docs/设计/设计-native目录化与模块化-20261214.md`；本文件由 T0–T8c 目录化重构从 `native-hook.cpp` 拆出。

## 函数

- `bool is_address_readable(const void* addr, size_t len)`
- `bool patch_got_entry(void** got_addr, void* new_func, void** old_func)`
- `bool got_readable(const void* addr, std::size_t len, void* /*ctx*/)`
- `bool got_want_sym(const char* sym_name, std::size_t /*sym_index*/, void* vctx)`
- `void got_on_hit(const nextvm::gotpatch::RelocHit& hit, void* vctx)`
- `bool patch_library_got(uintptr_t base_addr, const char* lib_name, const ElfW(Dyn)* dynamic, const char* only_symbol)`
- `unsigned long long v90b_fnv1a64(const unsigned char* data, size_t len)`
- `void v90b_read_bss(const char* name, uintptr_t base)`
- `int install_hooks_callback(struct dl_phdr_info* info, size_t /*size*/, void* /*data*/)`
- `bool install_plt_hooks()`

## 偏差登记

- 无行为偏差：函数体逐字照搬（唯一改动：去 `static` 以便跨 TU 调用；默认参数移到声明处；`diag/observe.cpp` 与 `diag/libc_trace.cpp` 各加一条**一次性** LOGI）。
- 与 AOSP 的既有偏差沿用原实现（见相关原始文档），本轮未新增。

## 约束与坑

文件头 include 后先是类型/表/常量块（**别移到函数后面**：T4 曾因此编译失败）。`ELF_R_SYM` 在顶部有 NDK 兜底宏。
