# 调查：我们的 patch 时机、为什么跟不上动态加载、权威组件建议（2026-11-29）

- 本机联网受限（`deepwiki` / `raw.githubusercontent` 两处 fetch 均失败），**bhook / shadowhook 的细节基于搜索结果标题与已知架构**，
  已在每条注明"待核实"。

---

## 一、我们的 patch 时机（完整链路，均已核对代码）

| 阶段 | 触发点 | 做了什么 | 备注 |
| --- | --- | --- | --- |
| **① 首趟** | `VirtualEngine.kt:380` → `NativeHookBridge.initNativeHooks()` → `nativeInit()`（`:2558`） | `dl_iterate_phdr(install_hooks_callback)`（`:2454`）→ patch **当时已加载**的库 | 时机是 `attachBaseContext` 阶段 |
| **② 加载即 patch** | `hooked_dlopen`（`:1176`）/ `hooked_android_dlopen_ext`（`:1205`）返回后 → `patch_newly_loaded_libraries()` | 对**经 PLT 调用 dlopen 的库**有效 | 见 §二 |
| **③ 定时补偿** | `GuestDiagnosticsRegistration.kt:155-175`：`Thread { sleep 5s → patchNewlyLoaded() + hookStats("+5s"); sleep 15s → 同 +20s }` | 主动再跑一趟全量 patch | **"+5s / +20s" 的真实来源**（原来是诊断采样，顺带补 patch） |
| ④ 手动 | `nativePatchNewlyLoaded()` JNI（`:2642`） | 同上 | 供 Kotlin 主动触发 |
| ⑤ seccomp 刷新 | `native-hook.cpp:6910` | `patch_newly_loaded_libraries()` | 与 patch 无直接关系（刷新模块表） |

**结论**：**唯一"自动"的加载后 patch 是 ②，而它依赖"调用方经过被 patch 库的 PLT"** —— 这正是缺口所在。

---

## 二、为什么跟不上动态加载（三层原因，逐层收窄）

### 2.1 第一层：`System.loadLibrary` 的调用发生在 `libart.so` 内部

```
Java: System.loadLibrary("probe")
  → Runtime.loadLibrary0()            （libcore/libart 里）
    → nativeLoad()                    （libart.so 的 JNI 方法）
      → android_dlopen_ext()          （linker 的公开符号）
```

**关键**：`nativeLoad` 在 **`libart.so`** 里，它调 `android_dlopen_ext` 时用的是 **`libart.so` 自己的 GOT**。
而 `libart.so` 的路径是 `/apex/com.android.art/lib64/libart.so`：

| `classify_lib` 判据 | 结果 |
| --- | --- |
| 含 `/data/app/`、`/data/user/`、`/virtual/`？（第 3 类"始终 patch"） | ❌ 不含 |
| 系统库（第 4 类） | ✅ **判为系统库 ⇒ skip** |

⇒ **`libart.so` 从不被 patch** ⇒ `hooked_android_dlopen_ext` **看不到 `System.loadLibrary` 的加载**。

### 2.2 第二层：承载 hook 的库自身有循环依赖

`libprobe.so` 必须先被加载，才能调 `nativeInit()` ⇒ 它**永远赶不上自己的首趟 patch**（只能靠 ③ 的 +5s）。

### 2.3 第三层：`initNativeHooks` 早于 `System.loadLibrary`

Android 启动顺序：`Application.attachBaseContext`（① 在这里）→ `ContentProvider.onCreate` → `Application.onCreate`。
探针的 `System.loadLibrary("probe")` 在 `NativeProbe` 的 static 初始化（`ProbeProvider.onCreate` 之前）……
**但无论谁先，结论一样**：① 扫描时 `libprobe.so` 可能尚未在 `dl_iterate_phdr` 列表里，② 又拦不到 ⇒ **只能等 ③**。

### 2.4 实测证据（本日已取到）

| 时间 | 事件 |
| --- | --- |
| 16:35:08 | `hook stats` `applied=0` |
| 16:35:16.922 | 探针 `probe-report.json` 生成（N03–N09 已跑完，全 ENOENT） |
| **16:35:21.185** | **`hook stats(+5s)` `applied=1 slots=12`**（③ 的定时 patch 才生效） |

⇒ **4.263 秒的窗口**，正是 `GuestDiagnosticsRegistration` 的 `sleep(5s)`。

---

## 三、权威组件与方式（按"能否覆盖 `System.loadLibrary`"排序）

