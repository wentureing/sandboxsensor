# observe_filter（`core/hook/.../cpp/core/observe_filter.{h,cpp}`）

## 职责

**只回答一个问题**：某个 caller 的 so 基名是否属于「只观测不修改」的白名单库。
纯逻辑（无 Android / JNI / dladdr 依赖）→ host g++ 可测（`observe_filter_test.cpp`）。

**不负责**：谁去 `dladdr`（在 `native-hook.cpp` 的 `ns_observe_only`）、白名单本身（`LibAllowDefaults` / `DebugFlags`）。

## 函数

| 签名 | 作用 |
| --- | --- |
| `bool caller_is_observe_lib(const char* caller_basename, const char* allow_libs_csv)` | 基名是否命中 csv（子串匹配，复用 `libfilter::list_matches`）；null / 空均 false |
| `bool path_is_observe(const char* path, const char* allow_paths_csv)` | 路径是否属于要记录的观测路径（`wv_read_trace` 用，如 `wvprobe`） |

## 偏差登记

- 由 `native-hook.cpp` 的 `ns_observe_only` 抽出（2026-12-14，原为 `strstr(who, "libwebviewchromium")` 的硬编码）。
- **语义等价**：`list_matches(csv, basename)` 与 `strstr(basename, "libwebviewchromium")` 在默认 csv 下结果一致
  （`list_matches` 是"csv 里某项出现在 subject 中"）。

## 约束与坑

- **纯函数**：不要在这里加 `std::string` 全局/静态缓存（会失去可测性）。
- `allow_libs_csv` 来自 `g_lib_allow_libs`（`g_allow_mutex` 保护，由 `NativeHookBridge.setupLibAllow` 下发）。
- 空 csv ⇒ false（白名单未启用时不观测）。
