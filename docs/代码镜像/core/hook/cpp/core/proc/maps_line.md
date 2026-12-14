# maps_line（`core/hook/.../cpp/core/maps_line.{h,cpp}`）

## 职责

解析 `/proc/self/maps` 的一行（`start-end perms offset dev inode [pathname]`）：
`parse` / `is_exec` / `is_anon`。**纯逻辑**（不用 libc 的 strstr/sscanf，handler 上下文也能调），
host g++ 可测（`maps_line_test.cpp`）。

**不负责**：读文件 / 拼日志 / 判断 `dexvmp`（`sc_v91_contains` 留在 native-hook.cpp，handler 用）。

## 函数

| 签名 | 作用 |
| --- | --- |
| `bool parse(const char* line, Parsed* out)` | 解析一行；成功 = 拿到 start/end 与 4 位 perms；`pathname` 指向 `line` 内部 |
| `bool is_exec(const Parsed& p)` | `perms[2]=='x' && end>start`（原 `sc_v91_snapshot` 的筛选条件） |
| `bool is_anon(const Parsed& p)` | `pathname` 为空或以 `[` 开头（`[vdso]` 也算） |

`Parsed`：`{unsigned long start, end; char perms[5]; const char* pathname;}`

## 偏差登记

- **逐字搬自 `sc_v91_snapshot` 的内联解析（2026-12-14）**：hex 解析、4 位 perms、
  跳过 offset/dev/inode 三字段取 pathname 的循环与原来一致。
- 原代码只在 `perms[2]=='x' && end>start` 时才解析 pathname；现在 `parse` 总是解析（`is_exec` 由调用方判断）——
  **对可执行行的结果一致**，对非可执行行多解析了 pathname（无副作用）。

## 约束与坑

- **不要用 `strstr`/`sscanf`/`std::string`**：调用方是 seccomp NOTIF handler 上下文（`sc_v91_snapshot`），不能碰 libc。
- `pathname` 指向入参 `line` 内部 —— **调用方不能先改动/释放 line**。
- 行末 `\n` 由调用方在切行时去掉（原逻辑：按 `\n` 切行）。