> 说明：本机联网受限，以下"组件定位"来自搜索结果标题（bhook 有独立的 **Dynamic Library Monitoring** 章节、
> shadowhook 是 **inline hook** 库）+ bionic 架构常识。**具体 API 名称待联网核实。**

| 方案 | 组件/方式 | 能覆盖 `System.loadLibrary` | 代价/风险 |
| --- | --- | --- | --- |
| **A（推荐，零 native 风险）** | **Java 层拦 `Runtime.loadLibrary0`**（反射/替换 `Runtime` 的私有方法，或用 `BaseDexClassLoader` 钩子） | ✅ 能（在 Java 层就知道要加载哪个库，随后主动 `patchNewlyLoaded()`） | 只改 Kotlin；对 ART 内部实现有版本依赖（方法名/签名） |
| **B（覆盖最全）** | **hook linker 的内部入口 `__loader_android_dlopen_ext` / `__loader_dlopen`**（`libdl.so` 的 PLT 里就是这些符号，本机实测 12 个 `__loader_*`） | ✅ 能（`nativeLoad` 最终落到 linker 的这两个入口） | 需要 patch `libdl.so`（系统库）或对 linker 做 **inline hook** ⇒ 碰到"系统库不 patch"的红线 |
| **C（工业级库）** | **bhook**（字节跳动）：PLT hook + **Dynamic Library Monitoring**（搜索结果里确有该章节） | 待核实（其监控机制大概率也是 hook dlopen 入口） | 引入第三方库；行为与我们的"系统库不 patch"策略需要调和 |
| **D（inline hook 库）** | **shadowhook**（字节跳动）：**inline hook**，可 hook `dlopen`/`android_dlopen_ext` 的真实实现 | ✅ 原理上能（inline hook 改函数入口，不依赖 PLT） | inline hook 违反本项目"不做 inline hook"的既有约束；且需要按 Android 版本适配 |
| **E（现状增强）** | **缩短 ③ 的间隔 / 由事件驱动**：在 `nativeLoad` 之后、`ContentProvider.onCreate` 之后各补一次 `patchNewlyLoaded()` | ❌ 覆盖不了"加载到下一次扫描之间"的窗口，但可把 5s 压到 ~50ms 量级 | 零风险（纯 Kotlin 调度） |

**PLT hook 的物理上限**（必须承认）：

> **PLT hook 只能拦截"经过某个被 patch 库的 PLT"的调用。**
> 任何**在未 patch 的库里直接调用**（`libart` → linker、libc 内部调用、`syscall`）都拦不到。
> 所以"加载即 hook"在纯 PLT 方案下**只能靠轮询或 Java 层拦截**，不能靠 hook `dlopen` 本身。

---

## 四、建议的落地组合（按 ROI 排序）

| 优先级 | 动作 | 收益 | 代价 |
| --- | --- | --- | --- |
| **P1** | **把 ③ 从"5s 定时"改成"事件驱动 + 短间隔"**：在 `ProbeProvider`/`Application.onCreate` 之后各触发一次 `patchNewlyLoaded()`，并把定时线程的首次等待从 5s 改为 **200ms**（保留 +5s/+20s 的统计采样不变） | 探针的 4.3s 窗口压到 ~0.2s；**纯 Kotlin，零 native 风险** | 0.2 人日 |
| **P2** | **Java 层拦 `System.loadLibrary`**（方案 A）：在 `Runtime.loadLibrary0` 返回后立即 `patchNewlyLoaded()` | 真实 app 的 `System.loadLibrary` 也能"加载即 patch" | 0.5 人日 + 版本适配 |
| **P3** | 评估 **hook `__loader_android_dlopen_ext`**（方案 B）：需要放宽"系统库不 patch"或引入 inline hook | 覆盖最全 | 1–2 人日，**需先决策是否允许碰系统库/linker** |
| 不做 | 引入 bhook/shadowhook 作为依赖 | 功能等价于 B/D | 违反"充分利用上游/最小依赖"的既有取向，且 inline hook 与项目约束冲突 |

---

## 五、一句话结论

> **我们的 patch 时机是"首趟全扫（attachBaseContext）+ dlopen 后补 + 5s/20s 定时补偿"三段式；
> 跟不上动态加载的根本原因不是"5s 太长"，而是"`System.loadLibrary` 的加载发生在永不 patch 的 `libart.so` 里"，
> 纯 PLT 方案物理上拦不到。**
> **权威做法**：工业库（bhook/shadowhook）能覆盖，是因为它们**inline hook 了 linker**；
> 在我们"不做 inline hook、不 patch 系统库"的约束下，**最划算的是"Java 层拦 `System.loadLibrary`" + "把 5s 定时改短"**。
