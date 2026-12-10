# 调查：via 主页与离线页面的完整过程记录（2026-11-28，暂不修复）

> 用户要求：**主页异常可能与"容器危害了主页 CSS/HTML 生成"有关，本轮只记录过程，不修复。**
> 本文按时间顺序记录每一次操作、证据与当时结论；**结论会标注是否已被后一次证据推翻**。

---

## 一、现象时间线（同一天，全都发生在 B 态=内容目录外部化之后）

| 时刻 | 现象 | 当时的容器/状态 |
| --- | --- | --- |
| 22:12 之前 | via 主页**显示 HTML 源码**（`text/plain`） | 现状 `SANDBOX_REAL`：`getFilesDir()` 含宿主包名 |
| 22:12 | **主页正常渲染**（B 态刚生效） | `1.0.0-963e3fe`，`getFilesDir() -> /storage/emulated/0/vsandbox/mark.via/files` |
| 22:23 / 22:41 | 保存网页**成功**（`.mht` 落在 `external_files/offline/`，592–676 KB） | 同上 |
| 22:44 | 保存**失败**（offline 无新文件；favicons 写入报 `ENOENT`） | **我刚 `install -r` 装过 #154** |
| 22:45 | 我 `rm -rf /storage/emulated/0/vsandbox`（想让容器重建目录） | — |
| 22:47 | **白屏** | 恢复 vsandbox 用**沙箱旧副本**（11-27 生成） |
| 22:48 | **样式全乱**（元素挤左上角） | 旧副本 HTML 里 CSS 是**沙箱私有路径** |
| 22:48 | 页面恢复**正常** | 我把 HTML 的 `<link href>` 改成相对路径 |
| 22:59 | **干净安装**后主页**空白** | 容器 `1.0.0-0f59779`，`uninstall` + `install` + 补授权 |
| 23:00 | 清空 vsandbox 后重启 via：**只生成 `.nomedia` + `webviewwatch-*.log`**，**没有 homepage2.html / homepage.css** | 同上 |

---

## 二、已确证的事实（有证据）

### 2.1 B 态在这个场景下"写"是通的

| 证据 | 内容 |
| --- | --- |
| `getFilesDir -> /storage/emulated/0/vsandbox/mark.via/files` | VirtualContext 的 B 态 getter 生效 |
| `open ... err=0 path=/storage/emulated/0/vsandbox/mark.via/files/webviewwatch-16398.log` | **via 进程能写 vsandbox** |
| 22:12/22:23/22:25/22:41 的 4 个 `.mht`（592–676 KB，MHT 头完整） | 保存网页**文件写入成功** |

### 2.2 "22:44 保存失败"的真因是 **AppOps 被 `install -r` 重置**，不是目录权限

| 证据 | 内容 |
| --- | --- |
| `appops get … MANAGE_EXTERNAL_STORAGE` → `allow; time=+36s936ms ago` | 说明**之前被重置过**，刚被重设 |
| `run-as` 访问 vsandbox → `Permission denied`，但 `chmod -R 0777` **无效**（仍 0770） | `run-as` 是 `runas_app` 域（AGENTS 已明确**不能**用它判 app 权限）；FUSE 上 chmod 无效 |
| via 进程自身写同一目录 `err=0` | **app 权限是通的** |

⇒ 结论：**`install -r` 会重置 AppOps，装完必须 `appops set … MANAGE_EXTERNAL_STORAGE allow` 并 `pm grant` 存储权限。**

### 2.3 目录属主 `10000:1023(media_rw)` + 0770 是 **FUSE 的正常代理视图**

- via（u0_a389 / 10389）不是 owner 也不在 media_rw 组，但**实际能写**；
- 因此"属主不是自己"**不能**作为"无权限"的判据。

### 2.4 via 主页 HTML 会**把生成时的 `getFilesDir()` 绝对路径写进 `<link href>`**

```
<link rel="stylesheet" href="/data/user/0/com.nextvm.app/files/virtual/data/mark.via_*/files/homepage.css">
```

- 这是 **11-27 在沙箱形态下生成**的 HTML；
- WebView 渲染在 **isolated 进程**（`com.google.android.webview:sandboxed_process0`，uid 99784），访问 `/data/user/0/com.nextvm.app/` 受限 ⇒ **CSS 丢失 ⇒ 样式全乱**；
- 改成相对路径 `href="homepage.css"` 后恢复——**但这是绕过，不是根治**（用户已要求：不要靠改 HTML/CSS 兜底）。

