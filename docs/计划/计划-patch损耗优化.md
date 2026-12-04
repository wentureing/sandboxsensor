# 计划：减少 patch 损耗（dlinfo 精确去重 + 单库同步 patch）（2026-12-03）

- 状态：**方案就绪，未编码**
- 基线：容器 `pre-dlinfo-20261203` = **`f242ab8`**；主仓库 = **`0741767`**
- 依据：`调研-patch全量遍历与过滤失败分析.md`、`调研-为什么不能加载时立即patch.md`、
  `记录-20261203-探针冷热启动差异与patch时机.md`
- 取代关系：本方案**合并并取代** `计划-patch完成信号与库级同步.md` 的「批 1（进度文件）+ 批 2（路 A 单库同步）」

## 一、要解决的三个问题（同一条根因）

| # | 现象 | 量化 |
| --- | --- | --- |
| **P1** | pass 次数远多于真实需求 | `late_passes=19~34`，而 `late_libs_added` 只有 **2~3** ⇒ **85~93% 的空跑** |
| **P2** | 每趟都是全量遍历 | 单趟遍历 8 546~19 207 个库（`libs_scanned`），冷启动每库还要读 ELF |
| **P3** | 冷启动时 patch 太晚 | 同一 APK/实例/配置：冷启动 `J26/J27/N11` **fail**、`N07/N09` **skip**；热启动全 **ok** |

**共同根因**：patch 是"**异步 + 全量**"模型 —— 触发（`dlopen`）与执行（遍历全部库）解耦，
且"是否已 patch"只能靠"库名"猜（信息不足）。

## 二、目标指标

| 指标 | 现状（冷） | 目标 | 判据方式 |
| --- | --- | --- | --- |
| `late_passes` | 19~34 | **≤3** | `hook stats` |
| `late_libs_added` | 2~3 | 2~3（**不变**） | 同上（说明没漏） |
| `libs_scanned`（累计回调） | 8 546~19 207 | **降一个数量级** | 同上 |
| `applied` / `slots` | 2 / 17 | **不变** | 同上 |
| **冷启动** `J26/J27/N11` | fail | **ok 且不依赖等待** | 卸载重装后首跑 `all` |
| **冷启动** `N07/N09` | skip | **ok** | 同上 |
| 单库 patch 耗时 | — | **< 5 ms**（超限记一笔并转异步） | 新增计数器 `patch_slow_libs` |

## 三、方案分层（四步，每步独立可回退）

### F1：`dlinfo` 精确定位 + `g_patched_bases` 去重【核心】

**改动**：三个 `hooked_*dlopen*` 入口，在 `real_*` 返回后：

```c
void* h = real_dlopen(name, flags);
if (h != nullptr) {
    struct link_map* lm = nullptr;
    if (dlinfo(h, RTLD_DI_LINKMAP, &lm) == 0 && lm != nullptr && lm->l_addr != 0) {
        const uintptr_t base = reinterpret_cast<uintptr_t>(lm->l_addr);
        if (!already_patched(base)) {   // g_patched_bases.count(base) == 0
            patch_one_library(base, lm->l_name);   // 走 F2 的同步单库路径
        }
        // 已 patch → 什么都不做（**不请求 pass**）
    } else {
        request_patch_pass();           // dlinfo 失败 → 退回异步兜底
    }
}
```

**收益**：请求数 = **真实新增库数**（`late_libs_added` 同量级），P1 直接解决。
**判据**：`late_passes ≤ 3`；`applied/slots` 不变。

**风险**：
| 风险 | 缓解 |
| --- | --- |
| bionic 的 `RTLD_DI_LINKMAP` 行为差异 | 先写一个最小验证（在 `hooked_dlopen` 里对 `libprobe.so` 打印 `lm->l_addr/l_name`，确认与 `dl_iterate_phdr` 的 `dlpi_addr` 一致） |
| `lm->l_name` 可能为空（主程序） | `base == 0` 或 `name[0] == '\0'` → 跳过 |
| `dlinfo` 在某些 linker 版本不可用 | 失败即退回 `request_patch_pass()`（行为等同现状，不倒退） |

### F2：单库同步 patch（消除冷启动延迟）

**改动**：新增 `patch_one_library(base, name)`：
1. 从 `link_map` 取 `PT_DYNAMIC`（或复用 `parse_dynamic`）
2. 走与 `patch_library_got` 相同的过滤链（`classify_lib` → `should_process_lib` → `should_patch_reloc`）
3. 打上后 `g_patched_bases.insert(base)`
4. **测量耗时**，>5 ms 记 `patch_slow_libs++` 并**改投异步队列**（不阻塞 `dlopen` 返回）

**收益**：库的**首次调用**即被翻译（P3 的根治）。
**成本**：解析 1 个库 + 1~2 次 `mprotect` ≈ **几十 µs**（当年 C 方案是"遍历 8 000 库 ≈ 几百 µs"）。

