# 检查：近期 native 提交（`21e257f` exp/webview-observe）

> 用户：「native 部分是核心代码，结合相关文档，检查近期提交」。
> 范围：容器仓库 `_ref/ShitJumpingVM` 近期提交，重点 `21e257f`（observe-only hook）。

---

## 一、近期提交（容器仓库）

| 提交 | 内容 |
| --- | --- |
| **`21e257f`** | **exp(webview-observe)：只观测不修改 —— 白名单 `libwebviewchromium` 的 hook 跳过 translate**（`native-hook.cpp` +69 行、`LibAllowDefaults.kt`） |
| `ad79f66` | feat(A1/A3)：`targetSdkVersion` + `getPackagesForUid` |
| `26ffec2` | skeleton(A1/A3) |
| 更早 | 若干命名/结构重构（`4e8ac5e`、`1a88724`、`9d3eb16`、`3b1eda3`、`6e6df41`、`80f8786`） |

（`ad79f66` 及更早：已真机验证；本次检查只针对 `21e257f`。）

---

## 二、检查发现（3 项，1 项是硬红线）

### ⛔ 1. 违反规则 21 红线 1：**热路径新增 `dladdr`**

规则 21 明文：

> | 1 | **不新增堆分配 / 锁 / 热路径日志 / 异常** | 热路径是每次 I/O；**微基准增幅必须 < 5%** |

`21e257f` 在 **7 个 hook 入口**（`hooked_open` / `hooked_openat` / `hooked_access` / `hooked_stat` /
`hooked_lstat` / `hooked_readlink` / `hooked_rename`）的**第一行**加了：

```cpp
if (ns_observe_only(__builtin_return_address(0))) { ... }
```

而 `ns_observe_only` 每次都调 `diag_caller` → **`dladdr()`**（`L1452`，内部还要遍历 link_map / 加锁）。
**⇒ 每次 I/O 一次 `dladdr`**，无开关、无缓存。

### ⚠️ 2. 缺镜像文档（规则 7 / 9）

规则 7：任何代码改动要产出**同路径镜像文档**；规则 9：拆分/新增同时交付。

`docs/代码镜像/` 下**没有** `core/hook/cpp/native-hook.md`（也从未建过）——
本次 2 个文件的改动没有任何镜像/设计文档记录。

### ⚠️ 3. 无基准（规则 21 同条）

"微基准增幅必须 < 5%" —— 本次没有做 perf 对比（也无法证明 < 5%）。

### ✅ 语义本身没问题

- `PKG_ALLOW` 限定探针（`ns_lib_allow_hit_locked` 的 pkg 匹配）→ 其他 guest 不受影响（见 `现状-容器按包按库白名单盘点-20261214.md`）
- observe-only 分支**跳过所有 translate**（`is_path_hidden` / proc spoof / `redirect_path`），只调 `real_*` + trace → "只观测不修改"符合要求

---

## 三、修复方案（建议，待确认）

### 方案 A：加 atomic 快路径（小改，推荐）

```cpp
// 新增（文件顶部）
static std::atomic<bool> g_observe_only_armed{false};

// nativeSetLibAllow 里（libraries 已设后）：
g_observe_only_armed.store(!libs.empty() && pkg 命中当前 guest, std::memory_order_relaxed);

// ns_observe_only 第一行：
if (!g_observe_only_armed.load(std::memory_order_relaxed)) return false;   // 一次 atomic load
```

- **非探针 guest：一次 atomic load 就返回**（零 `dladdr`、零锁）
- 探针：仍 `dladdr`（测试用，可接受）
- **前提**：`nativeSetLibAllow` 被调时 `g_spoofed_package_name` 已设（
  需确认 —— `setupAppRedirections` 在 `setupLibAllow` 之前被调（`GuestApplicationBinder.kt:427/431`），
  `g_spoofed_package_name` 是该 JNI 设的）

### 方案 B：白名单库用**独立 observe-only hook 表**（更彻底）

GOT patch 时若命中白名单库 → 填 `g_observe_hooks[]`（只 trace + `real_*`），
其他库仍用 `g_hook_entries[]`。
**⇒ 零判断开销、零 dladdr**，但要加一张表 + patch 时选表。

### 必须补的

| 项 | 内容 |
| --- | --- |
| **镜像文档** | `docs/代码镜像/core/hook/cpp/native-hook.md`（≥ 四节：职责/函数/偏差登记/约束与坑） |
| **基准** | 至少测一次：探针 guest 的 open 路径（现 hook）vs 关掉 `LIB_ALLOW` 的版本，取微基准比值 |
| **开关** | 建议加 prop/开关能一键回退（现在回退 = 改 `LibAllowDefaults` 重新构建） |
