# 变更：消除探针「假 ok」（2026-12-01）

- 触发：`4a1da8e` 轮发现 `X1/X2` 的 `status=ok` 但 `value="SKIPPED (...)"`；`H7` 的 `verdict=none` 也判 ok
- 相关：`记录-20261201-探针等待判据修复验证.md` §三

## 一、假 ok 出现的条件（穷举）

**机制层（根因）**：`Report.put()` 只要 lambda **正常返回**就写 `status=ok` ——
所以任何"用返回字符串表达'本轮不适用'"的项，都会被记成通过。共 **9 处**：

| 项 | 触发条件 | 原返回值 |
| --- | --- | --- |
| `X1.cross_guest_start` | 目标 guest 未装进容器 | `"SKIPPED (not installed in container: mark.via)"` |
| `X2.open_url_in_via` | 同上 | 同上 |
| `H6`（`diag_no_xlat`） | 无 `lib-allow.json` / `libAllow` 空 / 自己不在 `pkgAllow` / 容器日志不可读 / 无 `hook stats` 行 | 5 处 `"SKIPPED (...)"` |
| `H7.load_monitor` | 无 `hook-syms.log` / 无 `patch syms` 行 | 2 处 |
| `H7.load_monitor` | **判据本身有 bug**：只在 `patch syms:` 行里找 `libart.so`/`libdl.so`，而这两行是 `load monitor allow` 前缀 ⇒ `verdict` **恒为 none** | 返回 `... verdict=none`（ok） |

所以 `H7` 之前**从来没有真正验证过加载监视**；`X1/X2` 在 via 不在容器时**必然**假 ok。

## 二、改动

| 文件 | 改动 |
| --- | --- |
| `probe/src/main/java/com/sandbox/probe/Report.java` | **机制兜底**：`Report.put` 统一判断 `value.startsWith("SKIPPED")` → `status=skipped`（一处覆盖 9 处）；`value` 保留原因，报告里能看到"为什么没跑" |
| `probe/src/main/java/com/sandbox/probe/ProbeSink.java` | `putSkipped(id, group, name, cause)` 重载：把 cause 写进 `value` |
| `probe/src/main/java/com/sandbox/probe/ProbeRunner.java` | ① X1/X2 未安装时**提前** `putSkipped(..., cause)`<br>② H7 改为扫 `load monitor allow` 行判 `arm/dl`；`verdict=none` 时：`lm=0` → skipped，`lm=1` → **fail**（`加载监视未生效: patch=N allow=M lm=1`）<br>③ 新增 `readProp()`（`getprop`）读 `debug.nextvm.loadMonitor` |

## 三、判据变化（重要）

| 场景 | 修前 | 修后 |
| --- | --- | --- |
| via 不在容器 | X1/X2 = **ok**（假） | X1/X2 = **skipped**（带 cause） |
| `lm=1` 且加载监视没生效 | H7 = **ok**（假） | H7 = **fail** |
| `lm=0`（实验配置） | H7 = ok | H7 = **skipped** |
| `lm=1` 且 M1/M2 都放行 | H7 = ok | H7 = ok（`verdict=both`） |

⇒ **"ok=100" 从此可信**：skipped 不再混进 ok。

## 四、风险与回退

| 风险 | 说明 |
| --- | --- |
| 历史报告的 `ok` 数会下降 | 这是**修正**不是回归：原来虚高的 2（X1/X2）+ 可能 1（H7）现在归位 |
| `H7` 变 fail 会让"全绿"变红 | 若容器真的没放行 M1/M2，本来就该红 |
| 回退 | `git revert <本提交>` |

## 五、验证

| 层 | 判据 |
| --- | --- |
| CI | `probe-build` success |
| 真机（via 不在容器） | `X1/X2 = skipped`（value 含 `not installed`）、`H7 = ok(verdict=both)`、总数仍 105 |
| 真机（via 在容器） | `X1/X2 = ok`（dispatched） |
