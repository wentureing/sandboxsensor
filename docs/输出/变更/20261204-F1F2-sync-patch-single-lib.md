# 变更：F1+F2 —— dlopen 返回点同步 patch 单库（2026-12-04）

## 目标

消除 patch 的"异步 + 全量"损耗：**在 `dlopen` 返回点只 patch 刚加载的那一个库**，
超时或拿不到锁才退回异步全量。

## 影响范围

| 文件 | 改动 |
| --- | --- |
| `core/hook/src/main/cpp/native-hook.cpp` | 新增 `tail_match` / `patch_just_loaded_cb` / `patch_just_loaded`（约 60 行）；三个 `hooked_*dlopen*` 调用点改为同步调用 + 超时兜底；`hook stats` 加 `sync_patch=` / `sync_slow=` |
| `core/hook/src/main/cpp/state.h` | `NativeHookStats` 加 `sync_patch_calls` / `sync_patch_slow` |

无 Kotlin 改动、无 JNI 契约改动。

## 关键设计

```c
// 1) dlopen 返回后：尾匹配定位（dlinfo 在 bionic 不可用，2026-12-03 实测）
static bool tail_match(const char* dlpi_name, const char* want);   // 绝对路径直接比；相对名比 "/<want>" 结尾

// 2) 在回调里直接 patch 这一个库，命中即停
static int patch_just_loaded_cb(...) { ... patch_library_got(...); return 1; }

// 3) 用 try_lock 避免与异步 pass 抢占 linker 锁而死锁
static uint64_t patch_just_loaded(const char* filename) {
    std::unique_lock<std::mutex> lock(g_patch_mutex, std::try_to_lock);
    if (!lock.owns_lock()) return 0;            // → 调用方投异步
    dl_iterate_phdr(patch_just_loaded_cb, &ctx);
    ...
}
```

调用点：

```c
} else if (should_request_pass_for(filename)) {
    const uint64_t us = patch_just_loaded(filename);   // 同步单库
    if (us == 0 || us > 5000) request_patch_pass();    // 未处理/超 5ms → 异步兜底
}
```

## 风险

| 风险 | 缓解 |
| --- | --- |
| `g_patch_mutex` 与 linker 锁顺序导致死锁 | **`try_lock`**：拿不到直接返回 0，由异步线程处理（不在 `dlopen` 返回点阻塞） |
| 单库 patch 太慢拖慢 `dlopen` | 记录耗时，>5ms 计 `sync_slow` 并投异步；`dl_iterate_phdr` 本身是几百 µs 量级 |
| 尾匹配误命中（两个同名库） | 命中即停（第一个匹配），与"刚加载"的实际语义一致；同名不同路径极少见 |
| `filename` 为空（`dlopen(NULL)`） | `patch_just_loaded` 直接返回 0，不投异步（主程序无需 patch） |

## 回退

```powershell
git -C _ref/ShitJumpingVM revert <本批 sha>
```

## 验证

| 层 | 判据 |
| --- | --- |
| 编译 | `container-build` success |
| **主判据** | `hook stats` 的 `late_passes` 从 **19** 降到 **≤3**；`sync_patch` > 0；`sync_slow` = 0 |
| 覆盖不变 | `applied` / `slots` 与回退前一致（回退版 = G3 关闭：`applied=2 slots=17`） |
| **冷启动** | 卸载重装后首跑 `all`：`N07/N09` 应 ok（不再依赖 10s 等待）；`J26/J27` 保持 ok |
| 真机整体 | 106 项与回退版基线逐项一致或改善；via 行为不变（G3 已关闭） |

## 不在本批

- `nativePatchIdle` JNI + `ApplicationOnCreateInvoker` 的 idle 观测（F5 的前置，另批）
- F3（非 ELF 后缀 skip）
- F4（异步线程彻底降级为补漏）—— 本批已让主路径走同步，异步仍在兜底时使用

---

## 追加（2026-12-04 第二版）：basename 匹配 + 失败归因

### 为什么改

首测后发现 `sync_patch=9~10` 但 `late_passes` 仍 19。实测 `filename` 形态（50 条 `load monitor hit`）：

| 形态 | 样例 | 旧 `tail_match` |
| --- | --- | --- |
| 沙箱路径 | `/data/user/0/.../virtual/.../lib/libprobe.so` | ❌（`dlpi_name` 可能是合成路径） |
| **APK 内路径** | `...TrichromeLibrary64.apk!/lib/arm64-v8a/libmonochrome_64.so` | ❌（`want` 含 `/` → 走 `strcmp`，必然不等） |
| 相对名 | `libmonochrome_64.so` | ✅ |
| 系统绝对路径 | `/system/lib64/....so` | ✅ |

⇒ 瓶颈在**匹配规则**，不在后缀（实测 `.so` 42 条 vs `.dex` 8 条，F3 收益仅 3–4 趟）。

### 改法

```c
// 1) 取 basename：剥掉 "!/" 之前的部分，再取最后一个 '/' 之后
static void basename_of(const char* p, char* out, size_t cap);
static bool tail_match(const char* dlpi_name, const char* want_basename);  // "/<basename>" 结尾

// 2) 失败归因
enum class JustLoadedResult { kPatched, kLocked, kNotFound };

// 3) 调用点：只有 kLocked 才投异步
if (patch_just_loaded(filename) == JustLoadedResult::kLocked) request_patch_pass();
```

### 新增计数器（`hook stats`）

```
sync_patch=  成功同步 patch 的次数
sync_slow=   其中 >5ms 的次数
sync_locked= try_lock 失败（该投异步）
sync_nf=     未定位到库（dex/已 patch/无法匹配）
sync_nf_dex= 仅观察：未定位里"看起来是非 ELF 后缀"的占比（F3 的替代观测，无功能副作用）
```

### 预期

| 指标 | 第二版前 | 目标 |
| --- | --- | --- |
| `late_passes` | 19 | **≤5** |
| `sync_locked` | — | 少量 |
| `sync_nf` | — | 大量（正常，dex/已 patch） |
| `sync_nf_dex` | — | 观察值（决定将来是否需要 F3） |

