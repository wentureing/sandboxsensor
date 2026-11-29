# 调查：加载即 hook 的权威实现核对（联网取证，2026-11-29）

- 取证方式：`tools/tmp/proxy-fetch.mjs`（Node 手写 HTTP CONNECT 隧道，绕开 Windows schannel 的
  `SEC_E_NO_CREDENTIALS`）→ 抓取
  [shadowhook 手册](https://github.com/bytedance/android-inline-hook/blob/main/doc/manual.zh-CN.md)（96 550 B）
  与 [bhook README](https://github.com/bytedance/bhook/blob/main/README.md)（6 177 B）。
- 目的：核实"如何做到加载即 hook"，并判断我们的 GOT patch 方案能否达到同等覆盖。

---

## 一、shadowhook 的权威机制（原文取证）

### 1.1 三条直接引文

| 位置 | 原文 |
| --- | --- |
| 手册 L31 | "**自动完成对"新加载 ELF"的 hook 和 intercept**，执行完成后调用可选的回调函数。" |
| 手册 L34 | "支持注册 **linker 调用新加载 ELF 的 `.init` + `.init_array` 和 `.fini` + `.fini_array` 前后的回调函数**。" |
| 手册 L541 | "**自动完成"新加载 ELF"的 hook（仅限"库名+函数名"方式）**，hook 完成后调用可选的回调函数。" |

### 1.2 关键实现机制（手册 L1478–1490 自述）

> "增加这组 API 的原因是：linker 调用 **`soinfo::call_constructors()`** 不一定会真的执行 `.init` 和 `.init_array`，
> 你在代码中调用 `dlopen("libc.so");` 也会导致 linker 对 `libc.so` 的 `soinfo` 调用 `soinfo::call_constructors()`……
> **shadowhook 自身也需要使用这项功能（当 hook 或 intercept 一个还未加载到内存中的 ELF 时，shadowhook 会记录这个任务，
> 之后 linker 加载这个 ELF 时，在执行 `.init` 和 `.init_array` 之前，需要完成 hook 或 intercept）**。"

**⇒ 权威机制是：inline hook linker 的 `soinfo::call_constructors()`，在目标 ELF 的构造函数执行**之前**完成 hook。**
这是"加载即 hook"唯一能覆盖**所有**加载路径的做法 —— 因为 linker 是任何 `dlopen` / `System.loadLibrary` 的必经之路。

### 1.3 附带能力

- `shadowhook_hook_sym_name`（"库名+函数名"）**天然支持"库还没加载"时先登记**，加载后自动生效。
- 还提供 "注册 `.init`/`.init_array` 前后回调" 的 API（`shadowhook_dl_info_t`）。

---

## 二、bhook 的定位（原文取证）

README 前几行：

> "**ByteHook is an Android PLT hook library.**"
> "……If you need an Android inline hook library, try **shadowhook**."

⇒ **bhook = PLT hook 库**；**shadowhook = inline hook 库**。二者是同一团队的两条路线。
（bhook 是否有独立的"Dynamic Library Monitoring"章节，本次只取到 README，**未逐字核实其监控实现**；
但从"PLT hook 库"的定位可推断：它只能 hook **linker 导出的 `__loader_*` 符号**，不能 hook linker 内部函数。）

---

## 三、三方能力对比（含本次取证）

| 维度 | **shadowhook** | **bhook** | **我们（GOT patch）** |
| --- | --- | --- | --- |
| hook 方式 | **inline hook** | PLT hook | PLT（GOT）patch |
| 感知新库的机制 | **hook linker `soinfo::call_constructors()`** | hook linker 导出符号（`__loader_*`）*待核实* | `dl_iterate_phdr`（首趟）+ `hooked_dlopen/android_dlopen_ext`（**仅经 PLT 的调用**） |
| 覆盖 `System.loadLibrary` | ✅（linker 必经） | 🟡（取决于是否 hook 到 `__loader_android_dlopen_ext`） | ❌（`libart.so` 内部直调，且 `libart` 被我们 skip） |
| 覆盖"库未加载时先登记" | ✅（`hook_sym_name`） | 待核实 | ❌（只有首趟/触发时扫描） |
| 本项目约束 | ❌ **违反"不做 inline hook"** | 🟡 需引入第三方库 | ✅ 现有 |

---

## 四、我们的物理限制（本轮确定的结论）

> **纯 GOT patch 方案只能拦截"经过某个被 patch 库的 PLT"的调用。**
> `System.loadLibrary` → `Runtime.nativeLoad`（**`libart.so` 内部**）→ linker。
> 而 `libart.so` 的路径是 `/apex/com.android.art/lib64/libart.so`，**不含 `/data/app/`、`/data/user/`、`/virtual/`**
> ⇒ 被 `classify_lib` 判为系统库 ⇒ **从不 patch** ⇒ 我们 hook 的 `android_dlopen_ext` 看不到这次加载。

**要在纯 PLT 方案下覆盖 `System.loadLibrary`，必须打破至少一条约束**：

| 选择 | 打破哪条约束 | 风险 |
| --- | --- | --- |
| A. patch `libart.so` 的 GOT（`android_dlopen_ext`） | "系统库不 patch" | 高（`libart` 是 ART 核心，历史教训：改它容易崩） |
| B. patch `libdl.so` 的 GOT（`__loader_android_dlopen_ext`） | "系统库不 patch" | 中（`libdl` 是薄封装，改动面小） |
| C. inline hook linker（shadowhook 路线） | "不做 inline hook" | 高（跨版本适配） |
| D. **Java 层拦 `Runtime.loadLibrary0`** | 不打破 native 约束 | **低**（但依赖 ART 方法签名） |
| E. 轮询（现状）+ 缩短间隔 | 不打破任何约束 | 有窗口（可压到 ~200ms） |

---

## 五、最终建议（修订版，含本次取证）

| 优先级 | 动作 | 依据 | 代价 |
| --- | --- | --- | --- |
| **P1** | **缩短轮询间隔到 200ms + 事件驱动**（`ContentProvider.onCreate` / `Application.onCreate` 各补一次 `patchNewlyLoaded()`） | 不打破任何约束；把探针 4.3s 窗口压到 ~0.2s | 0.2 人日 |
| **P2** | **Java 层拦 `Runtime.loadLibrary0`** → 返回后立即 `patchNewlyLoaded()` | shadowhook 证明"库未加载先登记"是正解；Java 层也能做到"提前登记" | 0.5 人日 |
| **P3** | 评估 **patch `libdl.so` 的 `__loader_android_dlopen_ext`**（方案 B） | 比 patch `libart` 风险小得多；`libdl` 只有 12 个 `__loader_*` 符号（本机已实测） | 1 人日 + 需决策放宽约束 |
| **不做** | 引入 shadowhook（inline hook） | 与项目既有约束冲突 | — |
| **不做** | 引入 bhook（PLT hook 库） | 它的能力 ≈ 我们现有 + 更好的库监控；但引入第三方库违背"充分利用上游/最小依赖"取向 | — |

**一句话**：

> **权威的"加载即 hook"= inline hook linker 的 `soinfo::call_constructors()`（shadowhook 的做法）。
> 我们不做 inline hook，所以只能选"轮询 + Java 层拦截"这条组合，
> 或者**有意识地**把 `libdl.so` 纳入"可 patch 的系统库"白名单（比 `libart` 安全得多）。**
