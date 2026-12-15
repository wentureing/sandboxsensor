# 已废弃 golden（2026-12-15 起）

> 现行基线与采集流程见 `../../现状/golden/README.md`。
> 本目录为**不再被 CI 选中**的旧 baseline（`pickLatestGolden()` 只扫 `docs/现状/golden/baseline-*.txt`）。

| 文件 | 说明 / 废弃原因 |
| --- | --- |
| `baseline-972e6d5.txt` | 旧 CI 默认基线（1.1 + M3-1 落地后，12/12）。2026-12-15 换为 `baseline-082a050-*`（目录化重构后 + 重装 via 回到 slot 0）后逐步废弃 |
| `baseline-552280b.txt` | 阶段一 1.2 拆分后（12/12），已被取代 |
| `baseline-507e49f.txt` | 更早基线，已被取代 |
| `baseline-2e05104.txt` | 更早基线，已被取代 |

**为什么整批替换**：2026-12-15 采集的两份新基线（`baseline-082a050-javaio1.txt` / `baseline-082a050-javaio0.txt`）
覆盖了当前容器（native 目录化 T0–T8c 完成、`082a050`），且分别对应 `debug.nextvm.javaIo=1/0` 两种开关态；
旧基线对应的容器版本已不再部署，继续留在 golden 目录只会让 `pickLatestGolden()` 选错。
