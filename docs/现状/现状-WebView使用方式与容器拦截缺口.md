# 现状：WebView 使用方式与容器拦截缺口（2026-12-14）

> 用户要求：「调查相关 api，怀疑有 WebView 调用方法容器没有拦截导致失败」+「寻找将 WebView 使用方式放在一起的文档」。
> 结论：**容器对 WebView 的介入只有两处（provider 预热/见证），`loadUrl`/`WebSettings`/`WebViewClient`/`MimeTypeMap` 一个都没拦截**。

---

## 一、WebView 的使用方式（API 面）与容器现状

### 1.1 加载入口

| API | 容器是否介入 | 备注 |
| --- | --- | --- |
| `WebView.loadUrl(String)` | ❌ **无** | via 走这条（`loadUrl("file://" + getFilesDir() + "/homepage2.html")`） |
| `WebView.loadUrl(String, Map)` | ❌ 无 | |
| `WebView.loadDataWithBaseURL(...)` | ❌ 无 | |
| `WebView.loadData(...)` | ❌ 无 | |
| `WebView.postUrl(...)` | ❌ 无 | |

### 1.2 配置（WebSettings）

| API | 容器是否介入 | 实测值（探针 E7 会打） |
| --- | --- | --- |
| `setAllowFileAccess` | ❌ 无 | 探针自己设过 true；via 由 `loadFile()` 才设 |
| `setAllowFileAccessFromFileURLs` | ❌ 无 | — |
| `setAllowUniversalAccessFromFileURLs` | ❌ 无 | — |
| `setJavaScriptEnabled` / `setDomStorageEnabled` / `setDatabaseEnabled` | ❌ 无 | — |
| `setDataDirectorySuffix`（`WebView` 静态） | ❌ 无 | W33 实测 `getDataDirectorySuffix()=null` |

### 1.3 回调（WebViewClient / WebChromeClient）

| API | 容器是否介入 | 说明 |
| --- | --- | --- |
| `WebViewClient.shouldInterceptRequest` | ❌ **无** | W11 证明探针自己能在这里返回 `text/html` 修好 MIME；容器没有包它 |
| `shouldOverrideUrlLoading` / `onPageStarted` / `onPageFinished` / `onReceivedError` | ❌ 无 | |

### 1.4 其它 WebView 相关类/入口

| API | 容器是否介入 |
| --- | --- |
| `WebViewFactory.getProvider()` | ✅ **`WebViewWarmup` / `WebViewWatch`**（只做 provider 双注册崩溃的预热与见证） |
| `WebViewFactory.getDataDirectorySuffix()` | ❌（W33 实测 null） |
| `android.webkit.MimeTypeMap` | ❌ 无 |
| `WebResourceResponse` | ❌ 无 |
| `android.webkit.WebStorage` / `CookieManager` | ❌ 无 |
| `WebView.getContext()` / `getApplicationContext()` | 间接（VirtualContext 已 override） |

---

## 二、容器对 WebView 的介入"全集"（代码为证）

| 文件 | 做什么 | 与 MIME 有关？ |
| --- | --- | --- |
| `core/virtualization/webview/WebViewWarmup.kt` | 预热 `WebViewFactory`；对齐 `LoadedApk` 的 dataDir 与 provider registry（防双注册崩溃） | ❌ |
| `core/virtualization/webview/WebViewWatch.kt` | 只读见证 provider 状态（写 `webviewwatch-<pid>.log`） | ❌ |

`grep 'android/webkit/WebView' | 'loadUrl' | 'WebView.class'` 全仓库 → **只命中这两个文件**。

**⇒ 用户的怀疑方向成立：WebView 调用链上"容器没有拦截"是事实（整体没做，不是漏了某一个）。**

---

## 三、那"没拦截"会怎么导致 `text/plain`？

WebView 的 MIME 判定发生在 **Chromium（browser 进程 = app 进程）**，它**通过 `Context` 拿目录**来判断
「文件是否在 app 自己的数据区」。**这些 Context API 才是容器改过的东西** —— 逐个列出：

