# WvRunner（探针 WebView 实验清单与执行）

## 职责

WebView 实验的**清单 + 调度**（无 View 代码）。结果通过 `Sink` 回调给 UI/文件/logcat。
**当前为空骨架**（2026-12-13）：功能待从 `WebViewProbeActivity` 按测试类型逐批搬入。

不负责：画界面、写输出通道、决定路径（走 `WvPaths`）。

## 函数

| 签名 | 作用 |
| --- | --- |
| `WvRunner(Context ctx, Sink sink)` | 构造；`sink` 是唯一输出口 |
| `experiments()` | 返回当前登记的实验列表（供 UI 展示） |
| `runAll()` | **TODO**：按回归必需清单搬入 W 系列 + 新增 E 系列 |

## 偏差登记

不适用（未涉及 AOSP 行为）。

## 约束与坑

- 迁移期**旧类保留**：`WebViewProbeActivity` 仍按原路径跑，本类先不接管；
  搬一类 → 接线一类 → 旧方法标 `@Deprecated` 但**不删**（用户 2026-12-13 要求"慢慢废除"）。
- 执行逻辑**不得**碰 `LinearLayout`/`TextView` —— 否则又回到"UI 与实验耦合"的老问题。
- `runAll()` 目前留空，调用它不会产生任何输出，**不要**把它接进 `WebViewProbeActivity` 的主链路。
