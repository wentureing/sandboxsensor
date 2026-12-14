# lib_name.h / lib_name.cpp —— 库名匹配

> 代码：`core/hook/src/main/cpp/core/lib_name.{h,cpp}`
> 抽取来源：2026-12-04（F1+F2 第二版）从 `native-hook.cpp` 的内联实现搬到 core
> 测试：`core/hook/src/test/cpp/lib_name_test.cpp`（CI `cpp-core-test` 的 `/tmp/lib_name_test`，B1–B8 / T1–T6）

## 职责

**把 `dlopen` 的 filename 与 `dl_iterate_phdr` 的 `dlpi_name` 对上**，只做字符串处理。

- 负责：`basename_of`（取最后一段，剥掉 APK 内路径的 `!/` 前缀）、`tail_match`（`/<basename>` 结尾匹配）。
- **不负责**：决定要不要 patch（那是 `lib_filter::classify_lib` 的职责）、遍历库（`dl_iterate_phdr`）、
  `mprotect`/写槽（`patch_library_got`）。

**为什么存在**：`dlopen` 的 `filename` 有四类实测形态，而 `dlpi_name` 总是解压后的真实路径：

| filename 形态 | 样例 | 若直接 `strcmp` |
| --- | --- | --- |
| 相对名 | `libmonochrome_64.so` | ❌（`dlpi_name` 是全路径） |
| 系统绝对路径 | `/system/lib64/libwebviewchromium_plat_support.so` | ✅ |
| 沙箱路径 | `/data/user/0/com.nextvm.app/files/virtual/data/<inst>/lib/libprobe.so` | ❌（`dlpi_name` 可能是合成路径 `/data/app/~~VmK8x2==/...`） |
| **APK 内路径** | `...TrichromeLibrary64.apk!/lib/arm64-v8a/libmonochrome_64.so` | ❌（含 `/`，`strcmp` 必然不等） |

⇒ 必须**先取 basename 再匹配**。

## 函数

| 函数 | 签名 | 作用 / 前提 |
| --- | --- | --- |
| `basename_of` | `void basename_of(const char* path, char* out, size_t cap)` | 先剥 `!/` 前缀，再取最后一个 `/` 之后；`path == nullptr` 或 `cap == 0` → `out[0] = '\0'` |
| `tail_match` | `bool tail_match(const char* dlpi_name, const char* want_basename)` | `dlpi_name` 末段与 `want_basename` 完全相同且前面是 `/`；任一为空 / want 为空 / `n <= w` → false |

## 偏差登记

| # | 偏差 | 类型 | 说明 |
| --- | --- | --- | --- |
| 1 | `basename_of` 会剥掉 **`!/`** 之后的路径 | **必要** | APK 内路径（`...apk!/lib/arm64-v8a/libfoo.so`）只有剥掉才能在 `dl_iterate_phdr` 里找到解压后的真实路径 |
| 2 | `tail_match` 只比末段，不比全路径 | **必要** | 沙箱路径与合成路径的全路径必然不同；末段（库文件名）是唯一稳定标识 |
| 3 | 同名库（不同目录）会**先命中先返回** | **已知取舍** | 调用方 `patch_just_loaded_cb` 命中即停；`g_patched_bases` 防重复 patch。影响限于"这一次 dlopen 可能 patch 了同名的另一个库"，而其 GOT 也会被后续 pass 覆盖 |

## 约束与坑

1. **`want_basename` 不应含 `/`** —— 含 `/` 时 `tail_match` 按字面比较末段，通常不命中（返回 false）。
2. **`dnpi_name` 为空**（主程序，`dlpi_name == ""`）必须在调用方早退（`patch_just_loaded_cb` 已做）。
3. **`basename_of` 的 `cap` 必须够** —— 当前调用方给 `char base[256]`；库文件名远小于这个值。
4. 本模块**无 Android / JNI 依赖**，host `g++` 可直接编译（CI 的 `cpp-core-test` 就是这么做）。
5. 改匹配规则前先跑 `lib_name_test`：B4（APK 内路径）与 T3（不是 `/` 分隔）是最容易写错的两条。
