# StateProbe（core/virtualization/diagnostics/probe/StateProbe.kt）

> 2026-12-12 R-3 批 A：从 `lifecycle/` 移到 `diagnostics/probe/`（`DiagSuspendGate` 同时抽到 `diagnostics/` 根）。
> 本轮补上一直缺的镜像文档。

## 职责

**负责**：`v38` 只读反射采样 —— 联通启动 stall 的**运行时状态**（三个 SharedPreference 布尔、`Activity.isTaskRoot()`、`SoulPermission.getTopActivity()`、广告 SDK 单例是否建过、AMS 代理身份、线程名单）。

**不负责**：修复/改写 guest 状态（纯读）、栈转储（`GuestMemoryDump`）、方法追踪（`trace/`）。

## 函数

| 签名 | 作用 | 前提 / 副作用 |
| --- | --- | --- |
| `schedule(packageName, filesDir)` | 起延迟线程，在 +2/+7/+15/+30s 采样 | 只对联通包生效；每进程一次 |
| `sample(dir, name, label)`（private） | 一次采样并追加写 `stateprobe-<pid>.log` | 每步单独 try/catch，失败记为数据 |
| `boolField` / `objField` / `findField`（private） | 反射读字段 | 只读 |
| `describeDisposable` / `describeAms`（private） | 描述 disposable 单例与 AMS 代理的身份 | 只读 |
| `threadNamesNoSuspend()`（private） | **不 suspend 任何线程**地列线程名（走 root ThreadGroup 枚举） | 关键：`getAllStackTraces()` 曾让 guest SIGABRT |
| `readGateKeys(...)`（private） | 用 guest 自己的 `H.d` 解密 gate key 密文 | 调用一次 guest 方法（副作用仅限 H.d 本身） |
| （同文件曾定义 `DiagSuspendGate`） | 已抽出到 `diagnostics/DiagSuspendGate.kt` | 见该文档 |

## 偏差登记

| 偏差 | 为什么 | 类型 | 观测 |
| --- | --- | --- | --- |
| 包 `lifecycle` → `diagnostics.probe` | 它是只读观测（规则 14 的 `probe/`），不属于 guest 生命周期 | 结构性偏差（等价，只改 package 与 import） | `check-imports` 通过 |
| `DiagSuspendGate` 抽出到 `diagnostics/` | 移动后 `diagnostics.dump` 会反向依赖 `diagnostics.probe`；两边共用一把锁 | 结构性偏差（等价） | `DiagSuspendGate.md` |
| 线程名走 root ThreadGroup 枚举 | `Thread.getAllStackTraces()` suspend 全线程，与 stackdump 并发时让 guest SIGABRT | 必要偏差 | 日志里线程名单仍完整 |
| gate key 以密文常量内联 | 明文会让这段代码变成"记录 guest 密钥"，密文由 guest 自己的 `H.d` 解 | 必要偏差 | 代码里只有 `G7C8…` 形式常量 |

## 约束与坑

1. **严格只读**：除了 `getTopActivity` / `isTaskRoot` 这类 getter 与 `H.d` 解密，不调 guest 任何方法。
2. **每个采样点独立 try/catch**：一次失败不能让后续采样全挂。
3. **只对联通包跑**：全量采样会拖慢启动（4 个采样点 × 每次几十个反射调用）。
4. **输出走 `DiagFiles.stateProbe(pid)`**：不要在代码里硬写文件名（规则 20 的 TSV 三件套）。
