# 记录：via 离线页面（`assets/simple.txt` / `error.html`）路径被修复的机制（2026-12-05）

- 触发：用户指出"via 的离线页面路径被修复"，并给出线索「8 个百度一下 + 2 个 bing」
- 定位：这两组搜索引擎条目来自 **via APK 的 `assets/simple.txt`（61 622 字节）**
- **结论**：修复的机制是 **`Application.getPackageName()` 从宿主变 guest**（不是 assets 本身）

## 一、线索对应的真实路径

`unzip -l` 查 via APK 的 assets：

| 路径 | 大小 | 作用 |
| --- | --- | --- |
| **`assets/simple.txt`** | **61 622** | **搜索引擎列表（8 个"百度一下" + 2 个 `bing`）** |
| **`assets/error.html`** | 479 | **离线错误页** |
| `assets/opensug2.js` | 1 242 | 搜索建议脚本 |
| `assets/logo.svg` | 664 | 首页 logo |
| `assets/dexopt/baseline.prof` | 1 080 | profile |

**⇒ 用户看到的 10 条搜索引擎 = via 从 `assets/simple.txt` 读出来的内置配置。**

## 二、`assets` 的读取链（wrap 前 / 后都是 guest）

`bindViaFrameworkLoadedApk` 内部的顺序：

```
1. makeApplication()
     ContextImpl appContext = ContextImpl.createAppContext(mActivityThread, hostLoadedApk)
     Application.attachBaseContext(appContext)  →  mBase = appContext
     此时 appContext.mResources = **宿主的** Resources

2. injectResourcesIntoContext(appContext, guestResources)        ← 关键
     ContextImpl.mResources = guestResources                     ← ★
     ContextImpl.mPackageInfo.mResources = guestResources
     ContextImpl.mTheme = null（强制用 guest 重建主题）

3. wrapBaseContext(application)
     Application.mBase = VirtualContext(base = appContext)   ← base 已含 guest Resources

4. initContentProviders / callApplicationOnCreate
```

**`VirtualContext` 的相关实现**（`core/sandbox/.../VirtualContext.kt`）：

```kotlin
private var guestResources: Resources? = null

override fun getResources(): Resources = guestResources ?: super.getResources()
override fun getAssets(): AssetManager = guestResources?.assets ?: super.getAssets()
```

**⇒ `application.getAssets()`**
→ `VirtualContext.getAssets()`（`guestResources` 为 null，因为 `wrapBaseContext` 没调 `setGuestResources`）
→ `super.getAssets()` → `appContext.getAssets()` → **`mResources.getAssets()` = guest assets** ✓

**⇒ assets 一直是 guest 的**（`injectResourcesIntoContext` 已经处理），wrap 前后没差异。

## 三、真正的修复点：`getPackageName()`

| | wrap 前 | wrap 后 |
| --- | --- | --- |
| `Application.getAssets()` | guest（`mResources` 已注入） | guest（同） |
| **`Application.getPackageName()`** | **宿主**（`ContextImpl.getPackageName()` → `LoadedApk.mPackageName`，被容器 patch 成宿主） | **guest** |

**⇒ 离线页面的路径如果是 via 用 `getApplicationContext().getPackageName()` 或
`getApplicationContext().getFilesDir()` 拼的，wrap 前会得到 `/data/data/com.nextvm.app/...`（宿主），
wrap 后得到 `/data/user/0/<沙箱>/.../mark.via...`（正确）。**

**这与用户观察到的"离线页面路径被修复"完全对应。**

## 四、为什么 `fs.stats` 是 0（找不到 native 路径日志）

`checks.log` 里：

```
S fs.stats bind:com.nextvm.app raw=mkdir=0/0/0 opendir=0/0/0 unlink=0/0/0 rename=0/0/0 logs=0
```

**两个现象都要解释**：

| 现象 | 解释 |
| --- | --- |
| `raw` 全 0 | **`assets` 的读取不走 libc `open`** —— `AssetManager` 用 `libandroidfw` 的内部实现（mmap/zip 索引），GOT hook 抓不到 |
| key 是 `bind:com.nextvm.app` | `fs.stats` 的 key 用的是 **bind 时的宿主进程名**（`Com.nextvm.app`），不是 guest 包名 —— 这是统计口径问题，不影响功能 |

**⇒ 想验证 assets 读取，不能靠 `fs.stats`**。可行的观测点只有：
- via 的 UI 表现（搜索引擎列表 = 10 条 ⇒ `simple.txt` 读到了）
- `Application.getPackageName()`（`env.app` 段，探针 `820124e` 已加）

## 五、验证方法（已就绪）

探针 `820124e` 新增的 `env.app` 段：

```json
"app": {
  "packageName": "…",           ← 期望 mark.via / com.sandbox.probe
  "baseContextClass": "…",      ← 期望 com.nextvm.core.sandbox.VirtualContext
  "identity": 30834668,
  "thread": "main"
}
```

**判据**：
- `env.app.packageName` = guest 且 `baseContextClass = VirtualContext` ⇒ wrap 在 `Application.onCreate` 前生效
- 若 `packageName` 是宿主 ⇒ wrap 没生效

## 六、`appBase-wr` 的时机已实测正确（via, v205）

breadcrumb-13249：

```
[+60ms] framework makeApplication enter
[+64ms] framework makeApplication exit app=mark.via.BrowserApp
[+65ms] appBase-wr OK mark.via_1796466339119 pkg=mark.via appId=30834668 vctxId=265719733
[+66ms] providers begin n=2 list=androidx.core.content.FileProvider,androidx.startup.InitializationProvider
[+70ms] provider ok androidx.core.content.FileProvider authority=mark.via.provider
[+74ms] provider ok androidx.startup.InitializationProvider authority=mark.via.androidx-startup
[+75ms] Application.onCreate enter mark.via.BrowserApp
[+94ms] Application.onCreate exit ok
```

**⇒ `appBase-wr`（+65ms）严格早于 `providers begin`（+66ms）与 `Application.onCreate`（+75ms）** —— 修复生效。

**并且 `Application.onCreate exit ok`（+94ms）说明 wrap 没有破坏 via 的启动。**

## 七、附带发现

| 项 | 观察 |
| --- | --- |
| via 沙箱目录完整 | `app_webview_mark.via` / `cache` / `files` / `shared_prefs` / `databases` / `external_files` / `external_cache` / `obb` / `sdcard` |
| WebView 缓存已写入 | `cache/webview_mark.via` = 6 760 KB，含 `Default` / `Crashpad` / `SafeBrowsing` / `font_unique_name_table.pb` |
| via 首页渲染 | 截图确认完整（logo + 搜索框 + 底部工具栏 + 标签"1"） |
| `checks.log` | 796 行，含 autofill / lifecycle / `fs.stats` —— **但没有路径平移（`open: A -> B`）记录**，因为 `debug.nextvm.*` 全部是空（用默认值），且 assets 读取不过 libc |
