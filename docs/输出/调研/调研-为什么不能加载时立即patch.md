# 调研：为什么 patch 不能在"库加载前/申请加载时"执行，当年卡在哪（2026-12-03）

- 回答两个问题：① 为什么必须等到 `dlopen` 返回后；② B′（异步化）之前的开发卡在什么地方
- 依据：`设计-加载监视的patch时机调整.md`（2026-11-29 选型）、`记录-20261130-加载监视异步化真机验证.md`（崩点迁移）、
  `native-hook.cpp` 现状
- 相关：`调研-patch全量遍历与过滤失败分析.md`、`计划-patch完成信号与库级同步.md`

## 一、物理约束：只能在 `real_dlopen` 返回之后

| 时机 | 能否 patch | 原因 |
| --- | --- | --- |
| **库加载前** | ❌ | 库尚未 `mmap`，**GOT/PLT 槽根本不存在**，没有可写地址 |
| **申请加载时**（`hooked_dlopen` 入口） | ❌ | 同上报，`real_dlopen` 还没调用 |
| **`real_dlopen` 返回后** | ✅ | linker 已完成映射 + **重定位**（`.rela.plt`/`.rela.dyn` 都已填值），GOT 槽有确定的地址与内容 |
| `.init_array` 执行期间 | ⚠️ | 时机上可行，但那是**库自己的构造代码**在跑，此时改它的 GOT 可能被它观察到 |

⇒ 唯一"合法"的窗口是 **`real_dlopen` 返回、控制权交回调用者之前**。
这也是为什么"让 guest 不需要等"只能靠**在这个窗口内完成 patch**，不能更早。

## 二、当年卡在哪：三个卡点，第三个才是真凶

### 卡点 1（2026-11-29）：同步 + 全量 → `nCreateProxy` 崩溃

当时 `hooked_*dlopen*` 返回后**立刻**调 `patch_newly_loaded_libraries()`：
`dl_iterate_phdr` 遍历 **8 000+ 库** + 对命中库各做 `mprotect(RW)/mprotect(R)`（实测 17 次）。

`dlopen` 的返回点被 GPU 初始化（EGL/GLES）、ART 加载 native 库、WebView 加载共享 ——
在那个点做几百 µs 的重活会打乱调用方初始化，实测 **`nCreateProxy` 卡住 → main 线程停 → 崩**。

**当年的诊断是对的**（`设计-加载监视的patch时机调整.md` §一列了三个问题：同步+全量 / 时序敏感点做重活 / 持锁跨重活）。

### 卡点 2（选型）：推荐了 C（增量），但落地的是 B（异步）

当年四个候选与结论：

| 方案 | 做法 | 当年评估 |
| --- | --- | --- |
| A | 图形栈加载不触发 patch | 极低风险，只解决图形栈这一条路径 |
| **B** | dirty 标志 + 轮询线程统一 patch | 延迟 ≤200ms，**文档明确"不建议"** |
| **C（推荐）** | `patch_only_library(filename)`：仍遍历，但只对匹配项 mprotect（17 → 1~2 次） | "覆盖率与延迟都不变，只把工作量从全量降到一个" |
| D | 异步线程池 | 风险中，不建议 |

**文档结论是 A + C**，并写道：

> **不建议用"dirty + 200ms 轮询"（B）替代，它等于用"新库 200ms 内不翻译"换安全，对加固壳/反调试类 guest 是真实损失。**

**但代码最终落地的是 B′（异步化 + A）** —— 现状 `g_patch_dirty` + `patch_thread_main` 就是 B。

**为什么偏离**：C 的"仍要 `dl_iterate_phdr` 遍历（几百 µs）"依然在调用方线程里；
在"已经崩过一次"的心态下，选了看起来更彻底的 B（彻底移出调用方线程），
**代价是延迟 + 全量遍历（只是搬到了后台）**。

### 卡点 3（2026-11-30）：异步化后**仍然崩**，但崩因完全不同

B′ 上线后真机复测：**探针仍崩**，但崩点从"dlopen 返回路径"移到了
**异步线程的 `patch_library_got`**：

```
#00 patch_library_got(...)+1420
#01 install_hooks_callback(...)
#05 patch_newly_loaded_libraries()+96
#06 patch_thread_main()+344      <- 异步线程，不是主线程
x19 = x21 = x27 = 0x9d98；fault = 0x9da0 = 0x9d98 + 8
```