### 2.5 **干净安装后 via 不生成主页文件**（本轮最关键的新证据）

操作：`uninstall` 容器 → `install 0f59779` → 补 `MANAGE_EXTERNAL_STORAGE` + `READ/WRITE_EXTERNAL_STORAGE` → 启动容器 10s → `INSTALL via.apk` → `LAUNCH via` →
再 `rm -rf /storage/emulated/0/vsandbox` → 重启 via（15s）。

结果：

```
/storage/emulated/0/vsandbox/mark.via/files/
  .nomedia                0 B     23:00
  webviewwatch-5845.log   30245 B 23:00
```

⇒ **没有 `homepage2.html`、没有 `homepage.css`、没有 `features`** ⇒ 主页（内容区）**空白**。

对比：沙箱形态下 `<instance>/files/` 里曾经有 `homepage2.html`(6381)、`homepage.css`(5661)、`features`(751)。

**这条把矛头指向"via 从 APK assets 释放主页资源这一步在容器里失败/未执行"**——即用户判断的
**"容器可能危害了主页 CSS/HTML 生成"**。

### 2.6 离线页面列表**不是**靠 `via` 数据库，也不是靠简单文件扫描

| 证据 | 内容 |
| --- | --- |
| `via` 库只有 8 张表（`bookmark_folders/bookmark_items/bookmarks/favorites/history/settings/tabs`），**无离线页面表** | 全库所有列扫 `offline`/`.mht`/`fileUri` **零命中** |
| 打开离线页面列表时，`libc-trace` **零 offline/opendir 记录** | 当时 `libcTrace` **只埋了 `open/openat`** ⇒ 对 `File.listFiles()`（走 `opendir`）**不可见**，此结论**不作数** |
| dex 里 `OfflinePage{fileUri=` 只出现 1 次 | via 高度混淆，无法从字符串逆出列表实现 |

---

## 三、尚未查清（下一轮的方向）

| # | 问题 | 已知线索 | 计划 |
| --- | --- | --- | --- |
| 1 | **via 为什么不在 vsandbox 生成 homepage2.html / homepage.css？** | 清空后重启只产生 `.nomedia` + 日志；沙箱形态下曾有这些文件 | 检查 via 的 assets 释放路径（`AssetManager.open` / `getAssets()`）；用 `libcTrace` 的 `open` 埋点看它是否尝试读 APK 内的 `assets/homepage*`；确认是否被容器对 `AssetManager`/APK 路径的处理影响 |
| 2 | 离线页面列表的数据源 | 不是 DB、不是普通文件扫描（但 `opendir` 未观测） | 新容器已把 `access`/`stat`/`lstat`/`opendir` 埋点加进 `libcTrace`（`f1b7cff`），下一步在 `openDiag=1` 下打开列表页，直接看它 `opendir` 哪个目录、`access/stat` 判断哪个路径 |
| 3 | 离线页面"保存成功但列表为空" | 保存的文件确实在 `external_files/offline/`（22:12–22:41 四次） | 同上，等 `opendir` 观测 |
| 4 | B 态的 `vsandbox` 残留会污染"干净安装" | `vsandbox` 不在容器数据目录，`uninstall` 不清 | **干净安装流程必须显式 `rm -rf /storage/emulated/0/vsandbox`**（已记入流程） |

---

## 四、本轮踩到的操作教训（都写进流程）

| 教训 | 说明 |
| --- | --- |
| **不要 `rm -rf vsandbox` 后手工恢复旧副本** | 旧副本里的绝对路径属于另一个形态（沙箱），恢复后会引入"样式全乱"这种假问题 |
| **不要用 `run-as` 判 app 能否访问** | `runas_app` 域与 `untrusted_app` 不同；实测同目录 app 能写、`run-as` 报 Permission denied |
| **`install -r` 会重置 AppOps** | 装完必须 `appops set … MANAGE_EXTERNAL_STORAGE allow` + `pm grant READ/WRITE_EXTERNAL_STORAGE` |
| **`chmod` 在 `/storage/emulated/0` 上无效** | FUSE 忽略；不要靠改权限解决问题 |
| **`libcTrace` 之前只覆盖 `open/openat`** | 对 `File.exists()/listFiles()` 完全不可见 ⇒ 之前"列表不扫文件系统"的结论**是错的**，已补 `access/stat/lstat/opendir` 埋点 |

