# 调研：patch 系统为什么反复全量遍历，以及三次过滤尝试失败在哪（2026-12-03）

- 数据来源：真机 `hook stats`（`passes=19 / late_libs=2 / libs=8546`）、代码 `native-hook.cpp`
- 相关：`计划-patch完成信号与库级同步.md`、`记录-20261203-探针冷热启动差异与patch时机.md`

## 一、机制：为什么"容易"触发全量遍历

```
① hooked_dlopen(filename) → real_dlopen 返回
      → should_request_pass_for(filename) → request_patch_pass()   （只置 dirty，µs 级）
      ↓ 异步线程
② patch_thread_main：等 dirty → 安静窗口 → patch_newly_loaded_libraries()
      → dl_iterate_phdr(install_hooks_callback)     ← **无条件遍历当前全部已加载库**
           libs_scanned += 1（每个库都计）         ← 实测累计 8 546 次
           if (base ∈ g_patched_bases) return 0;    ← 已处理也只是"回调里早退"
           else patch_library_got(...)
```

**两个关键事实**：

1. **`dl_iterate_phdr` 没有"增量"能力** —— 它只能给全量列表；
   `g_patched_bases` 只能在**回调内部**跳过已处理的库，**不能减少回调次数**。
2. **每趟 pass 的成本 = 当前已加载库数 × 每库开销**（`parse_dynamic` 读 ELF + 256MB 窗口校验 +
   若干 `strstr`）。冷启动时这个成本被 page cache 缺失放大一个量级。

**所以"遍历"是固定成本，"新增库"是可变收益**。`late_libs=2` 意味着 19 趟里有 17 趟
是"遍历一遍、什么都没打上"。这就是"容易触发全量遍历"的本质：
**触发条件是 `dlopen`（与"是否需要 patch"无关），执行粒度是"全量"（与"新增了几个"无关）**。

## 二、三次过滤尝试，以及各自失败在哪

| # | 尝试 | 做法 | 结果 | 失败原因 |
| --- | --- | --- | --- | --- |
| 1 | **固定去抖 50ms** | `request_patch_pass` 后 sleep 50ms 再跑 | `passes` 44 → **22**，`merged=4` | 请求**串行到达**（app 逐个 `dlopen`，间隔 >50ms），固定窗口只能合并"同一瞬间"的几次 |
| 2 | **安静窗口**（连续 50ms 无新请求才开跑，上限 300ms） | 循环等 dirty 稳定 | `passes` 21，`merged=0` | 同上：请求本来就不密集，窗口等不到"第二个请求" |
| 3 | **条件请求** `should_request_pass_for(name)` | 用 `classify_lib(name)` 预判"这库要不要 patch" | `passes` 19 | **信息不足**：`dlopen` 的 `filename` 多为**相对名**（`libfoo.so`）或 `nullptr`；`classify_lib` 需要完整路径才能判系统库，相对名会落到"系统库"分支 → 但仍被 `should_process_lib` 的例外（加载监视/诊断/白名单）放行，或因为路径里恰好含 `/data/` 被判 `kPatch` |

### 3.1 为什么第 3 次几乎没效果

```cpp
if (has(name, "/data/app/") || has(name, "/user/") || has(name, "/virtual/")) → kPatch
return {system_libs_enabled ? kPatch : kSkip, kSystemLib};   // ← 相对名与 /data/dalvik-cache 等都落这里
```

- `dlopen("libEGL.so")` → 相对名 → 落最后 → `kSkip` → 不请求 ✓（这条生效了）
- `dlopen("/data/dalvik-cache/.../classes.dex")` → 含 `/data/` 但不含 `/data/app/` → 仍 `kSkip`
- 但探针实测仍有 19 次请求 ⇒ 这 19 次的 `filename` **都满足**前三条之一（app 库绝对路径），
  或 `filename` 为空但走了别的分支

