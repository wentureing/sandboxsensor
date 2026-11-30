# 设计：加载监视的 patch 时机需要怎么调整（2026-11-29）

- 触发：`调查-探针nCreateProxy崩溃的根本原因.md` 证实 —— **在 `dlopen` 返回路径上做全量 patch 是架构问题**。
- 本文回答：**设计要改什么、对功能有什么影响**。

---

## 一、当前设计的问题（三个，按严重度）

| # | 问题 | 具体 |
| --- | --- | --- |
| **1** | **同步 + 全量** | `hooked_*dlopen*` 返回后**立刻**调 `patch_newly_loaded_libraries()`：`dl_iterate_phdr` 遍历 **8 000+ 库** + 对命中库各做 `mprotect(RW)/mprotect(R)`（实测 `slots=17` 即 17 次） |
| **2** | **在时序敏感点做重活** | `dlopen` 的返回点被 GPU 初始化（EGL/GLES）、ART 加载 native 库、WebView 加载共享 ⇒ 在那做几百 µs 的重活会打乱调用方初始化（实测 `nCreateProxy` 卡住 → main 线程停 → 崩） |
| **3** | **持锁跨越重活** | 全程持 `g_mutex`，与其它 patch 路径互斥 |

---

## 二、四个候选设计调整

### 方案 A：**跳过图形栈**（最小改动）

```cpp
// hooked_dlopen / hooked_loader_android_dlopen_ext 里
if (is_graphics_load(filename)) {   // egl / GLES / vulkan / adreno / llvm-glnext
    // 直接返回，不触发 patch
} else {
    patch_newly_loaded_libraries();
}
```

| 维度 | 评估 |
| --- | --- |
| 覆盖率影响 | **零** —— 图形栈库本来就 `classify_lib → kGraphicsStack → 永不 patch` |
| 延迟影响 | 零（只是少做了一些"本来也没用"的工作） |
| 风险 | 极低 |
| 局限 | 只解决"图形栈这条路径"；其它时序敏感路径（如 ART 的 native 库加载）仍会被重活影响 |

### 方案 B：**dirty 标志 + 轮询线程统一 patch**（架构）

```cpp
// hook 里只置位
g_patch_dirty.store(true, std::memory_order_release);

// 200ms 轮询线程
if (g_patch_dirty.exchange(false)) patch_newly_loaded_libraries();
```

| 维度 | 评估 |
| --- | --- |
| 覆盖率影响 | **零**（最终都会 patch） |
| **延迟影响** | **新加载的库最多 200 ms 后才被 patch** ⇒ 这 200 ms 内的 I/O **不翻译** |
| 风险 | 低（但引入时序不确定性） |
| 适合 | 对"加载后立刻 I/O"不敏感的库（大多数） |

**关键风险场景**：加固壳/反调试库在 `.init_array` 或 `JNI_OnLoad` 里立刻做路径 I/O ⇒ 200ms 延迟等于没覆盖。

### 方案 C：**增量 —— 只 patch 刚加载的那一个库**（推荐）

```cpp
// hook 里传 filename 给 patch，只处理名字匹配的那一个
patch_only_library(filename);   // 内部仍 dl_iterate_phdr，但只对匹配项做 mprotect
```

**实现要点**：
- `dl_iterate_phdr` 仍要遍历（`~几百 µs`），但**只对匹配 `filename` 的库做 `mprotect`**
- 匹配规则：`filename` 是短名（`libfoo.so`）时，用**尾匹配**（`dlpi_name` 以 `/libfoo.so` 结尾）
- `mprotect` 次数从 **17 → 1~2**，**主要开销消失**

| 维度 | 评估 |
| --- | --- |
| 覆盖率影响 | **零** —— 刚加载的库立刻被 patch |
| **延迟影响** | **≈0**（mprotect 从 17 次降到 1~2 次） |
| 风险 | 低（需要一个"按名字找 base"的实现） |
| 局限 | 仍有 `dl_iterate_phdr` 的遍历成本（几百 µs），但比 mprotect 便宜得多 |

### 方案 D：**异步线程池**

| 维度 | 评估 |
| --- | --- |
| 延迟 | 小（线程调度） |
| 风险 | **中**：`mprotect` 与其它线程竞争、`g_mutex` 顺序、可能引入新的死锁 |
| 结论 | 不建议现在做 |

---

## 三、四方案对比

