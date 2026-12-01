# proc_spoof.h / proc_spoof.cpp —— `/proc` spoof 的纯逻辑

> 代码：`core/hook/src/main/cpp/core/proc_spoof.{h,cpp}`
> 抽取来源：2026-12-01（R2-2）从 `native-hook.cpp` 搬出「路径判定 + 文本变换」；
> **IO 与 fd 构造留在 `native-hook.cpp`**（`read_whole_file` / `write_all_fd` / `make_proc_spoof_fd`）
> 测试：`core/hook/src/test/cpp/proc_spoof_test.cpp`（CI `cpp-core-test` 的 `/tmp/proc_spoof_test`）

## 职责

**只回答两个问题**：① 这个 `/proc` 路径该被伪装成什么类型？② 拿到真实内容后，文本该怎么改？

- 负责：`/proc/self|/<pid>|/<pid>/task/<tid>/` 的路径归类；`status` 的 `Name:` 行替换；
  `stat` 的 `(comm)` 替换；`maps` 的逐行变换与计数。
- **不负责**：读文件、造 memfd/tmpfile、写 fd、`LOGI` 打点、`g_native_stats` 累加、`rewrite_virtual_path`
  （后者在 `core/path_spoof`，N1a 已搬）。

**为什么存在**：这些判定/变换以前散在 `native-hook.cpp` 的 700 行区间里，与 `memfd_create`/`dup`/`fgets`
交织；搬到 core 后「`task/<tid>` 只对主线程替换 comm」这类**最容易搬错的规则**可以逐条 host 测。

## 函数

| 函数 | 签名 | 作用 / 前提 |
| --- | --- | --- |
| `match` | `Kind match(const MatchParams&)` | 纯函数：`path` + 武装状态（`armed_pkg`/`armed_pid`/`self_pid`/`suspended`）→ 类型。`suspended` 或未武装 → `kNone` |
| `patch_status_text` | `std::string(const std::string& real, const std::string& comm)` | 只改 `Name:\t...` 行（首行或任意中间行）；`comm` 由调用方截断到 15 字符 |
| `patch_stat_text` | `std::string(const std::string& real, const std::string& comm)` | 把首个 `(` 到**最后一个** `)` 之间替换成 `comm`；缺括号 → 原样返回 |
| `transform_maps_text` | `MapsTransform(const std::string& real, const std::string& pkg)` | 逐行调 `path_spoof::transform_maps_line`；返回变换后文本 + `lines`/`hidden` 计数（口径同原 `g_native_stats`） |

## 偏差登记

| 偏差 | 内容 | 类型 | 观测 |
| --- | --- | --- | --- |
| 1 | `match` 的外部状态改为**参数传入**（原读 `g_proc_spoof_suspended` / `g_spoofed_package_name` / `g_spoofed_pid` / `getpid()`） | **必要**（纯函数化，便于 host 测） | native 侧 `match_proc_spoof` 逐字段填充，行为不变；M1–M7 覆盖 |
| 2 | `armed_pid == 0` 时不再匹配「武装 pid」（原实现 `pid == g_spoofed_pid`，若 `g_spoofed_pid` 为 0 则 `/proc/0/...` 会误匹配 `0`） | **修正**（收紧） | `g_spoofed_pid` 在武装时一定是真实 pid（>0），所以实际行为等价；M3 固定"armed_pid=0 → none" |
| 3 | `build_spoofed_maps` 的读取从 `fgets` 逐行改为**整读后按 `\n` 切分** | **必要**（让变换成为纯函数） | 等价：`fgets` 保留行尾 `\n`，切分同样保留；末尾无换行的最后一行两者都返回一次 |
| 4 | `maps` 计数由返回值带回，native 侧 `fetch_add(t.lines)/fetch_add(t.hidden)` | **必要** | 数值口径不变（原每行一次 `fetch_add(1)`，现在一次 `fetch_add(n)`） |
| 5 | 顺带删除四个**无调用点**的 `path_spoof` 门面（`maps_line_visible` / `synthetic_apk_path` / `synthetic_lib_path` / `transform_maps_line`） | **必要**（规则 18.2 不留死代码） | `grep` 确认搬到 core 后无人调用；`rewrite_virtual_path` 仍有调用点，保留 |

## 约束与坑

1. **`task/<tid>/` 分支是这套逻辑最容易搬错的地方**：`cmdline` 对**任意** tid 替换（线程共享）；
   `comm`/`status`/`stat` **只对主线程**（`tid == pid`）替换 —— 其它线程与 stock 进程一致，不能改。M5/M6 固定。
2. `patch_stat_text` 用**最后一个** `)` 作边界：`comm` 自己可能含 `)`（如 `(weird (x) name)`），M3 固定。
3. `patch_status_text` 的 `Name:\t` 前缀含 **TAB**，不是空格；`compare(0, 6, "Name:\t")` 的 6 是字节数。
4. `transform_maps_text` 依赖 `path_spoof::transform_maps_line`（**唯一实现**），不要在这里另写规则。
5. 头文件只依赖 `<string>`，不 include Android 头 —— host 可编译的前提。
6. `Kind` 是**唯一枚举实现**；native 侧用 `using ProcSpoofKind = nextvm::procspoof::Kind` + `constexpr` 别名保持旧写法。

## 迁移进度

| 部分 | 状态 |
| --- | --- |
| 路径判定（`match`）+ status/stat/maps 变换 | ✅ **R2-2**（M1–M7 / S1–S3 / P1–P3） |
| `read_whole_file` / `write_all_fd` / `make_proc_spoof_fd`（memfd/tmpfile/dup） | ❌ **不迁**（IO，规则 21） |
| `rewrite_virtual_path`（路径合成） | ✅ 已在 `core/path_spoof`（N1a） |