**根因**：**在"库名"这一层过滤，信息天然不足** —— 我们真正想知道的是
"**这个库是否已经被 patch 过**"，而库名给不出这个答案。

### 3.2 三次尝试的共同盲点

三次都在**请求侧**（"要不要跑一趟"）做文章，但：
- 19 次请求里，**每一次都对应一次真实的 `dlopen`**（不是重复请求）
- 真正的浪费不在"请求多"，而在"**每趟要遍历全部库才轮到那 1 个新库**"
- 所以即便把请求压到 1 次，**只要有新库，那一趟仍是全量**

⇒ **瓶颈在遍历侧，不在请求侧。**

## 三、正确的过滤点：拿得到 base 就能精确判断

`dlopen` 返回的是 **handle**，而 bionic 支持：

```c
struct link_map* lm = nullptr;
dlinfo(handle, RTLD_DI_LINKMAP, &lm);   // lm->l_addr = 该库的加载基址
```

于是 `hooked_dlopen` 内可以**立即**判断：

```c
void* h = real_dlopen(name, flags);
if (h) {
    struct link_map* lm = nullptr;
    if (dlinfo(h, RTLD_DI_LINKMAP, &lm) == 0 && lm && lm->l_addr) {
        if (g_patched_bases.count(lm->l_addr)) return h;   // 已 patch → 不请求
        pending.push(lm->l_addr);                          // 新库 → 入队
    }
    request_patch_pass();
}
```

这样：
- **请求数** = "真正的新库数"（不是 `dlopen` 次数）
- 配合 pending 队列，**pass 只处理队列里的库**，不再全量遍历

## 四、两个候选方案与预期

| 方案 | 改动 | 预期效果 | 风险 |
| --- | --- | --- | --- |
| **F1：`dlinfo` + `g_patched_bases` 去重** | 三个 `hooked_*dlopen*` 里加 `dlinfo`，已 patch 则不请求 | `passes` 从 19 降到 ≈**2–3**（真正新增库数） | 低（`dlinfo` 只读） |
| **F2：pending 队列（只 patch 新库）** | 新库 base 入队；pass 只对队列里的 base 做 patch，**不再 `dl_iterate_phdr`** | 单趟成本从 O(1.5 万) 降到 **O(队列长度)**；冷启动延迟大幅下降 | 中（需处理 `dlopen` 之外的加载路径：`android_dlopen_ext` 变体、`__loader_*`、以及 patch 失败重试） |

**F1 是 F2 的前置**：先有"精确的新库集合"，才谈得上"只 patch 新库"。

## 五、与"是不是真的需要请求"的关系

还要注意：`should_request_pass_for` 目前**只在 `filename` 非空时**判断，
`dlopen(NULL)` 直接返回 false ✓。但 `android_dlopen_ext` 的 `filename` 也可能是
`/data/dalvik-cache/...` 这类非 ELF 路径（dex/oat），它们**永远不需要 patch**，
却因为路径里带 `/data/` 而被判 `kPatch` → 触发无意义的 pass。

**可顺手修的过滤**：`classify_lib` 对 `.dex` / `.oat` / `.vdex` / `.apk` 后缀直接 `kSkip`
（它们不是 ELF 共享库，`patch_library_got` 对它们本来就会失败）。

## 六、结论

1. **全量遍历的根因**：`dl_iterate_phdr` 只能全量 + 触发条件与"是否需要 patch"解耦。
2. **三次过滤失败**：都在请求侧做"要不要跑"的判断，而瓶颈是"每趟跑多少"；
   且第 3 次用的"库名"信息不足以回答"是否已 patch"。
3. **正确做法**：`dlinfo` 拿 base → 查 `g_patched_bases` → 精确的新库集合 → 只用队列 patch（F1 → F2）。
4. **顺手可修**：`classify_lib` 对非 ELF 后缀（`.dex/.oat/.vdex/.apk`）直接 skip。
