# WvChromiumDirsExperiment（E8：Chromium 用哪些目录判「app 数据区」）

## 职责

逐个打印 **Chromium 会用来判断「文件是否在 app 数据区」的那组目录**，并算它们与
`/data/user/0/com.nextvm.app/files/wvprobe18.html` 的 `startsWith` 关系。

**源码依据**（`base/android/java/src/org/chromium/base/PathUtils.java`，126 tag）：

```java
dataDir  = appContext.getDir(sDataDirectorySuffix, Context.MODE_PRIVATE);   // ← 走 Context.getDir
cacheDir = appContext.getCacheDir();
```

⇒ 容器 override 了 `Context.getDir()`（`VirtualContext L199`），所以要把 `getDir(...)` 纳入观测。

## 函数

| 签名 | 作用 |
| --- | --- |
| `WvChromiumDirsExperiment(Context, WvRunner.Sink)` | 构造 |
| `run(WebView, Runnable onDone)` | 同步打印各目录 → `E8 done` → `onDone` |

打印的目录（每个一行 `E8.<tag> path=… exists=… urlStartsWith=…`）：

`getDir("chrome")` / `getDir("webview")` / `getFilesDir` / `getCacheDir` / `getCodeCacheDir` /
`getDataDir` / `getDatabasePath("x")` / `getExternalFilesDir(null)` / `getExternalCacheDir` /
`getExternalMediaDirs[0]`。

## 偏差登记

- 判据里的 URL 固定为 `/data/user/0/com.nextvm.app/files/wvprobe18.html`（= W18 的路径，已知 `text/plain`）。
- `getDir("chrome")` 是 `PathUtils.getDataDirectory()` 的**默认 suffix**；WebView 可能用别的 suffix
  （`setDataDirectorySuffix`），所以同时打印 `getDir("webview")`。

## 约束与坑

- **同步**执行，不加载 WebView（`loadUrl`）—— 只读目录值。
- 接在 E7 之后（回调链最后一环），随后 `dumpReportToLogcat()`。
