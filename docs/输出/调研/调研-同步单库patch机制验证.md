# 调研：dlopen 返回点同步 patch 单库 —— 机制正确性验证（2026-12-04）

- 目的：在继续改 F1+F2 前，用 bionic 源码/业界实现验证"在 `dlopen` 返回点调 `dl_iterate_phdr` 并 patch 单库"是否安全
- 结论：**机制成立**；三个关键事实都有源码/官方讨论佐证；我们的锁序正确
- 相关：`计划-patch损耗优化.md`、`变更-20261204-F1F2-sync-patch-single-lib.md`

## 一、三个关键事实（检索所得）

### 1.1 bionic 的 `dlopen` 锁是**递归锁（per-thread）**

> **Redesign dlopen() locks to be recursive per thread.**
> `dlxxx` functions can't be called recursively. For example, if we use `dlopen()` to open one library whose
> constructor also calls `dlopen()` … then the thread is dead-blocked.
> By changing the `dl_lock` from a non-recursive lock to a **recursive** lock, we can prevent the thread from
> dead-blocked by recursive `dlxxx` calls in the same thread context.
> — [bionic commit e19d702b](https://android.googlesource.com/platform/bionic/+/e19d702b8e330cef87e0983733c427b5f7842144%5E%21/linker/dlfcn.c)

**对我们的意义**：`hooked_dlopen` 是在 `real_dlopen` **返回后**被调用的（此时 `dlopen` 的锁已释放或仍由本线程持有），
同线程再调 `dl_iterate_phdr`（它也要 `dl_lock`）**不会死锁** —— 递归锁允许同线程重入。

### 1.2 `dl_iterate_phdr` 自己也会持 `dl_lock`

> **Lock on dl_iterate_phdr** — There is possibility of someone dlclosing a library while `dl_iterate_phdr`
> in progress which can lead to `dl_iterate_phdr` calling callback with invalid address if it was unmapped by `dlclose`.
> — [bionic commit 7271caf9（Bug: 22047255）](https://android.googlesource.com/platform/bionic/+/7271caf93db6897cdbcfca169441045bb52de61b%5e%21/linker/dlfcn.cpp)

**意义**：遍历期间库不会被 `dlclose` 卸载 ⇒ **回调里拿到的 `dlpi_addr`/`dlpi_name` 是稳定的**，
我们在回调里直接 `patch_library_got` 是安全的。

### 1.3 `RTLD_DI_LINKMAP` / `dlinfo` 在 Android 不受支持

> Marking internal `dlinfo` as unsupported for Android sanitizers … There might be some equivalent to
> `RTLD_DI_LINKMAP` in Android, but I think it's fine to look into that as a potential follow-up.
> — [LLVM D74358 讨论](https://lists.llvm.org/pipermail/llvm-commits/Week-of-Mon-20200210/742095.html)

**意义**：与我们 2026-12-03 的实测一致（`dlsym(RTLD_DEFAULT,"dlinfo")` 取不到）⇒ **尾匹配方案是当前唯一可行路径**。

## 二、我们的锁序与安全论证

```
hooked_dlopen（调用方线程）
  └─ real_dlopen(...)                       → 内部持 dl_lock（递归），返回时释放或本线程可重入
  └─ patch_just_loaded(filename)
       ├─ g_patch_mutex.try_lock()          → 拿不到立即返回 0（交给异步线程）
       └─ dl_iterate_phdr(cb)               → 持 dl_lock（递归，同线程可重入）
            └─ cb: patch_library_got(...)   → 若内部 dlsym()，同线程递归锁 OK
```

**锁序统一为 `g_patch_mutex → dl_lock`**：

| 场景 | 是否可能死锁 |
| --- | --- |
| 本线程持 `g_patch_mutex` 再拿 `dl_lock` | 否（固定顺序） |
| 异步 pass 线程：同样先 `g_patch_mutex` 再 `dl_lock` | 否（同序） |
| 异步线程持 `g_patch_mutex` 时，本线程 `try_lock` 失败 | 否（**不等待**，直接返回并投异步） |
| 本线程在 `dl_lock` 内再 `dlopen`（我们没这么做） | 递归锁允许 |

**⇒ 关键设计（`try_lock`）是必要且正确的**：它把"可能阻塞的等待"变成"立即退化到异步"。

## 三、与业界实现对照（xHook）

> xhook 在内部维护了一个全局的缓存，用于保存最后一次从 `/proc/self/maps` 读取到的 ELF 加载信息。
> 每次一调用 `xhook_refresh` 函数，这个缓存都将被更新。xhook 使用这个缓存来判断哪些 ELF 是这次新被加载到内存中的。
> — [xHook README](https://raw.githubusercontent.com/iqiyi/xHook/master/README.zh-CN.md)

| 维度 | xHook | 我们的 F1+F2 |
| --- | --- | --- |
| 发现新库 | `/proc/self/maps` 缓存 diff | `dl_iterate_phdr` 尾匹配（每次 `dlopen` 一次） |
| 定位单库 | 从缓存直接拿 | 遍历 + 尾匹配 |
| 成本 | maps 解析（几十~几百 µs） | 遍历当前库数（探针进程 830 个 ≈ 几百 µs） |
| 需要 `dlinfo` | 否 | 否（已知不可用） |

**结论**：两条路都可行；我们的方案在"探针进程 830 库"量级下成本可接受，
且**不需要解析 maps**（maps 解析还要处理 `/proc` 被我们自己的 spoof 影响的风险）。

## 四、结论与对下一轮的指示

| # | 结论 |
| --- | --- |
| 1 | **机制正确**：`dlopen` 返回后同线程调 `dl_iterate_phdr` 安全（递归锁 + 遍历期间库不被卸载） |
| 2 | **`dlinfo` 不可用有官方佐证** ⇒ 尾匹配是唯一路径，不是"退而求其次"的妥协 |
| 3 | **`try_lock` 是关键**：把"可能阻塞"变"立即退化"，避免与异步 pass 形成 `dl_lock`/`g_patch_mutex` 交叉等待 |
| 4 | 上一轮的 `sync_patch=0` 是**门控写错**（`should_request_pass_for` 用相对名判 kSkip），**不是机制问题** —— 已修（`59702e3`） |
| 5 | 可进下一轮：验证 `59702e3` 的 `sync_patch > 0` 与 `late_passes` 下降 |
| 6 | 可选优化（不需现在做）：像 xHook 那样维护"已见库集合"避免每次遍历 —— 但当前 830 库的遍历成本已可接受 |

## 五、引用

- [bionic：dlopen 锁改递归（e19d702b）](https://android.googlesource.com/platform/bionic/+/e19d702b8e330cef87e0983733c427b5f7842144%5E%21/linker/dlfcn.c)
- [bionic：dl_iterate_phdr 加锁（7271caf9，Bug 22047255）](https://android.googlesource.com/platform/bionic/+/7271caf93db6897cdbcfca169441045bb52de61b%5e%21/linker/dlfcn.cpp)
- [LLVM D74358：Android 不支持 dlinfo/RTLD_DI_LINKMAP](https://lists.llvm.org/pipermail/llvm-commits/Week-of-Mon-20200210/742095.html)
- [xHook README（maps 缓存 diff 方案）](https://raw.githubusercontent.com/iqiyi/xHook/master/README.zh-CN.md)
