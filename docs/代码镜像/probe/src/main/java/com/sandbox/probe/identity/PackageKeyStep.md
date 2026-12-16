# PackageKeyStep.java

## 职责

- 负责：关键包可见性快照（`PKG begin` / 5 个包 / `PKG end`）。
- 不负责：ID 快照里的厂商包存在性（在 `IdentityKeyStep` 内）。

## 函数

| 签名 | 作用 | 副作用 / 前提 |
| --- | --- | --- |
| `run(wv, next)` | 输出 PKG 行后调 `next` | 只读；`getPackageInfo` 异常记 `EX=` |

## 偏差登记

| 偏差 | 原因 | 类型 | 观测 |
| --- | --- | --- | --- |
| 从 `WebViewProbeActivity.probePackageKey`/`pkgCall` 原样搬出 | 栈式执行 + 按职责拆文件 | 等价搬迁 | 同一设备对比 `PKG ` 行 |

## 约束与坑

- 输出行文与搬迁前逐字一致；`pkgCall` 与 `IdentityKeyStep` 的那份是两处副本。