---

## 五、当前决定

- **主页异常：暂停修复**（用户决定），仅保留本文与时间线；
- 容器 `1.0.0-0f59779` 已包含 `access/stat/lstat/opendir` 的 `libcTrace` 埋点，可用于下一轮"离线列表数据源"的定位；
- 下一轮测试顺序：`openDiag=1` + `libcTrace=1` → 开离线页面列表 → 读 `libc-trace.log` 的 `opendir/access/stat` 记录。
---

## 六、23:02 之后的定向观测（openDiag + libcTrace，从零清空 trace）

### 6.1 观测设置

| 项 | 值 |
| --- | --- |
| 容器 | `1.0.0-0f59779`（含 `access/stat/lstat/opendir` 埋点） |
| 开关 | `debug.nextvm.openDiag=1`、`debug.nextvm.libcTrace=1` |
| 基线 | `/storage/emulated/0/vsandbox` 已被清空，只重建出 `.nomedia` / `icon/` / `webviewwatch-*.log` |
| trace | 清空后重新累积，`hook stats` = `applied=81 slots=97` |

### 6.2 唯一一条主页记录（决定性）

```
open dirfd=-1 pid=8767 tid=11161 ret=-1 err=2 flags=0x241
     who=libjavacore.so
     path=/storage/emulated/0/vsandbox/mark.via/files/homepage.css
```

- `flags=0x241` = `O_WRONLY|O_CREAT|O_TRUNC` ⇒ 这是**写入/创建**意图；
- `err=2 (ENOENT)` ⇒ **父目录当时不存在**；
- 同一个目录里 `webviewwatch-8767.log` 写入 `err=0` ⇒ **目录后来存在、且 via 有写权限**。

⇒ **结论：via 在"目录还没建好"的时刻就去写 homepage，失败后不重试。**

### 6.3 为什么目录会晚于 via 的写入

`NativeHookBridge.setupAppRedirections` 的 B 态分支只建了：

```kotlin
java.io.File(externalDataRoot, "files").mkdirs()   // vsandbox/<pkg>/external_data/files
java.io.File(externalDataRoot, "cache").mkdirs()   // vsandbox/<pkg>/external_data/cache
```

**漏了内部 `getFilesDir()` 对应的 `vsandbox/<pkg>/files`**（它只在 `VirtualContext.contentDir`
被调用时才 `mkdirs()`，而 via 的主页写入发生在那之前）。

**这是一处明确的实现缺口（待修，本轮不动）**：bind 时应同时创建

```
/storage/emulated/0/vsandbox/<pkg>/files
/storage/emulated/0/vsandbox/<pkg>/cache
/storage/emulated/0/vsandbox/<pkg>/external_data/files
/storage/emulated/0/vsandbox/<pkg>/external_data/cache
```

### 6.4 为什么 `opendir` / `access` / `stat` 埋点一条都没有

| 事实 | 解释 |
| --- | --- |
| trace 里 `open` 503 条，`opendir/access/stat/lstat` **0 条** | `File.exists()` / `File.listFiles()` 走 `libcore.io.Linux` 的 **JNI native 方法**（RegisterNatives 注册），**不经 PLT** ⇒ **GOT patch 拦不到** |
| 与 `docs/架构/架构-native-hook覆盖不到Java层.md` 的结论一致 | 覆盖 Java 层只有 `RegisterNatives` 替换（`JavaIoHooks`）这一条路 |

⇒ **所以"离线页面列表为空"这条，用 native trace 是看不到的**；要观测必须：
① 打开 `JavaIoHooks`（`RegisterNatives`），或
② 从 UI 层取证（`uiautomator dump` 看列表项），或
③ 用 WebView 侧日志。

### 6.5 排除了一个假设

`shared_prefs/features.xml` 只有 `uid` 与 `last_fetched`，**不是"主页已初始化"标记**；
`vsandbox/mark.via/files/features` 也**不存在**。
⇒ **"Via 认为已生成所以不重建"这个假设不成立**；真正原因是 6.2 的时序失败。
