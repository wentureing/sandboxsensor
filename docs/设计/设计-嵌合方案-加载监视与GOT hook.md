> ⚠️ **已被取代（2026-11-29）**：本文件是 v1，未考虑"patch 晚于该库 `.init_array`"这一时机事实。
> **现行方案见 `设计-嵌合方案v2-联网核实后完善.md`**。本文件保留作演进记录，**勿按它执行**。
# 设计：嵌合方案 —— 低成本"加载监视" + 现有 GOT hook

- 用户方案：**用某种模块低成本监视"任意加载"或某些库加载，然后立即用现有 GOT hook 去 patch 新库。**
- 本文给出该方案的**最小实现**，并说明为什么它比引入 shadowhook 划算得多。

---

## 一、方案骨架

```
┌─ 监视层（新增，成本极低）────────────────────────────┐
│  M1  精准 GOT patch：libart.so 的 android_dlopen_ext    │  ← 覆盖 System.loadLibrary
│  M2  精准 GOT patch：libdl.so 的 __loader_android_dlopen_ext │  ← 覆盖 native 直接 dlopen
│  M3  兜底轮询：200ms（防漏）                              │
└───────────────────────────────┬─────────────────────┘
                                ↓ 「有新库加载了」
┌─ hook 层（完全不变）─────────────────────────────────┐
│  H  patch_library_got(base, name, dynamic)              │  ← 现有 27 符号 × app 库
│     （已实现，含完整的 classify_lib / 图形栈排除 / 白名单）│
└─────────────────────────────────────────────────────┘
```

**核心洞察**：

> **`hooked_android_dlopen_ext` 我们早就写好了**（`native-hook.cpp:1205`，返回后调 `patch_newly_loaded_libraries()`）。
> 它之所以没生效，**不是函数没写，而是"这个符号从没在任何库的 GOT 里被打上槽"** ——
> 因为 `libart.so` 被 `classify_lib` 判为系统库、整体 skip。

⇒ **要补的不是新机制，而是"允许对指定系统库只 patch 指定符号"这一个能力。**

---

## 二、候选监视机制对比

| 方案 | 机制 | 覆盖 `System.loadLibrary` | 覆盖 native `dlopen` | 成本 | 是否违反现有约束 |
| --- | --- | --- | --- | --- | --- |
| **M1（推荐）** | **精准 GOT patch `libart.so` 的 `android_dlopen_ext`** | ✅ | — | **~20 行** | 需"有意识地把 1 个系统库的 1 个符号纳入白名单" |
| **M2（推荐）** | **精准 GOT patch `libdl.so` 的 `__loader_android_dlopen_ext`** | 部分 | ✅ | **~20 行** | 同上（`libdl` 只有 12 个 `__loader_*`，改动面极小） |
| M3（兜底） | 轮询 `dl_iterate_phdr`（200ms） | ❌ 有窗口 | ❌ 有窗口 | ~5 行 | 不违反 |
| 现状 | `hooked_dlopen` 只对 app 库打槽 | ❌ | 部分 | 已有 | — |
| A | Java 层拦 `Runtime.loadLibrary0` | ⚠️ 只能"事后"（`loadLibrary0` 的加载在 native，Java 层拿不到"已完成"时机） | ❌ | ~50 行 | 不违反，但**精度不如 M1** |
| B | inline hook `soinfo::call_constructors`（shadowhook） | ✅ | ✅ | 引入 prebuilt 依赖 | **违反"不做 inline hook"** |

**结论：M1 + M2 + M3 三层组合，用现有 GOT hook 机制即可，无需任何第三方库。**

---

## 三、为什么 M1/M2 能工作（链路核对）

### 3.1 `System.loadLibrary` 的调用链与 PLT 归属

```
Java  System.loadLibrary("x")
  → Runtime.loadLibrary0()                    [libcore]
    → Runtime.nativeLoad()                    [libart.so 的 JNI]
      → android_dlopen_ext()                  [跨库调用，PLT 在 libart.so]
        → __loader_android_dlopen_ext()       [libdl.so 的 PLT，实现是 linker]
```

| 调用边 | 该调用的 GOT 槽在哪 | 我们 patch 了吗 |
| --- | --- | --- |
| `libart.so` → `android_dlopen_ext` | **`libart.so` 的 GOT** | ❌（`libart` 被判系统库，整体 skip） |
| `libdl.so` → `__loader_android_dlopen_ext` | **`libdl.so` 的 GOT** | ❌（同上） |
| app 库 → `dlopen`/`android_dlopen_ext` | app 库的 GOT | ✅（已 patch，这就是现在的 ② 通路） |

⇒ **补上前两条，就能覆盖 `System.loadLibrary` 与 native 直接 `dlopen`。**

### 3.2 为什么"只 patch 一个符号"是安全的

| 担忧 | 事实 |
| --- | --- |
| 会不会破坏 ART？ | 我们只是**替换"库加载完成后的一个回调点"**：`hooked_android_dlopen_ext` 内部 **先 `real_android_dlopen_ext`，拿到 handle 后 `patch_newly_loaded_libraries()`，再原样返回 handle** ⇒ 对 ART 完全透明（签名/返回值/errno 均不变） |
| 会不会像 v141 那样崩？ | v141 崩在 **Java 层语义**（`ErrnoException` 抛错方式），与"native dlopen 回调"无关 |
| CFI 会不会拦？ | **不会**：GOT 是数据，不动代码，不涉 CFI/BTI |
| 性能？ | 每次 `dlopen` 多一次 `patch_newly_loaded_libraries()`；`dlopen` 本身是**极低频**（几十次/启动）⇒ **可忽略** |

