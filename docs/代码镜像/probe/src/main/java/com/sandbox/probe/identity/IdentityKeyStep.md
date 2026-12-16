# IdentityKeyStep.java

## 职责

- 负责：输出 `ID …` 全量设备身份快照（权限、Settings、Build、Telephony、订阅、WiFi/网卡、厂商包存在性）。
- 不负责：`PKG begin/end` 那 5 个包的快照（`PackageKeyStep`）、OAID 通道（`OaidStack`）。

## 函数

| 签名 | 作用 | 副作用 / 前提 |
| --- | --- | --- |
| `run(wv, next)` | 执行 `probe()` 后调 `next` | 只读；异常兜底为一行 `ID EX=…` |

## 偏差登记

| 偏差 | 原因 | 类型 | 观测 |
| --- | --- | --- | --- |
| 从 `WebViewProbeActivity.probeIdentityKey` 原样搬出（2026-12-15） | 栈式执行 + 按职责拆文件 | 等价搬迁（输出行文逐字一致） | 同一设备对比 `ID ` 行 |
| `pkgCall` 在本类与 `PackageKeyStep` 重复一份 | 保持两处搬运零依赖；后续可抽公共 util | 中性偏差 | 后续重构 |

## 约束与坑

- 输出前缀 `ID `；行文与搬迁前逐字一致（基线：`probe-reports/host-oaid-b9ae0e9.txt`）。
- `maskId`（`private static`）保留原规则：≤6 位直接显示，长值 `lenN:前2****后2`。
- 不写 `GuestBreadcrumb`。
