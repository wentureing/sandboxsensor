# 设计：observe-only 的 native 架构位置（2026-12-14，先讨论）

> **落地状态**：本文提出时 native 还是单文件；现已按 `设计-native目录化与模块化-20261214.md` 完成目录化，
> observe 判定实现在 **`diag/observe.cpp`**（`ns_observe_only` + `g_observe_armed` 快路径）、
> 纯逻辑在 `core/lib/observe_filter.cpp`。本文作为设计依据保留。

> 用户：**native 曾经是重构重灾区，需要选择架构友好的方案**；了解容器设计（档位、开关）；
> **不要直接在大型文件塞代码**；允许先调查演进情况，写设计骨架，然后搬走功能。
>
> 本文只讨论设计 + 骨架，不改行为。

---

## 一、调查：native 的现状与既有规范

### 1.1 规模（2026-12-14 实测）

| 文件 | 行/大小 |
| --- | --- |
| **`native-hook.cpp`** | **8 079 行 / 362 KB** |
| `core/lib_filter.cpp` | 5.5 KB |
| `core/path_spoof.cpp` | 5.0 KB |
| `core/got_patch.cpp` | 4.8 KB |
| `core/proc_spoof.cpp` | 4.2 KB |
| `core/path_rules.cpp` / `path_pattern.cpp` | 43 / 52 行 |

⇒ **"大文件 + 若干 core 小模块"是既定格局**；`core/*.{h,cpp}` 是**纯逻辑**（host g++ 可测，`cpp-core-test`）。

### 1.2 既有分类（`设计-native重构与临时适配器.md`）

| 类 | 代表 | 可否下沉 |
| --- | --- | --- |
| **A 路径** | `is_path_hidden` / `redirect_path` / `rewrite_virtual_path` | ✅ 高（已下沉 `path_rules`/`path_spoof`） |
| **B `/proc` 伪造** | `maps_line_visible` / `transform_maps_line` | ✅ 高（已下沉 `proc_spoof`） |
| **C seccomp** | `sc_*` | ✅ 高 |
| **D GOT/PLT 与库过滤** | `patch_got_entry` / `patch_library_got` / 过滤表 | ⚠️ 中（**过滤表/判定可纯化**，patch 动作不可；`lib_filter`/`got_patch` 已下沉） |
| **E hook 入口** | `hooked_open/stat/access/...` | ❌ 不动（需真实 syscall） |
| **F JNI 门面** | `JNI_OnLoad` / `Java_*` / `g_*` 状态 | ❌ 必留门面 |

**硬红线（规则 21）**：不新增热路径堆分配/锁/日志；微基准 < 5%；新 `.cpp` 必须进 `CMakeLists.txt`；JNI 名/签名冻结。

### 1.3 容器设计（档位 / 开关）——observe-only 该对齐谁

| 设计 | 内容 | 与 observe-only 的关系 |
| --- | --- | --- |
| **`[层级档位]`** | 按包 4 档（bare/isolate/content/full），控制**路径欺骗/外部化** | ❌ 不同维度（档位是"欺骗"，observe 是"观测"）→ **不塞档位** |
| **`[各族开关]`** / 名单（豁免/欺骗/外部化/诊断路径） | `PathSpoofConfig`（`path_spoof.conf`，配置驱动） | 无关 |
| **`LibAllowDefaults`**（`PKG_ALLOW`/`LIB_ALLOW`/`SYM_ALLOW`） | 库/符号白名单（G3） | ✅ **本机制就在这一层** |
| **`DebugFlags`（`debug.nextvm.*` prop）** | 运行期开关（`webviewDataDirFake`、`javaIo`…） | ⚠️ **`libAllow` 有 DebugFlags 定义但 `setupLibAllow()` 没读它**（见下） |
| `lib_filter`（`classify_lib` / `list_matches` / `list_exact`） | 库名匹配（纯逻辑，已可测） | ✅ **observe 判定应复用它** |

**⇒ 结论**：observe-only 属于 **D 类（库过滤）+ 开关（DebugFlags/LibAllow）** 这一层，**不是档位**。

---

## 二、问题（本次 `21e257f` 的架构问题，不只是性能）

| # | 问题 | 架构上错在哪 |
| --- | --- | --- |
| 1 | **`ns_observe_only` 塞进 `native-hook.cpp` 并直接埋在 7 个 E 类入口** | E 类入口本就该只保留"最小分支 + 调 helper"；把"判定逻辑 + dladdr + 字符串匹配"塞进入口，等于又是"大文件长逻辑" |
| 2 | **热路径 `dladdr`**（每次 I/O） | 违反规则 21 |
| 3 | **白名单硬编码 `LibAllowDefaults`** | `DebugFlags` 已有 `libAllow`/`pkgAllow`（`ContainerEvidence` 只是记录），**`setupLibAllow()` 无参 → 没接**；开关不可调、回退要重新构建 |
| 4 | 判定逻辑不可单测 | 在入口里 → 只能真机测；`core/*_test.cpp` 帮不上 |