| 方案 | 覆盖率 | 新库被 patch 的延迟 | 改动量 | 风险 | 解决 `nCreateProxy` 崩溃 |
| --- | --- | --- | --- | --- | --- |
| **A 跳图形栈** | 不变 | 0 | ~15 行 | 极低 | ✅（这条路径） |
| B dirty+轮询 | 不变 | **≤200 ms** | ~30 行 | 低 | ✅ |
| **C 增量** | 不变 | **≈0** | ~60 行 | 低 | ✅（且对所有路径都有效） |
| D 异步 | 不变 | 小 | ~80 行 | **中** | 🟡 |
| A+C 组合 | 不变 | ≈0 | ~75 行 | 低 | ✅✅ |

---

## 四、推荐：**C（增量）+ A（图形栈例外）**

### 为什么 C 是主选

> **问题不是"要不要 patch 新库"，而是"每次 patch 都要重做全量工作"。**
> C 保持"加载完立刻 patch"的语义（延迟 ≈0、覆盖不变），只把**工作量**从"全量"降到"一个"。
> 这比 B（牺牲延迟）和 D（引入并发风险）都更贴合需求。

### 为什么 A 还要保留

C 已经把 mprotect 降到 1~2 次，但 `dl_iterate_phdr` 的遍历仍在。图形栈初始化对时序**极敏感**，
多一层"完全不介入"的保险成本极低（图形栈本来就是 skip）。**A 与 C 不冲突，叠加即可。**

---

## 五、对功能的影响（逐项）

| 能力 | 方案 A | 方案 B | **方案 C（推荐）** |
| --- | --- | --- | --- |
| `System.loadLibrary` 加载的库被 patch | 不变 | **晚 ≤200 ms** | **不变（立即）** |
| `dlopen` 加载的库被 patch | 不变 | **晚 ≤200 ms** | **不变（立即）** |
| 图形栈库 | 不变（永不 patch） | 不变 | 不变 |
| **新库 `.init_array` 里的 I/O** | 不翻译（原本就不翻译） | **不翻译**（延迟期） | 不翻译（原本就不翻译） |
| 新库 `JNI_OnLoad` 及之后的 I/O | ✅ 翻译 | **可能不翻译**（若在 200ms 内） | ✅ 翻译 |
| patch 开销（每次加载） | 全量（仅图形栈省掉） | 全量（但不在调用方线程） | **1~2 次 mprotect** |
| `nCreateProxy` 类崩溃 | 修复 | 修复 | **修复** |
| CPU（轮询线程） | 不变 | +1 个每 200ms 的检查 | 不变 |

**结论：C 对功能零影响，只是把重复劳动去掉；B 会用"延迟"换安全，有真实代价。**

---

## 六、实施要点（C 的坑）

| # | 要点 | 说明 |
| --- | --- | --- |
| 1 | **`filename` 可能是短名** | `dlopen("libfoo.so")` 但 `dlpi_name` 是全路径 ⇒ **尾匹配**（`/libfoo.so` 结尾） |
| 2 | **`filename` 可能是 `nullptr`** | `dlopen(nullptr)` 表示"主程序" ⇒ 跳过（不需要 patch 自己） |
| 3 | **同一库被重复 `dlopen`** | `g_patched_bases` 已去重 ✓ |
| 4 | **`dl_iterate_phdr` 期间不能 patch 正在加载的库** | hook 在 `real_dlopen` **返回后**执行 ⇒ 库已加载完成 ✓ |
| 5 | **`filename` 可能被 `redirect_path` 改写过** | 传**改写后**的实际路径（我们 hook 里已有 `redirect_path(filename)` 的结果） |
| 6 | 保留"全量"入口 | `nativePatchNewlyLoaded` / 轮询仍调全量版（用于兜底与启动首趟） |

---

## 七、一句话

> **设计只需改一处：把 `dlopen` 返回时的"全量 patch"改成"只 patch 刚加载的那一个库"（C），
> 再对图形栈加载完全不介入（A）。**
> **覆盖率与延迟都不变，只是去掉了每次加载都要重做的 17 次 `mprotect` 与 8 000 库遍历 —— 这正是崩溃的放大因素。**
> **不建议用"dirty + 200ms 轮询"（B）替代，它等于用"新库 200ms 内不翻译"换安全，对加固壳/反调试类 guest 是真实损失。**
