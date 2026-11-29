# 设计：引入 shadowhook（inline hook）与现有路线的差异、改动量、兼容性代价

- 触发问题：如果引入 shadowhook 负责 inline hook，和现在的技术路线什么区别？代码改动多少？为什么版本兼容更差？
- 取证：shadowhook 手册（本次联网抓取 96 550 B，原文引用带行号）。

---

## 一、技术路线的本质区别

| 维度 | **我们：GOT/PLT patch** | **shadowhook：inline hook** |
| --- | --- | --- |
| 改的是什么 | **GOT 表项（数据，8 字节指针）** | **函数入口的指令字节**（写成跳转/trampoline） |
| 能拦到哪些调用 | **只拦"经过被 patch 库的 PLT"的调用** | **拦所有调用**（含未 patch 库里的内部直调） |
| 能 hook 的目标 | 只能 hook **导出符号**的 PLT 槽 | 可 hook **任意函数**（含未导出的内部函数、linker 内部） |
| 需要的目标信息 | 目标库的 `.rela.plt`/`.rela.dyn` | 目标函数**地址**（符号名或地址） |
| 可逆性 | 改回指针即可 | 需恢复原始指令字节，并处理"正在执行该指令的线程" |
| 是否碰代码页 | 否 | 是（要 `mprotect` 代码页为可写） |
| 受 CFI/BTI/PAC 影响 | **不受**（只改数据） | **受影响**（官方手册 L36 明确"在代理函数中兼容 CFI unwind 和 FP unwind" ⇒ 需要专门处理） |
| 受 ART JIT/AOT 影响 | 不受 | 若目标是编译后的代码，需处理代码缓存 |
| 单次调用开销 | **≈0**（CPU 直接 `blr` 到我们的函数） | **+10~50 ns**（trampoline 保存/恢复寄存器） |
| 多 SDK 冲突 | 低（同一 GOT 槽被多放 hook 会互相覆盖，可检测） | **中高**（手册 L230："同一个地址可能被多个 SDK 多次 hook……彼此不知道对方 hook 了哪些函数"） |

**一句话**：我们是"只改数据、只覆盖 PLT 通路"的**轻量方案**；inline hook 是"改代码、覆盖所有通路"的**重方案**。

---

## 二、兼容性：**修正"更差"的说法**

### 2.1 官方支持范围（手册 L18–27，原文）

> "**Android `4.1` - `17 QPR1 Beta 4`**"
> "支持 armeabi-v7a 和 arm64-v8a。支持 Android `4.1` - `17`（API level `16` - `37`）。"

**⇒ shadowhook 的 Android 版本覆盖（4.1–17）比我们的（只在 Android 15 实测）宽得多。**
所以"引入 shadowhook ⇒ 版本兼容更差"这个说法**不准确**。

### 2.2 真正的兼容性代价在哪

| 代价 | 依据 | 说明 |
| --- | --- | --- |
| **仅 arm32/arm64** | 手册 L1890："shadowhook 不支持 x86 和 x86_64 指令集，也不支持在 Houdini 环境中使用" | 我们的 GOT patch 是**架构无关**的（只解析 ELF），在 x86 模拟器上也能工作 |
| **依赖 linker 内部符号** | 手册 L1584 错误码 35："Linker with an unsupported architecture" | 它感知新库靠 hook `soinfo::call_constructors()`（linker 内部 C++ 符号）⇒ **每个 Android 版本 linker 变了就要维护方适配**。这不是"更差"，而是"**我们把适配责任交给了第三方**" |
| **依赖指令集编码** | 手册 L1583 错误码 34："发现 shadowhook 不支持目标指令的指令集" | trampoline 要按 ABI 写（arm64 的 `B` 偏移范围、Thumb 的 `B.W`） |
| **CFI/代码页保护** | 手册 L36 + Android 14+ CFI / 15+ `mseal` | inline hook 要改代码页；GOT patch 不涉及 |
| **依赖冲突** | 手册 L124："可能会导致 APP 使用错误版本的 shadowhook" | 引入 prebuilt `.so` + `packagingOptions` 去重，多 SDK 同时用同一库时容易版本打架 |
| **多 SDK 互踩** | 手册 L230 | 同一函数被多个 SDK hook，行为叠加不可预期 |

### 2.3 结论

