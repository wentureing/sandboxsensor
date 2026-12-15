# golden 基线（`docs/现状/golden/`）

> 用途：真机采集的 golden 样本入库，CI 只校验契约（`tools/lint/check-golden-contract.mjs`），**不需要设备**。
> **两份基线并存，不是"新版替代旧版"** —— 定位不同，见下。

## 一、两类文件（**2026-12-11 起**）

| 前缀 | 目录 | 用途 | 会不会被 CI 选中 |
| --- | --- | --- | --- |
| **`baseline-<sha>.txt`** | `docs/现状/golden/` | **基线**：稳定版本、12 条契约齐全，用于 CI 对照与回归 | ✅ `pickLatestGolden()` 按文件名排序取最后一份 |
| **`证据-golden-<sha>.txt`** | `docs/输出/记录/` | **过程证据**：重构中间版本的采集结果，只证明"那一刻行为长这样" | ❌ 不在 golden 目录，CI 不会选它 |

**规则（用户 2026-12-11）**：

1. **golden 必须与 git 版本对应** —— 文件名 `<sha>` 就是采集时的容器 commit；
2. **不要用重构中的 golden 当基线** —— 重构中间的版本（如 `46cb88a`）只作证据，
   因为它的场景可能不全（本次缺 2 条契约），且下一批改动后马上又变；
3. 只有**阶段收尾/里程碑**那一刻的采集，才升格为 `baseline-*` 并更新 CI 默认基线。

### 1.1 现有文件

| 文件 | 定位 | 契约 |
| --- | --- | --- |
| **`baseline-082a050-javaio1.txt`**（134 行，**当前 CI 默认基线**） | 容器 `082a050`（native 目录化 T0–T8c 完成），`debug.nextvm.javaIo=1` | 12/12 |
| **`baseline-082a050-javaio0.txt`**（113 行） | 同一容器，`debug.nextvm.javaIo=0`（默认发布态） | 12/12 |
| `../输出/记录/证据-golden-46cb88a.txt`（116 行） | 过程证据（M3-2 影子双写后） | 10/12（缺 2 条） |

**2026-12-15 更换基线**：旧 baseline（`972e6d5` / `552280b` / `507e49f` / `2e05104`）已移到
`docs/archive/已废弃-golden/`（**不再被 CI 选中**，见该目录 README）。
采集时**必须先把 via 重装回 slot 0**（`UNINSTALL --es pkg mark.via` → `INSTALL --es path /data/local/tmp/via.apk`）：
若 via 与 probe 都落在 `jsonSlot=1`，step3 会走成 `conflict: preempted by …` 而缺 **`task.shared-note`**（11/12）。

> 命名约定：`baseline-<容器 sha>-javaio{0,1}.txt`；`pickLatestGolden()` 按文件名排序取最后一份 →
> 当前选中 `-javaio1`。两份都保留，作为开/关两种开关态的对照基线。

## 二、采集前提（**不满足会缺契约，别误判成回归**）

| 契约 | 需要什么前提 | 不满足时的现象 |
| --- | --- | --- |
| `hook.bind-begin` / `bind-stubAllocator` / `bind-onGuestStarted` | **容器刚重启**（`initialize()` 才会跑 `bindEngineHooks()`） | 三条全 MISSING |
| `hook.adopted-orphan` / `adopt-scan` | 有**活孤儿**（进程在、租约/内存态丢）—— 重启容器最容易造：`am force-stop` **杀不掉 guest 进程**（见交接 §6.4） | `adopted-orphan` MISSING |
| `rewritten.cross-guest` / `not-rewritten.self-start` | 已有 guest（`mark.via`）+ 探针 | 两条 MISSING |
| **`task.shared-note`** | **via 在 slot 0、probe 在 slot 1**（两实例不能同槽，否则 step3 成 `conflict: preempted`） | 该条 MISSING（2026-12-15 踩过：都 `jsonSlot=1` → 11/12；重装 via 回 slot 0 后 12/12） |

**正确采集姿势**（2026-12-10 实测）：

```powershell
adb shell "am force-stop com.nextvm.app"     # 容器死，guest 进程仍在 ⇒ 天然活孤儿
Start-Sleep 3
adb shell "am start -n com.nextvm.app/.MainActivity"
Start-Sleep 14                               # 等 initialize + slot-ok
node tools/golden/collect-device-golden.mjs --out docs/现状/golden/baseline-<sha>.txt
node tools/lint/check-golden-contract.mjs docs/现状/golden/baseline-<sha>.txt   # 应 12/12
```

**踩过的坑**：不重启容器直接采 → 88 行、**缺 4 条**（`bind-*` 三条 + `adopted-orphan`），看起来像回归，实际是采集前提不满足。

## 三、归一化

脚本已把 `taskId` / `pid` / `instanceId` 的时间戳 / `seq` / `ts` / `token` / `flags` 替换为占位符。
**B 类行**（`tasks=N`、`numActivities=M`、task 条数与顺序）天然随历史残留变化，**只记录不判定**。
