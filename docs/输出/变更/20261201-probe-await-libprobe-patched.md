# 变更：探针等待判据改为「libprobe.so 真打上」+ N07/N09 三态（2026-12-01）

- 触发：`N07.openat_relative` / `N09.syscall_openat` 在 `28b7d44` 上稳定 fail（`errno=2`），排查确认与存储权限无关
- 相关：`docs/输出/记录/记录-20261201-bad01f7验证与脚本稳健性.md`、`AGENTS.md` 规则 18.5（未就绪 ≠ 坏了）

## 一、目标

让探针在跑 native 项**之前**真正等到 `libprobe.so` 的 GOT 被 patch；等不到时按"未就绪"记 `skipped`，而不是把时序问题记成 `fail`。

## 二、根因（取证）

| 证据 | 结论 |
| --- | --- |
| `hook stats(+5s)` 才 `applied=3`，而 `probeNative()` 在 3s 就开跑 | 等待窗口太短 |
| `awaitHooksPatched` 判据是 `applied > 0`，而 bind 时刻 `hook stats` 就有 `applied=2` | **判据立即满足 → 等于不等** |
| `debug-trace.log` 里 `openat`/`open:` 行数为 **0** | 那时 `libprobe.so` 的 `openat` 还没被 patch，调用根本没进 hook |
| `N09` 走 `syscall()`，而 `hooked_syscall` **只记日志、从不翻译** | 未 patch 时必然访问真实路径 → ENOENT |
| 历史 `N09 = fd=170`（ok） | 是"patch 恰好快过 3s"的**运气**，不是契约 |
| 权限面：`MANAGE_EXTERNAL_STORAGE=allow`、沙箱目录 owner = 容器 uid、`P28` 为 ENOENT 而非 EACCES | **与存储权限无关** |

## 三、改动

| 文件 | 改动 |
| --- | --- |
| `probe/src/main/java/com/sandbox/probe/ProbeRunner.java` | ① `awaitHooksPatched(applied>0)` → **`awaitLibprobePatched`**：读 `files/hook-syms.log`，等出现 `patch syms: … lib=…libprobe.so`，超时 **10s**（原 3s）<br>② 合并 native 结果时：`!patched && (N07.* \|\| N09.*) && 失败` → `putSkipped`（三态）<br>③ 抽出 `tailLines()`，`lastLineContaining` 改为复用它（去掉重复的 RandomAccessFile 逻辑） |

**未改动**：检测项 id 集合（仍 106 项，`check-probe-ids` 无需 `--write`）、native 侧 `runAll` 签名、容器代码。

## 四、风险与回退

| 风险 | 说明 |
| --- | --- |
| 等待时间从 3s 提到 10s | 探针整体耗时增加；但报告本身 ~2s，只是最坏情况多等 7s |
| `hook-syms.log` 在 guest 侧读不到 | 读失败 → `patched=false` → N07/N09 记 skipped（不误判为 fail）；其余项不受影响 |
| 回退 | `git revert <本提交>`，无容器侧影响 |

## 五、验证

| 层 | 判据 |
| --- | --- |
| CI | `probe-build` success |
| 真机 | `suite=all`：`N07`/`N09` 应为 **ok**（若 patch 在 10s 内完成）；若仍慢则应为 **skipped** 而非 fail；总项数仍 105；`P28` 仍 fail（预期） |
| 对照 | 与 `probe-reports/p28b7d44-run2`（N07/N09 fail）对比 |