---

## 三、设计：架构友好的方案

### 3.1 目标结构（两层）

```
core/observe_filter.h      ← 纯逻辑（无 Android/JNI）：是否"只观测不修改"
core/observe_filter.cpp    ← 纯函数，host g++ 可测
core/observe_filter_test.cpp  ← cpp-core-test 新增用例

native-hook.cpp            ← 只留「1 个 atomic 快路径 + 调 helper」的最薄分支
  hooked_* 入口:  if (ns_observe_only_fast(return_addr)) { real_* + trace; return; }
  ns_observe_only_fast():  gun <- g_observe_armed.load(relaxed) → 再调 core::observe_filter
```

### 3.2 `core/observe_filter.{h,cpp}`（纯逻辑）

```cpp
namespace nextvm { namespace observe {
// 入参：caller 的 so 基名（"libwebviewchromium.so" 之类），以及白名单库名列表
// 纯函数：不 dladdr、不读全局、可 host 测
bool caller_is_observe_lib(const char* caller_basename, const char* allow_libs_csv);
}}
```
- **为什么纯**：把"判定"从 hook 入口搬出来 → 可测（`observe_filter_test.cpp` 覆盖：命中/不命中/空/子串）
- **dladdr 留在哪里**：在 `native-hook.cpp` 的 helper 里（唯一一处）——**且只在 armed 时才调**

### 3.3 热路径：**atomic 快路径**（替代现在的无条件 dladdr）

```cpp
// native-hook.cpp 顶部（新增，与 g_lib_allow_* 同区）
static std::atomic<bool> g_observe_armed{false};

// nativeSetLibAllow（JNI 里，g_lib_allow_* 设完）：
g_observe_armed.store(
    !g_lib_allow_libs.empty() &&
    (g_lib_allow_pkg.empty() ||
     nextvm::libfilter::list_matches(g_lib_allow_pkg.c_str(), g_spoofed_package_name.c_str())),
    std::memory_order_relaxed);

// ns_observe_only（唯一 helper）：
static bool ns_observe_only(void* caller_ret) {
    if (!g_observe_armed.load(std::memory_order_relaxed)) return false;   // ★ 非探针 guest：1 次 load 就退
    char who[128]; diag_caller(caller_ret, who, sizeof who);
    return nextvm::observe::caller_is_observe_lib(who, ...);
}
```
- **非探针 guest（via/deepseek…）**：1 次 atomic load → 返回 false（与改动前一样）
- **探针**：仍 dladdr（数据采集用，可接受；后续可再优化为"独立 hook 表"）
- **前提**：`nativeSetLibAllow` 被调时 `g_spoofed_package_name` 已设（`setupAppRedirections` 在 `setupLibAllow` 之前，`GuestApplicationBinder.kt:427/431`）→ 需确认

### 3.4 开关：接到 `DebugFlags`（已有 `libAllow`/`pkgAllow`）

- `setupLibAllow()` 的默认参数改为**读 `DebugFlags`**（`DebugFlags.str("pkgAllow")`/`str("libAllow")`），空则回退 `LibAllowDefaults`
- ⇒ 运行期可调（`setprop`），**回退不用重新构建**
- 对齐既有模式：`DebugFlags.isOn(name, default)` 已有缓存（`CACHE_TTL_MS=1000`）

### 3.5 迁移步骤（先骨架、后搬，旧代码慢慢废）

| 步 | 内容 | 验收 |
| --- | --- | --- |
| **S-1 骨架** | 新建 `core/observe_filter.{h,cpp}` + `observe_filter_test.cpp`（纯函数，可空实现）+ 进 `CMakeLists.txt` | `cpp-core-test` 绿 |
| **S-2 搬判定** | `ns_observe_only` 里的"字符串判断"搬进 `core::observe::caller_is_observe_lib`；`native-hook.cpp` 只调它 | 等价（同一输入同一输出） |
| **S-3 快路径** | 加 `g_observe_armed` atomic；`nativeSetLibAllow` 里置位；`ns_observe_only` 先读 atomic | 非探针 guest 不 dladdr（可验：libcTrace 无额外开销） |
| **S-4 开关** | `setupLibAllow` 读 `DebugFlags`（可退） | `setprop debug.nextvm.libAllow ''` → 回退到原行为 |
| **S-5 文档** | 补 `docs/代码镜像/core/hook/cpp/native-hook.md`（首次）+ `core/observe_filter.md` | 规则 7/9 |

### 3.6 不做什么

| 不做 | 原因 |
| --- | --- |
| 现在就把 observe-only 从 `native-hook.cpp` 全搬走（7 个 hooked_* 入口不动） | E 类入口按既有设计**不动**；只需留"1 个分支" |
| 塞进 `[层级档位]` | 档位是路径欺骗维度，不同概念 |
| 独立 hook 表（方案 B） | 更彻底但改动大；等 S-1..S-4 稳定后再评估 |
| 在 `native-hook.cpp` 里继续加字符串判断 | 又回"大文件长逻辑" |
