# WvSettingsExperiment（E7：WebSettings 开关）

## 职责

排除「file access 相关 settings」这个方向：
对同一路径 `/data/user/0/com.nextvm.app/files/e7_settings.html` 做两次 `loadUrl`：

1. **当前 settings**（只打印值）
2. 显式 `setAllowFileAccess(true)` / `setAllowFileAccessFromFileURLs(true)` / `setAllowUniversalAccessFromFileURLs(true)` 后再测

| 结果 | 含义 |
| --- | --- |
| ② 变 `text/html` | 根因是 settings → 可在容器侧给 WebView 设这些值 |
| ② 仍 `text/plain` | settings 无关 → 排除该方向 |

## 函数

| 签名 | 作用 |
| --- | --- |
| `WvSettingsExperiment(Context, WvRunner.Sink)` | 构造 |
| `run(WebView, Runnable onDone)` | 写文件 → 记录 before 值 → load → 改 settings → 记录 after 值 → load → 输出 `E7 done` → `onDone` |

## 偏差登记

无（观测工具）。`setAllowFileAccessFromFileURLs` / `setAllowUniversalAccessFromFileURLs` 在 API 30+ 已 deprecated，
但仍可调用；本实验只为排除。

## 约束与坑

- 会**修改 WebView 的 settings**（改了之后不再恢复）—— 这是 E 系列的**最后一个**实验，不影响前面的。
- 经 `WvMimeExperiments.loadAndReadMime` 替换 `WebViewClient`。
- 回调链：E2 → E3 → E4 → E7 → `dumpReportToLogcat()`（已改掉 `postDelayed` 猜时间）。