`0x9d98` 是**未重定位的 `d_ptr` 值**（本应是 `base + 0x9d98`）。
也就是说：**这次崩溃跟"在哪个线程/什么时机"无关**，是 `patch_library_got` 把
未重定位的指针当绝对地址用了。

**直到 2026-12-01 用 A 方案修复**（`d_ptr` 归一化 `p < base → p + base` + 256MB 窗口校验），
`unrelocated=0`，崩溃才真正消失。

## 三、所以"卡住"的真实原因

**不是"时机设计走不通"，而是 `patch_library_got` 自身的缺陷（未重定位指针）掩盖了时机问题。**

时间线还原：

| 时间 | 事件 | 当时归因 | 真实情况 |
| --- | --- | --- | --- |
| 11-29 | 同步全量 → `nCreateProxy` 崩 | "在 dlopen 返回路径做重活" | 真（时序问题成立） |
| 11-29 | 设计选 A+C，实现选了 B | — | C 未落地，B 保留了"全量遍历"只是挪到后台 |
| 11-30 | 异步后仍崩 | "崩点迁移" | **假象**：真凶是 `d_ptr` 未重定位 |
| 12-01 | `d_ptr` 归一化修复 | — | 崩溃消失，**但 B 的延迟+全量代价留下了** |

⇒ 如果 11-29 就把 `d_ptr` 问题修掉，**C（增量 + 立即 patch）很可能当时就能成立**。

## 四、现在为什么可以重新尝试"立即 patch"

三个条件同时具备了（11-29 时不具备）：

| 条件 | 状态 |
| --- | --- |
| ① `d_ptr` 未重定位缺陷 | ✅ 已修（2026-12-01，`unrelocated=0`） |
| ② 定位单个库的 base 不需要遍历 | ✅ 可用 `dlinfo(handle, RTLD_DI_LINKMAP, &lm)` → `lm->l_addr`（当年 C 只能"遍历 + 尾匹配"，这是它几百 µs 的来源） |
| ③ 单库 patch 的成本已量化 | ✅ `repatch_loaded_libs()`（按 base 精确 patch 单库）已在生产跑了很久，从未崩过 —— **这是"同步 patch 单库安全"的现成证据** |

于是新方案比当年的 C 更强：

```c
void* h = real_dlopen(name, flags);
if (h) {
    struct link_map* lm = nullptr;
    if (dlinfo(h, RTLD_DI_LINKMAP, &lm) == 0 && lm && lm->l_addr) {
        if (!g_patched_bases.count(lm->l_addr)) {
            patch_library_got(lm->l_addr, lm->l_name, find_dynamic(lm));  // 只这一个库
            g_patched_bases.insert(lm->l_addr);
        }
    }
}
```

- **成本**：解析 1 个库的 `.rela.plt` + 1~2 次 `mprotect` ≈ **几十 µs**（当年 C 是"遍历 8 000 库 ≈ 几百 µs"）
- **覆盖**：该库的**首次调用**就已被翻译（`J26/N07` 这类"冷启动失败"从根上消失）
- **异步线程的新角色**：只做补漏（`android_dlopen_ext` 变体、`__loader_*` 之外的加载路径、patch 失败重试）

## 五、剩下的风险与判据

| 风险 | 判据 / 缓解 |
| --- | --- |
| 仍在 `dlopen` 返回点做工作（几十 µs） | 单库耗时上限：>5ms 记一笔并转异步补漏；对比 `nCreateProxy` 时代（几百 µs × 17 次 mprotect）量级低一个数量级 |
| 图形栈/ART 路径仍敏感 | 保留 A（图形栈不介入）；`libart`/`libdl` 走加载监视单符号，本来就不 patch 全库 |
| `dlinfo` 在 bionic 的可用性 | 需实测确认 `RTLD_DI_LINKMAP` 返回 `l_addr`/`l_name` |
| 回归判据 | 冷启动（卸载重装后首次）跑 `all`：`N07/N09/J26/J27/N11` 应 **全 ok 且不依赖等待**；`late_passes` 应接近 0；`applied/slots` 不变 |

## 六、一句话结论

> **patch 物理上只能在 `dlopen` 返回后执行**；
> **当年不是"时机方案失败"，而是被 `patch_library_got` 的 `d_ptr` 未重定位缺陷误导**，
> 于是在"崩过"的压力下抛弃了更优的 C（增量），退到 B（异步 + 全量）。
> **现在 `d_ptr` 已修 + 有 `dlinfo` 可以 O(1) 定位单库 + `repatch_loaded_libs` 已证明单库同步安全**，
> 三个条件齐备，可以把"立即 patch"重新做起来。
