# 设计补：只 patch 刚加载的库怎么做 / 全量入口是什么（2026-11-29）

承 `设计-加载监视的patch时机调整.md`。本文回答两个具体问题，并**修正推荐方案**。

---

## 一、"只 patch 刚加载的那个库"技术上怎么做

### 1.1 先给结论：**bionic 上做不到 O(1)**

| 常规做法（glibc 有） | bionic（Android）实况 |
| --- | --- |
| `dlinfo(handle, RTLD_DI_LINKMAP, &lm)` → `lm->l_addr` | ❌ **`libdl.so` 里没有 `dlinfo`**（实测：符号表无 `dlinfo`、无 `RTLD_DI_LINKMAP`） |
| `dladdr1` | ❌ 也没有 |
| `(soinfo*)handle` 直接读内部字段 | 🟡 能拿到 base，但依赖 bionic 私有 `soinfo` 布局（每个 Android 版本会变） |
| `dl_iterate_phdr` 找 base | ✅ 唯一公开途径（O(n) 遍历） |

**实测命令**（设备 `libdl.so`，17 992 B）：
```
dlinfo              → 无
RTLD_DI_LINKMAP     → 无
dladdr1             → 无
dl_iterate_phdr     → 有
```

### 1.2 三种可行做法（按风险从低到高）

#### 做法 ①：`dl_iterate_phdr` + `g_patched_bases` 过滤（**推荐**）

**关键点：不靠名字匹配，靠"是否已 patch 过"过滤。**

```cpp
// 只对"还没 patch 过"的库做重活；已 patch 的直接返回
static int patch_unpatched_cb(struct dl_phdr_info* info, size_t, void* data) {
    if (info->dlpi_name == nullptr || info->dlpi_addr == 0) return 0;
    // ★ 核心：绝大多数库在这里被跳过
    if (g_patched_bases.count(info->dlpi_addr) != 0) return 0;
    // 只有新增的库才会走到这里
    const ElfW(Dyn)* dyn = find_dynamic(info);
    if (dyn != nullptr) patch_library_got(info->dlpi_addr, info->dlpi_name, dyn);
    return 0;
}
```

| 维度 | 值 |
| --- | --- |
| **正确性** | ✅ 天然正确：`g_patched_bases` 保证不重复、不漏新 |
| **避开名字匹配的坑** | ✅ 完全不需要 `filename`（短名/全路径/`nullptr` 问题全部消失） |
| **`mprotect` 次数** | **17 → 1~2**（只有新库） |
| **遍历成本** | ❌ **仍是 O(n)**：8 000 个 `soinfo` 节点，每次回调一次 |
| 风险 | 低 |

**❗️ 但这个"仍然遍历 8000 次"很可能不足以解决崩溃** —— 见 §三的实测推断。

#### 做法 ②：`(soinfo*)handle` 读 base（快但脆）

```cpp
// bionic 的 dlopen 返回的就是 soinfo*
struct soinfo_layout_15 { /* 需要逐版本确认偏移 */ };
```

| 维度 | 值 |
| --- | --- |
| 成本 | **O(1)**，零遍历 |
| 风险 | **高**：依赖私有布局；Android 大版本变更即失效；需要"读前校验"（`is_address_readable` + 特征值） |
| 结论 | **不建议**（本项目已因这种依赖踩过坑） |

#### 做法 ③：`dlsym(handle, 某符号)` + `dladdr` 反查 base（绕路）

```cpp
void* sym = dlsym(handle, "open");      // 需要库里有已知符号
Dl_info di; dladdr(sym, &di);           // di.dli_fbase = base
```

| 维度 | 值 |
| --- | --- |
| 成本 | 2 次 API + 1 次反查（`dladdr` 内部也是遍历） |
| 局限 | 库里**必须有已知符号**；`dlsym` 本身可能被别的 hook 干扰 |
| 结论 | 比 ① 更复杂且没省下遍历，**不采用** |

**采用 ①。**

---

## 二、"仍需保留全量入口"是什么方案

### 2.1 三条触发路径，同一个函数

```cpp
static void patch_newly_loaded_libraries();   // 全量：遍历所有库，对未 patch 的做 patch
```

| # | 触发者 | 时机 | 为什么要全量 |
| --- | --- | --- | --- |
| **1** | `nativeInit`（首趟） | guest 进程 `Application.onCreate` | 此时**所有**库都未 patch，没有"刚加载的那个"概念，必须全量建立基线 |
| **2** | `nativePatchNewlyLoaded`（JNI） | Kotlin 主动调（bind 后、探针等 patch 完成、诊断） | 调用方需要"现在就把该 patch 的全部 patch 掉"，不依赖任何事件 |
| **3** | 轮询线程（200ms 自适应） | bind 后持续 | **兜底**：`dlsym` 直调、raw syscall、未经 `libart`/`libdl` 的加载路径，hook 完全看不到 |

**三者共用同一份实现**（做法 ① 的 `patch_unpatched_cb`），只是**触发时机不同**：

```
nativeInit ────────────┐
nativePatchNewlyLoaded ─┼──► patch_newly_loaded_libraries() ──► patch_unpatched_cb（只处理未 patch 的）
轮询（200ms）───────────┘
```

### 2.2 关键设计点：**"全量"和"增量"其实是同一个函数**

因为 `patch_unpatched_cb` 本来就跳过已 patch 的库：

| 场景 | 效果 |
| --- | --- |
| 首次调用（所有库未 patch） | **等价于"全量"** |
| `dlopen` 后调用（只有 1 个新库） | **等价于"增量"** |

