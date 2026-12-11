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
| `baseline-552280b.txt`（143 行） | **重要测试参考**：阶段一 1.2 拆分后 | 12/12 |
| `baseline-972e6d5.txt`（108 行） | **成功证据 + 当前 CI 默认基线**：1.1 + M3-1 落地后 | 12/12 |
| `../输出/记录/证据-golden-46cb88a.txt`（116 行） | **过程证据**：M3-2 影子双写 + D-1′ 后 | **10/12**（缺 `not-rewritten.self-start` / `task.shared-note`） |

**为什么 `baseline-972e6d5` 仍是 CI 基线**：它是"阶段一 + M3-1 完成"的稳定点，12 条齐全；
`46cb88a` 是重构中间态，采集场景不全（缺 2 条），**不能当基线**（否则 CI 会因"MISSING"误报回归）。

## 二、采集前提（**不满足会缺契约，别误判成回归**）

| 契约 | 需要什么前提 | 不满足时的现象 |
| --- | --- | --- |
| `hook.bind-begin` / `bind-stubAllocator` / `bind-onGuestStarted` | **容器刚重启**（`initialize()` 才会跑 `bindEngineHooks()`） | 三条全 MISSING |
| `hook.adopted-orphan` / `adopt-scan` | 有**活孤儿**（进程在、租约/内存态丢）—— 重启容器最容易造：`am force-stop` **杀不掉 guest 进程**（见交接 §6.4） | `adopted-orphan` MISSING |
| `rewritten.cross-guest` / `not-rewritten.self-start` | 已有 guest（`mark.via`）+ 探针 | 两条 MISSING |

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
