# WvMimeExperiments（MIME 类 WebView 实验）

## 职责

承载 **MIME 判定**这一类 WebView 实验（W2 / W14 / W16 / W19 / W11 迁移目标）。
自包含：提供 `loadAndReadMime`（加载 + 读 `document.contentType` 与 body 长度），
不依赖 `WebViewProbeActivity` 的 `Next` 链，便于逐个迁移。

不负责：建 WebView、准备文件、决定路径（走 `WvPaths`）。

## 函数

| 签名 | 作用 |
| --- | --- |
| `loadAndReadMime(WebView, String url, ValueCallback<String>)` | 设 `WebViewClient` → `loadUrl` → `onPageFinished` 里 `evaluateJavascript` 读 `contentType|bodyLen` |
| `runSandbox(WebView, File, WvRunner.Sink)` | **W2**：真实沙箱路径（`getFilesDir()` 下）→ 输出 `W2 url=…` / `W2 result=…` |

> **Sink 统一用 `WvRunner.Sink`**（2026-12-14 修正：原来自己定义了 `Sink` 接口，已删除）。

- JS 口径：`document.contentType + '|' + document.body.innerText.length`（与既有 W 系列一致）。

## 偏差登记

无（观测工具）。**注意口径**：`contentType` 是 Chromium 根据 `response.mime_type` 决定的，
不是 Java `MimeTypeMap` 的结果 —— 这也是为什么用它当判据。

## 约束与坑

- `loadAndReadMime` 会**替换** WebView 的 `WebViewClient`（这是实验需要：要自己的 `onPageFinished`）。
  **不要**在 via 场景用 —— 探针自己跑没问题。
- 必须在主线程调用 `loadUrl`（Android WebView 约束）。
- `onPageFinished` 是异步的：调用方必须把后续实验放到回调里（或独立等待），不能靠顺序代码。
- 当前只有 W2；W14/W16/W19/W11 待迁（同一模式：换 url / 换期望）。