### 3.3 M3（轮询兜底）仍需要

`libart` / `libdl` 的 patch 也可能漏（例如 linker 内部的 `__loader_dlopen` 直调），
所以保留 **200ms 轮询**作为兜底（现状是 5s，见 `GuestDiagnosticsRegistration`）。成本可忽略
（`dl_iterate_phdr` 遍历 ~1000 个库约几百 µs，200ms 一次 ⇒ CPU 占用 < 0.2%）。

---

## 四、代码改动量（合计约 60–80 行）

| # | 文件 | 改动 | 行数 |
| --- | --- | --- | --- |
| 1 | `core/hook/src/main/cpp/core/lib_filter.{h,cpp}` | 新增"库+符号"级白名单：`struct LoadMonitorRule { const char* lib; const char* sym; }`，`classify_lib` 返回值增加 `kAllowSymbolOnly`；或更简单：在 `patch_library_got` 里增加"若 lib 命中监控名单，则只 patch 名单内符号" | ~40 |
| 2 | `core/hook/src/main/cpp/native-hook.cpp` | `patch_library_got` 里应用上述规则（在现有 `ns_allow_symbol` 之外增加一条"监控库"分支） | ~15 |
| 3 | `NativeHookBridge.kt` / `LibAllowDefaults.kt` | 新增 `LOAD_MONITOR` 常量（`libart.so → android_dlopen_ext`、`libdl.so → __loader_android_dlopen_ext`），随 `setupLibAllow` 一起下发 | ~15 |
| 4 | `GuestDiagnosticsRegistration.kt` | 定时线程首次等待 5s → **200ms**（保留 +5s/+20s 采样语义） | ~3 |
| 5 | 测试 | `lib_filter` 新增向量：监控库只放行指定符号、其它符号仍 skip | ~30（测试） |
| **合计** | — | — | **生产代码 ~73 行 + 测试 ~30 行** |

**对比引入 shadowhook（方式 A ~120 行 + 2 个 prebuilt `.so` + 依赖冲突风险）**：本方案**零新增依赖**，且**完全复用现有 hook 机制**。

---

## 五、风险与验证顺序

| 步骤 | 动作 | 判据 | 风险 |
| --- | --- | --- | --- |
| **V1** | 先只做 **M3**（轮询 200ms） | 探针 4.3s 窗口 → ~0.2s；`N03–N09` 可能仍红（若通路有问题）或转绿 | **零**（纯 Kotlin） |
| **V2** | 再加 **M2**（`libdl.so` 的 `__loader_android_dlopen_ext`） | `hook-syms.log` 出现 `lib=…/libdl.so syms=[__loader_android_dlopen_ext]`；`System.loadLibrary` 触发的加载能在 +50ms 内被 patch | 低（`libdl` 是薄封装） |
| **V3** | 最后加 **M1**（`libart.so` 的 `android_dlopen_ext`） | 同上；且 app 冷启动无新增崩溃 | 中（`libart` 是 ART 核心，但只 patch 1 个符号） |
| **回退** | 任一步出问题 | 删除 `LOAD_MONITOR` 对应行即可（配置驱动） | 秒级回退 |

**验证手法**（都用已有能力，不需要新工具）：
- `hook-syms.log`：确认 `libart`/`libdl` 里确实打上了那 1 个符号
- `debug-trace.log` 的 `patch syms:` 行
- 探针 `N03–N09`：从红转绿即证明"patch 发生在测试之前"
- 一个 app 在运行期 `System.loadLibrary` 自己的 so → 观察 `hook stats` 的 `applied` 是否在加载后立即增加

---

## 六、与现有约束的关系（明确写入）

| 约束 | 本方案的影响 |
| --- | --- |
| **不做 inline hook** | ✅ 完全遵守（仍是 GOT patch） |
| **不 patch 系统库** | ⚠️ **有意识地放宽为"系统库只 patch 指定符号"**：`libart.so` 仅 `android_dlopen_ext`；`libdl.so` 仅 `__loader_android_dlopen_ext` |
| **图形栈永不 patch** | ✅ 不变（`libart`/`libdl` 不在图形栈） |
| **零新增依赖** | ✅ 不引入 shadowhook/bhook |
| **可回退** | ✅ 配置驱动（删两行即回到现状） |

**这条放宽必须写进设计文档的"偏差登记"**：

> 偏差：对 `libart.so` / `libdl.so` 各打 **1 个符号**的 GOT 槽（不是全量 patch）。
> 必要性：这是覆盖 `System.loadLibrary` 与 native `dlopen` 的**唯一低成本通路**（inline hook 之外的唯一选择）。
> 可观测：`hook-syms.log` 会记录这两个库的符号清单。
> 破坏性：对 ART 透明（函数语义不变，只在加载完成后追加一次 patch）。

---

## 七、一句话结论

> **嵌合方案可行且成本极低：不用 inline hook，也不用第三方库，
> 只需把"系统库一律 skip"放宽为"两个系统库各放行 1 个符号"（`libart.android_dlopen_ext` / `libdl.__loader_android_dlopen_ext`），
> 就能把"加载监视"接到现有的 `patch_newly_loaded_libraries()` 上，再用 200ms 轮询兜底。
> 生产代码约 73 行，零新增依赖，配置驱动可秒级回退。**
