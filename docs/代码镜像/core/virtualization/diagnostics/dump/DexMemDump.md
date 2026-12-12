# DexMemDump（core/virtualization/diagnostics/dump/DexMemDump.kt）

> 2026-12-12 R-3 批 A：从 `lifecycle/` 移到 `diagnostics/dump/`。本轮补上一直缺的镜像文档。

## 职责

**负责**：把**本进程内存里**的 dex 镜像落盘（`v37` option B）—— 加固壳（SecNeo）会在运行时把 APK 里的方法体还原到内存，磁盘上的 dex 是空壳，所以只能从内存 dump。

**不负责**：内存区间枚举之外的解析（不做反编译）、线程栈转储（`GuestMemoryDump`）、`/proc/maps` 快照（`MapsSnapshot`）。

## 函数

| 签名 | 作用 | 前提 / 副作用 |
| --- | --- | --- |
| `schedule(packageName, filesDir)` | 起延迟线程，两次 pass（bind 后 +4s / +26s） | 只对 `com.sinovatech.unicom.ui` 生效；每进程一次 |
| `runPass(pid, dir, logName, tag)`（private） | 一次完整 dump：枚举内存区间 → 扫 dex 魔数 → 按 `file_size` 截取 → 写盘 → 记 FNV-1a | 读自身进程内存，不写 guest 数据 |
| `listRegions()`（private） | 解析 `/proc/self/maps` 得到可读区间 | 只读 |
| `dexFileSizeAt(b, off, avail)`（private） | 从 dex header 的 `file_size`（偏移 0x20，u32le）判有效长度 | 越界返回 -1 |
| `u32le` / `fnv1a` / `containsBytes`（private） | 小工具（读 u32、算指纹、子串查找） | 纯函数 |

## 偏差登记

| 偏差 | 为什么 | 类型 | 观测 |
| --- | --- | --- | --- |
| 包 `lifecycle` → `diagnostics.dump` | 它是诊断产物（把内存 dex 落盘供离线分析），不属于 guest 生命周期 | 结构性偏差（等价，只改 package 与 import） | `check-imports` 通过 |
| 只对联通包触发 | 那是当时唯一需要 dump 的加固样本；全量 dump 会产生几十 MB | 必要偏差 | `GuestBindBackgroundTasks` 里按包名判断 |
| 输出文件名 `dexmem-<pid>-<pass>.log` 之外的 `.dex` 产物写入 guest `files/` | 供 `adb pull` 后离线反编译 | 中性偏差 | 文件名走 `DiagFiles` |

## 约束与坑

1. **两次 pass 是刻意的**（+4s / +26s）：壳的还原发生在启动后不同阶段，一次 dump 拿不全。
2. **`file_size` 必须校验**：内存里 dex 是连续映射，但相邻区间可能不是同一个 dex；不校验会写出几百 MB 的垃圾。
3. **不要在主线程跑**：`/proc/self/maps` + 大块内存扫描是毫秒到百毫秒级。
4. **dump 出来的是**加固还原后的代码**，属于敏感产物**：只留在设备 `files/`，不要进仓库、不要进 release。