> **"版本兼容更差"应修正为"兼容性依赖从我们转到第三方，且覆盖面收窄（仅 arm）"。**
> 好处：Android 4.1–17 由维护方保证，比我们只测过一个版本强。
> 代价：**架构收窄到 arm**、**版本适配权不在我们手里**、**与其它 SDK 的 hook 冲突面变大**。

---

## 三、代码改动量（两种引入方式，差别巨大）

### 方式 A：**只用它的"新加载 ELF 通知"能力**（保留现有 GOT patch）

| 项 | 改动 | 量 |
| --- | --- | --- |
| 依赖引入 | `find_package(shadowhook REQUIRED CONFIG)` + `abiFilters('armeabi-v7a','arm64-v8a')` + `packagingOptions` 去重 | ~30 行 |
| 初始化 | `ShadowHook.init(ShadowHook.Mode.SHARED)` + `setDebuggable(false)` | ~20 行 |
| 加载回调 | 注册 `.init`/`.init_array` **之前的回调** → 回调里调 `patchNewlyLoaded()` | ~50 行 |
| 诊断 | `hook stats` 增加"shadowhook 通知次数" | ~20 行 |
| **合计** | — | **~120 行** |

**评价**：为一个"加载通知"引入一整套 inline hook 库 + 两个 ABI 的 prebuilt `.so`（体积 + 依赖风险），
**性价比低** —— 因为"通知"这件事用 **Java 层拦 `Runtime.loadLibrary0`** 也能做，且 0 依赖。

### 方式 B：**用它替代 GOT patch 做路径翻译**

| 项 | 改动 | 量 |
| --- | --- | --- |
| 删除/替换 `patch_got_entry` + `patch_library_got` + `install_hooks_callback` + `repatch_loaded_libs` | 全部换成 `shadowhook_hook_sym_name(lib, sym, proxy, &orig)` | **-700 / +300 行** |
| 27 个符号 × N 个库的注册矩阵 | 我们是"按库打槽"，shadowhook 是"按 库+符号 注册" ⇒ **组合爆炸**（81 库 × 27 符号） | 需引入注册裁剪策略 |
| 诊断体系 | `applied/slots/skipped_*` 语义全部重定义 | ~150 行 |
| `hook-syms.log` / `libcTrace` | 适配 | ~80 行 |
| 全量回归 | 所有 hook 行为（路径翻译、WebView、图形栈排除、G3 白名单） | **大** |
| **合计** | — | **核心 ~600 行 + 大规模回归** |

**评价**：**不划算**。而且**性能更差**：GOT patch 调用开销 ≈0，inline hook 每次 +10–50 ns；
我们的 `open/stat` 在 via 冷启动就有 500+ 次 ⇒ 累计多出 5–25 µs，虽可接受但纯属倒退。

---

## 四、推荐结论

| 方案 | 结论 |
| --- | --- |
| **方式 B（替代 GOT patch）** | ❌ **不做**。改动大（~600 行 + 大规模回归）、性能倒退、架构收窄 |
| **方式 A（只借"加载通知"）** | 🟡 **不推荐**。~120 行 + 引入 prebuilt `.so` 与依赖冲突风险；**同样的事 Java 层 0 依赖就能做** |
| **Java 层拦 `Runtime.loadLibrary0`** | ✅ **推荐**（P2，0.5 人日）。0 依赖、不动 native、覆盖 `System.loadLibrary` |
| **P1：轮询 5s → 200ms + 事件驱动** | ✅ **推荐**（0.2 人日）。纯 Kotlin，立刻消掉探针 4.3s 窗口 |

### 4.1 一句话

> **引入 shadowhook 解决不了我们的核心问题（`System.loadLibrary` 的加载通知），
> 却会带来"架构收窄到 arm + 依赖第三方 prebuilt + 与其它 SDK 冲突"的新成本。
> 我们真正缺的那 4.3 秒，用 `Java 层拦 loadLibrary0` + `缩短轮询` 就能补，且零依赖。**

### 4.2 唯一值得考虑的 shadowhook 场景

| 场景 | 是否值得 |
| --- | --- |
| 需要 hook **linker 内部函数**（`soinfo::call_constructors`）以确保"任意加载都立即 hook" | 值得（这是它的独有能力），但**我们当前目标用不到** |
| 需要 hook **未导出函数**（如 `libjavacore` 的内部实现，绕开 JNI 层） | 值得考虑（这是**比 JavaIoHooks 更彻底的方案**），但风险与 v141 同级 |
| 需要 hook **ART 编译后的方法** | 值得，但违反"不动 libart"约束 |