| Context API | 容器行为 | 当前值（探针，容器 `ad79f66`） |
| --- | --- | --- |
| `getDataDir()` | **override** → 合成（pathFidelity 时） | `/data/user/0/com.sandbox.probe`（**不存在**） |
| `ApplicationInfo.dataDir` | 被 `VirtualContext.getApplicationInfo` 覆盖 | `/data/user/0/com.sandbox.probe` |
| **`getFilesDir()`** | override → 沙箱真路径 | `/data/user/0/com.nextvm.app/files/virtual/data/<inst>/files` |
| `getCacheDir()` / `getCodeCacheDir()` | override → 沙箱真路径 | `<appDir>/cache` 等 |
| **`getDir(name, mode)`**（**Chromium 的 `PathUtils.getDataDirectory` 用 `getDir("chrome")`**） | override → `<appDir>/app_<name>`（**真实**） | 未单独记录值 |
| `getExternalFilesDir()` / `getExternalCacheDir()` / `getExternalMediaDirs()` | override | — |
| `getPackageName()` | override → guest | `com.sandbox.probe` |
| `getOpPackageName()` | ❌ 不改 → 宿主 | `com.nextvm.app` |
| `getResources()` / `getAssets()` | override → guest | — |
| `getDatabasePath(name)` | override | — |

**⇒ 最可疑的一条：`Context.getDir("chrome", MODE_PRIVATE)`**（Chromium `PathUtils.getDataDirectory` 的实现），
探针**还没单独测过它的值与 Chromium 的实际用法**。

### 3.1 已排除 / 仍未定

| 假设 | 状态 |
| --- | --- |
| `getDataDir()` 是判据（v147 的说法） | ❌ W36：URL 与 dataDir 的 `startsWith = false`，仍 `text/plain` |
| `realpath` 失败（M5'/M6'） | ❌ E1：realpath 成功 |
| 第二段子目录名（H-M7） | ❌ E2：`vsdata`/`cache`/根 都 `text/plain` |
| **URL 是否在 `/data/` 的 app data 区** | ✅ E2 的 8 个数据点一致 |
| **Chromium 用哪一组目录判"app 数据区"** | ⚠️ **未定**（E8 要测） |

---

## 四、要补的调查（探针 E8 + 源码）

| # | 调查 | 探针/源码 |
| --- | --- | --- |
| **E8** | 打印 **Chromium 会用的那一组目录**：`getDir("chrome")`、`getFilesDir()`、`getCacheDir()`、`getCodeCacheDir()`、`getDir("webview")`、`getDatabasePath("x")`、`getDataDir()`、`getExternalFilesDir(null)`；并逐个算 `url.startsWith(dir)` | 新探针 `wv/WvChromiumDirsExperiment` |
| **S1** | Chromium 126 的 `PathUtils.getDataDirectory` / `PathUtils`（`base/android/java/.../PathUtils.java`）源码 | 抓 `base/android/java/src/org/chromium/base/PathUtils.java` |
| **S2** | Chromium 126 的 `AwContents`/`AwSettings` 用哪些 dir 判"app 内"（若可见） | 抓 `aw_settings.cc` 已看过；待查 `aw_contents.cc` |

**⇒ E8 + S1 能回答"容器改过的哪个 Context API 影响了 Chromium 的 MIME 判定"。**

---

## 五、一句话

| 问题 | 答案 |
| --- | --- |
| 容器拦截了哪些 WebView 调用？ | **只有 `WebViewFactory` 的 provider 预热/见证**（`WebViewWarmup`/`WebViewWatch`）；`loadUrl`/`WebSettings`/`WebViewClient`/`MimeTypeMap` **全无** |
| 这能解释 `text/plain` 吗？ | 不能直接解释 —— MIME 判定在 Chromium，它用的是 **Context 的目录 API**（我们改过的那些） |
| 下一步 | 测 **Chromium 到底用哪些目录**（E8 + `PathUtils.java` 源码），再对照哪个被容器改错 |