⇒ **不需要维护两个函数**。真正要决定的只有"**谁来调用它**"和"**在哪个线程调用**"。

---

## 三、修正推荐：**不是 C，而是 B′（dirty 标志 + 条件变量唤醒专用线程）**

### 3.1 为什么做法 ① 可能还不够

| 开销项 | 当前（全量） | 做法 ①（跳过已 patch） |
| --- | --- | --- |
| `dl_iterate_phdr` 遍历 8 000 库 | 有 | **仍有（O(n)）** |
| `mprotect` | **17 次** | 1~2 次 |
| 持 `g_mutex` | 有 | 有 |

**`mprotect` 确实降了 90%+，但遍历 8 000 个 `soinfo` 本身在 bionic 里也要几百 µs ~ 1 ms**
（`dl_iterate_phdr` 会快照 link_map 链表，每个库回调一次）。

而 `nCreateProxy` 崩溃的现场是 **main 线程停在 GPU 初始化** —— 即便只多 1 ms，也可能仍在敏感窗口内。

**⇒ 只要还"在 `dlopen` 返回的调用方线程上遍历 8 000 库"，就仍然有风险。**

### 3.2 B′ 方案（推荐）

```cpp
// hook 里：只做两件事，成本恒定
g_patch_dirty.store(true, std::memory_order_release);
patch_thread_wake();                // pthread_cond_signal，~µs

// 专用线程（与轮询线程合并）
for (;;) {
    wait_for(dirty || 200ms);
    if (g_patch_dirty.exchange(false)) patch_newly_loaded_libraries();
}
```

| 维度 | 值 |
| --- | --- |
| hook 内成本 | **一个原子写 + 一次 `pthread_cond_signal`**（µs 级，可忽略） |
| 新库被 patch 的延迟 | **~1 ms**（线程唤醒+调度），**不是 200 ms** |
| 覆盖率 | **不变**（最终都会 patch） |
| 遍历发生在哪 | **专用线程**，与 GPU/ART 初始化线程**无交集** |
| 风险 | 低（仅需保证专用线程不在持有 `g_mutex` 时等待） |

**关键区别**（与之前的 B 方案）：

| | B（原版：纯轮询） | **B′（dirty + 唤醒）** |
| --- | --- | --- |
| 延迟 | **≤200 ms** | **~1 ms** |
| 对加固壳 `.init_array`/`JNI_OnLoad` 的 I/O | ❌ 覆盖不到 | ✅ 基本能覆盖（1 ms 窗口，通常够） |

### 3.3 三个方案最终对比

| 方案 | hook 内做的事 | 新库延迟 | 解决崩溃的确定性 | 对功能影响 |
| --- | --- | --- | --- | --- |
| 当前（全量） | 遍历 8000 + 17 mprotect | 0 | ❌ 崩 | — |
| 做法 ①（跳过已 patch） | 遍历 8000 + 1~2 mprotect | 0 | 🟡 **可能仍崩** | 无 |
| **B′（dirty + 唤醒）** | **原子写 + signal** | **~1 ms** | ✅ **确定** | **≈无** |
| 原 B（纯 200ms 轮询） | 原子写 | ≤200 ms | ✅ | ❌ 200ms 内不翻译 |

**推荐：B′（主）+ 图形栈例外（保险）**；做法 ① 作为 B′ 线程内部的实现（它本来就在做"跳过已 patch"）。

**即：三者并不互斥，正确的组合是**

```
hook 内：dirty=true + signal（B′ 的入口，µs 级）
专用线程：dl_iterate_phdr + 跳过已 patch（做法 ① 的实现）
额外保险：图形栈加载不置 dirty（A）
```

---

## 四、对功能的影响（一句话）

> **B′ 把"新库被 patch 的延迟"从 0 变成 ~1 ms —— 这是唯一的功能性代价。**
> 对绝大多数场景（库加载后要经过初始化、反射、首次调用才开始用文件）**1 ms 完全无感**；
> 唯一理论盲区是"库在自己的第一个函数里立刻做路径 I/O 且要求翻译"，实际概率极低。
>
> **而它换来的是：`dlopen` 返回路径上不再有任何遍历/`mprotect`/持锁 —— 时序敏感点彻底干净。**

---

## 五、实施清单（修完后）

| # | 文件 | 改动 | 行数 |
| --- | --- | --- | --- |
| 1 | `native-hook.cpp` | 加 `g_patch_dirty` + `pthread_cond_t` + 唤醒/等待 | ~40 |
| 2 | `native-hook.cpp` | `hooked_dlopen` / `hooked_android_dlopen_ext` / `hooked_loader_android_dlopen_ext` 改为 `dirty + signal` | ~15 |
| 3 | `native-hook.cpp` | `patch_unpatched_cb` 跳过 `g_patched_bases` 命中的库（做法 ①） | ~10 |
| 4 | `native-hook.cpp` | 图形栈加载（egl/GLES/vulkan/adreno/llvm-glnext）**不置 dirty** | ~15 |
| 5 | `GuestDiagnosticsRegistration.kt` | 轮询线程改为"等待 dirty 或超时"（复用现有线程） | ~20 |
| | **合计** | | **~100 行** |

**顺带必须做的（探针侧）**：`UiProbe.run()` 从 `onCreate` 移到 `onWindowFocusChanged` + `runCatching`（~10 行）——
否则探针仍然跑不完，看不到 `N03–N09` / `X1` / `X2` 的结果。
