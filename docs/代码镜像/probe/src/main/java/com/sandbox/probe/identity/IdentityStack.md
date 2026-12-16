# IdentityStack.java

## 职责

- 负责：建立 `ID` 栈（设备身份 → 包可见性 → OAID 子栈），供 `WebViewProbeActivity` 的根 `WvRunner` 以 `addGroup` 挂载。
- 不负责：具体探测逻辑（在各 Step 文件）、输出格式（不设 sink，不产生 BEGIN/END 行）。

## 函数

| 签名 | 作用 | 副作用 / 前提 |
| --- | --- | --- |
| `build(Activity, WvRunner.Sink): WvRunner` | 返回已 `add("IDkey"/"PKGkey"/"OAID")` 的 `WvRunner("ID")` | 纯构造；不设 sink |

## 偏差登记

| 偏差 | 原因 | 类型 | 观测 |
| --- | --- | --- | --- |
| 从 `runAll` 直调改为栈步骤 | 用户要求探针栈式执行（2026-12-14 约定）；`only` 开关可控制 ID 组 | 行为变更（调度方式，输出内容不变） | `WVP` 输出中 ID/PKG/OAID 行内容一致；顺序移到 W0 之后 |

## 约束与坑

- **不调用 `sink(...)`**：否则多出 `BEGIN/END` 行，改变旧结果行文。
- 步骤 label：`IDkey` / `PKGkey` / `OAID`（`--es only` 可用）。
- 不需要 WebView 参数（`wv` 可为 null；由根 runner 传入）。
