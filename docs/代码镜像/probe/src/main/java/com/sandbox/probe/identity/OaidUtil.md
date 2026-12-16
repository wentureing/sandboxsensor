# OaidUtil.java

## 职责

- 负责：OAID 步骤共用工具 —— 异常短串 `ex`、`ResolveInfo` 摘要 `svc`、脱敏 `mask`、ContentProvider 单值查询 `queryValue`。
- 不负责：任何探测项顺序（各 Step 负责）。

## 函数

| 签名 | 作用 | 副作用 / 前提 |
| --- | --- | --- |
| `ex(Throwable): String` | `类型: message` | 纯函数 |
| `svc(ResolveInfo): String` | `pkg/cls` 或 `null` | 纯函数 |
| `mask(String): String` | ≤6 位原样；长值 `lenN:前2****后2`；全 0 标 `(allzero)` | 纯函数 |
| `queryValue(Activity, Sink, tag, uri, selArgs)` | 执行 query，输出 `cols=… rows=… value=…` | 读 ContentProvider；异常/空 cursor 各记一行 |

## 偏差登记

| 偏差 | 原因 | 类型 | 观测 |
| --- | --- | --- | --- |
| 从 `OaidProbe` 抽出公共方法 | 拆文件共享 | 等价搬迁 | 输出行文不变 |

## 约束与坑

- `queryValue` 用 try-with-resources 关闭 Cursor。
- `mask` 与 `IdentityKeyStep.maskId` 规则略有不同（`mask` 多 `(allzero)` 标注），二者不要混用。
