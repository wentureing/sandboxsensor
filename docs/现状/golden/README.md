# golden 基线（`docs/现状/golden/`）

> 用途：真机采集的 golden 样本入库，CI 只校验契约（`tools/lint/check-golden-contract.mjs`），**不需要设备**。
> **两份基线并存，不是"新版替代旧版"** —— 定位不同，见下。

## 一、两份基线

| 文件 | 定位 | 采集前提 | 契约 | 用途 |
| --- | --- | --- | --- | --- |
| **`baseline-552280b.txt`** | **重要测试参考**（143 行） | 容器重启后 + 有活孤儿 | 12/12 | 阶段一 §1.2（`handleStartActivity` 拆分）后的完整样本；**对照基准**，不要删 |
| **`baseline-972e6d5.txt`** | **成功证据**（108 行） | 同上 | 12/12 | 阶段一 §1.1（`bindEngineHooks`）+ M3-1（三个新类）落地后的样本；证明"零行为影响" |

**为什么两版不能互相替代**：

- `552280b` 是"拆分 1.2 完成、1.1 未做"的状态 —— 它证明了**拆分本身**零行为影响；
- `972e6d5` 是"1.1 + M3-1 也在"的状态 —— 它证明了**注入收敛与新增状态类**零行为影响；
- 两者的 A 类契约**逐条相同**，数量差异（`bind-*` 8 处 vs 5 处、`adopted-orphan` 3 处 vs 2 处）属于 B 类"数量变化"，**不判定**。

> ⚠️ **CI 默认行为**：`check-golden-contract.mjs` 的 `pickLatestGolden()` 按文件名排序取最后一份 ⇒ 现在默认校验 `baseline-972e6d5.txt`。
> 想比旧版时显式传路径：`node tools/lint/check-golden-contract.mjs docs/现状/golden/baseline-552280b.txt`。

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
