# got_patch.h / got_patch.cpp —— GOT patch 的纯计算部分

> 代码：`core/hook/src/main/cpp/core/got_patch.{h,cpp}`
> 抽取来源：2026-12-01（R2-6）从 `native-hook.cpp` 的 `patch_library_got` 搬出「解析 + 归一化」；
> **执行层（mprotect / 写 GOT / 屏障 / 日志）仍留在 `native-hook.cpp`**
> 测试：`core/hook/src/test/cpp/got_patch_test.cpp`（CI `cpp-core-test` 的 `/tmp/got_patch_test`）

## 职责

**只回答一个问题：给定一个已映射库的 `base` 与 `PT_DYNAMIC`，安全地算出"哪些指针能用"。**

- 负责：`d_ptr` 归一化（未重定位偏移 → 绝对地址）、256MB 窗口校验、动态段关键条目解析；
- **不负责**：写 GOT（`patch_got_entry` 的 `mprotect`/写入/`__sync_synchronize`）、
  地址可读性探测（`is_address_readable` 依赖真实映射与 `mincore`，host 无意义）、
  日志（`hook-syms.log` 写入）、库级过滤（在 `core/lib_filter`）、重定位表遍历（留待 R2-6b）。

**为什么存在**：`d_ptr` 未重定位是**真机崩溃**的直接原因（现场 `d_ptr=0x9d98`、`fault 0x9da0`），
而这段逻辑原来分散在**三份等价实现**里（`ns_fix_dyn_ptr`、`ns_dyn_ptr_ok`、`rebase_ptr` lambda）。
搬出来后「未重定位 / 窗口越界 / `base=0`」变成纯函数，host 向量秒级可测，不必真机反推。

## 函数

| 函数 | 签名 | 作用 / 前提 |
| --- | --- | --- |
| `fix_dyn_ptr` | `std::uintptr_t fix_dyn_ptr(std::uintptr_t base, std::uintptr_t p)` | `p==0 → 0`；`p<base`（未重定位的文件内偏移）`→ p+base`；否则原样。幂等 |
| `ptr_in_window` | `bool ptr_in_window(base, p, window = 256MB)` | 合法 ⇔ `p≠0 && p>=base && p-base<window`。`base==0` 恒 false |
| `parse_dynamic` | `DynLayout parse_dynamic(std::uintptr_t base, const ElfW(Dyn)* dynamic)` | 遍历 `PT_DYNAMIC` 取 `DT_SYMTAB/DT_STRTAB/DT_JMPREL/DT_PLTRELSZ/DT_PLTREL/DT_RELA/DT_RELASZ`；每个 `d_ptr` **先归一化再窗口校验**，不合法者置 `nullptr` 并计入 `unrelocated` |
| `DynLayout` | 结构体 | 输出布局 + `unrelocated` 计数（后者写进 `patch skip: unrelocated …` 日志） |

## 偏差登记

| 偏差 | 内容 | 类型 | 观测 |
| --- | --- | --- | --- |
| 1 | **三份实现合并为一份**：原 `ns_fix_dyn_ptr`（A 加的）、`rebase_ptr` lambda（原有）、以及 `ns_dyn_ptr_ok` 的窗口校验 | **必要**（消除重复，行为等价） | 三处逻辑逐字对照：`p != 0 && p < base → p + base`；窗口 `p != 0 && p >= base && (p - base) < 256MB` 完全一致 |
| 2 | **"校验 → 再 rebase" 两次改为"rebase → 校验"一次** | **必要** | 原代码先 `ns_fix_dyn_ptr` 解析、再 `ns_dyn_ptr_ok` 校验、最后 `rebase_ptr` 再 fix 一次（幂等，对已 fix 的 `p>=base` 无影响）。合并后语义相同 |
| 3 | `base==0` 的处理：core 里 `parse_dynamic` 会把指针全部丢掉（`unrelocated=4`） | **刻意** | native 侧在 `base_addr==0` 时**先** `return false`（保留原 `LOGW`），所以 core 的这条路径在真机上不触发；host 测试固定它不崩 |
| 4 | **遍历段（`for_each_reloc`）在 R2-6b 接入**（原 R2-6 刻意留出） | **分步**（规则 22） | R2-6 先只搬"解析 + 归一化"（崩溃区）；R2-6b 再把 RELA 遍历接入，策略（`only_symbol`/load monitor/白名单/javacore 深挖/hook 表匹配/写槽）留在 native 侧的 `got_want_sym` / `got_on_hit` 回调里 |
| 5 | 与 AOSP 无对照关系 | — | 本项目实现（Android 17 的 `PT_DYNAMIC` 未重定位现象是我们的实测发现） |

## 约束与坑

1. **`fix_dyn_ptr` 必须幂等**：已重定位的指针（`p>=base`）不能再加 base，否则地址翻倍 —— G1 覆盖。
2. **256MB 窗口是启发式**：超大库或非标准映射可能被误拒；症状是 `patch skip: unrelocated n>0`，不会崩。
3. **`parse_dynamic` 不做可读性检查**：它只做算术；`symtab`/`strtab` 是否真可读由调用方用 `is_address_readable` 复核（native 侧保留）。
4. **不能 include `<android/log.h>`**：头文件只依赖 `<link.h>`/`<cstdint>`，这是 host `cpp-core-test` 能编译的前提。
5. `ElfW` 来自 `<link.h>`（bionic 与 glibc 都有）；arm64 下即 `Elf64_*`。
6. 遍历段仍在 `native-hook.cpp`：`should_patch_reloc` 来自 `core/lib_filter`（唯一实现），不要在本文件再写一份类型判断。

## 迁移进度

| 部分 | 状态 |
| --- | --- |
| 指针归一化 + 窗口校验 + 动态段解析 | ✅ R2-6（`9945ea1`，真机 `unrelocated=0`） |
| 重定位表遍历（`.rela.plt` / `.rela.dyn`，RELA） | ✅ **R2-6b**（`for_each_reloc` 接入；G8–G11 覆盖类型筛选 / `got_addr=base+r_offset` / `sym_idx=0` / `want` 过滤） |
| REL 分支（arm32/x86 的 `.rel.plt`） | ⏳ 仍在 native（arm64 设备上不触发，保持原样） |
| `patch_got_entry`（mprotect/写/屏障） | ❌ **不迁**（E 类执行层，规则 21） |