**为什么现在可以**（11-29 时不行）：
| 条件 | 状态 |
| --- | --- |
| `d_ptr` 未重定位缺陷 | ✅ 已修（2026-12-01，`unrelocated=0`） |
| 定位单库不需要遍历 | ✅ `dlinfo` 直接给 `l_addr` |
| 单库同步 patch 已证安全 | ✅ `repatch_loaded_libs()` 一直这么干，从未崩 |

**判据**：冷启动 `all` 中 `J26/J27/N11/N07/N09` **全 ok**；`late_passes` 接近 0。
**回退**：`g_sync_patch_enabled`（常量或编译开关）置 false → 回到纯异步。

### F3：非 ELF 后缀直接 skip

**改动**：`classify_lib`（`core/lib_filter.cpp`）对 `.dex` / `.oat` / `.vdex` / `.apk` / `.art` 后缀返回 `kSkip`。

**理由**：这些不是 ELF 共享库，`patch_library_got` 对它们本来就失败；
但路径里常带 `/data/`（如 `/data/dalvik-cache/...`），当前会被判 `kPatch` → 触发无意义的 pass。

**判据**：`lib_filter_test` 新增 4 个向量；真机 `passes` 进一步下降。
**风险**：低（纯过滤，且这些库本来 patch 不上）。

### F4：异步线程降级为"补漏"

**改动**：`request_patch_pass` 只在以下情况调用：
1. `dlinfo` 失败
2. 单库 patch 耗时超限（转异步）
3. `nativePatchNewlyLoaded`（Kotlin 主动补一趟）
4. 启动首趟（`nativeInit` 里的全量，保留 —— 那时还没有 `dlopen`）

**收益**：`late_passes` ≈ 0（只剩补漏）。

## 四、实施顺序与验证矩阵

| 步 | 内容 | 编译 | 真机判据 | 回退 |
| --- | --- | --- | --- | --- |
| **0** | `dlinfo` 可行性验证（只加一行日志，不改逻辑） | container-build | `hook-syms.log` 里出现 `dlinfo ok base=0x… name=…`，且 base 与 `dl_iterate_phdr` 的 `dlpi_addr` 一致 | 删日志 |
| **1** | F1（去重）+ F4（异步降级） | container-build | `late_passes ≤ 3`、`applied/slots` 不变、`all` 106 项与基线逐项一致 | `revert` |
| **2** | F2（单库同步） | container-build | **冷启动**（卸载重装后首跑）`J26/J27/N11/N07/N09` 全 ok；`patch_slow_libs = 0` | 开关置 false |
| **3** | F3（后缀 skip） | container-build + module-test | `lib_filter_test` 4 新向量绿；`passes` 不上升 | `revert` |

**每步都必须过的门禁**：
`paren-check` / `check-jni-contract` / `check-hook-tables` / `cpp-core-test` / 真机 `all` 与 `probe-reports/status-20261203` 逐项一致（或按预期改善）。

## 五、预期的连锁收益

| 问题 | 是否被本方案解决 |
| --- | --- |
| `H8.patch_passes` fail（`passes=19`） | ✅ 应转 ok（阈值 ≤8 已满足） |
| 冷启动 `J26/J27/N11` fail | ✅ F2 解决 |
| 冷启动 `N07/N09` skip | ✅ F2 解决（探针不再需要等） |
| "patch 完成信号"需求 | ✅ 不再需要（F2 让 guest 不用等）；进度文件可降级为纯观测 |
| G3（`libjavacore`）验证受阻 | ✅ 变容易：单库同步后，`libjavacore` 的 patch 时机可控，A/B 更干净 |
| 冷/热启动结果不一致 | ✅ 消除（patch 不再依赖 IO 时序） |

## 六、明确不做

| 不做 | 理由 |
| --- | --- |
| pending 队列 + 只 patch 队列表（完整 F2 版） | F1+F2 已能覆盖主路径；队列需处理"`dl_iterate_phdr` 之外的加载路径"（`__loader_*` 变体、patch 失败重试），复杂度不值得 |
| 去掉启动首趟全量 | `nativeInit` 时还没有 `dlopen`，那趟是必要的 |
| 改动 `patch_library_got` 的过滤链 | 本方案只改"何时/对谁"调它，不改"怎么 patch" |
| 引入 C++20 modules / 重构 seccomp | 与本目标无关 |

## 七、与既有文档的关系

| 文档 | 关系 |
| --- | --- |
| `计划-patch完成信号与库级同步.md` | **被本方案取代**（其批 2 就是本方案的 F2；批 1 的进度文件降级为可选观测） |
| `调研-patch全量遍历与过滤失败分析.md` | 本方案的依据（F1 的来源） |
| `调研-为什么不能加载时立即patch.md` | 本方案的可行性论证（三个条件） |
| `记录-20261203-探针冷热启动差异与patch时机.md` | 本方案要消除的现象 |
