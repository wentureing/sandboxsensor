# 结论：B 态（vsandbox 真路径）与"patch 后的翻译"互斥（2026-11-28，仅记录）

## 一、一句话结论

> **内容目录外部化（B 态）靠"guest 直接访问真实 vsandbox 路径"工作；
> 一旦 `libjavacore` 的 `open` 被 patch（`openDiag` 全量 / G3 白名单），
> `/storage/emulated/0/` → `<sandbox>/sdcard/` 这条全局 sdcard 规则会把 vsandbox 路径也翻译走，
> 目标目录不存在 ⇒ `ENOENT` ⇒ 主页生成失败、网页保存失败。**
> **两者不能同时开。**

---

## 二、证据链

### 2.1 上次成功 vs 这次失败的唯一差别

| 时刻 | `openDiag` | `hook stats` | `libjavacore` 被 patch | 结果 |
| --- | --- | --- | --- | --- |
| 22:12 / 22:23 / 22:41 | **关** | `applied=1 slots=2`（仅 app 库） | ❌ 否 | **保存成功**（`.mht` 落在 `vsandbox/…/external_files/offline/`） |
| 23:02 / 23:04 | **开** | `applied=81 slots=97` | ✅ 是 | **保存/主页全部 ENOENT** |

### 2.2 trace 里的失败记录（全部指向 vsandbox）

```
open ret=-1 err=2 flags=0x241 who=libjavacore.so
     path=/storage/emulated/0/vsandbox/mark.via/files/homepage.css              ← 主页 CSS
open ret=-1 err=2 flags=0x241 who=libjavacore.so
     path=/storage/emulated/0/vsandbox/mark.via/files/features                 ← features
open ret=-1 err=2 flags=0x241 who=libjavacore.so
     path=/storage/emulated/0/vsandbox/mark.via/files/icon/www.baidu.com.png   ← 站点图标
open ret=-1 err=2 flags=0x241 who=libjavacore.so
     path=/storage/emulated/0/vsandbox/mark.via/external_data/files/favicons/… ← favicon
open ret=-1 err=2 flags=0x241 who=libmonochrome_64.so
     path=/storage/emulated/0/vsandbox/mark.via/external_data/files/offline/百度一下.mht  ← 保存网页
```

**注意最后一条**：保存网页由 **`libmonochrome_64.so`（WebView 的 Chromium 库）** 执行 ——
即 `saveWebArchive` 的写入发生在 WebView 一侧，但**同一份路径同样经过我们 patch 的 `open`**。

### 2.3 翻译后的落点也不存在

规则表（`[Dbg/native]` dump）里有：

```
/storage/emulated/0/  ->  <sandbox>/sdcard/
/sdcard/              ->  <sandbox>/sdcard/
```

⇒ `/storage/emulated/0/vsandbox/...` 被这条规则整体替换为 `<sandbox>/sdcard/vsandbox/...`；
而 `open` **只创建文件、不创建目录** ⇒ 该目录不存在 ⇒ `ENOENT`。

实测 `run-as ls <sandbox>/sdcard/vsandbox` → **No such file or directory**（与预期一致）。

### 2.4 同一个目录里"有的能写、有的不能"

| 文件 | flags | 结果 | 解释 |
| --- | --- | --- | --- |
| `webviewwatch-<pid>.log` | `0x441`（`O_APPEND`） | `err=0` | 追加到**已存在的文件**，且该文件在 `<sandbox>/files/`（`/data` 下，不被 sdcard 规则命中） |
| `vsandbox/…/homepage.css` | `0x241`（`O_TRUNC`） | `ENOENT` | 需要在 goal 目录内**新建**文件，而路径已被 sdcard 规则翻译走 |

⇒ 之前误判为"目录权限问题"，实际是**路径被翻译**。

---

## 三、这解释了全部历史现象

| 现象 | 解释 |
| --- | --- |
| 22:12 B 态生效后主页正常、保存成功 | 无 patch ⇒ 不翻译 ⇒ 直接写真路径 |
| 22:44 保存失败 | 我刚 `install -r` 装包 ⇒ **AppOps 被重置**（另一条独立原因） |
| 22:59 干净安装后主页空白 | 我开了 `openDiag` 观测 ⇒ patch 生效 ⇒ 路径被翻译 ⇒ 写失败 |
| 离线列表一直为空 | 保存从没真正落盘（或在未 patch 时才落盘，但列表读取同样受 patch/权限影响） |
| "二次翻译后找不到"（用户早先的判断） | **完全正确** |

---

## 四、修复方向（下轮，不在本轮执行）

**核心：B 态路径必须"豁免翻译"。** 三种做法，推荐程度从高到低：

| 方案 | 做法 | 优点 | 风险 |
| --- | --- | --- | --- |
| **A. identity 规则** | 在 `AppRedirections` 里加一条 `"/storage/emulated/0/vsandbox/"` → **同值**（`/storage/emulated/0/vsandbox/`），利用"最长前缀优先"压过 `/storage/emulated/0/` | 不改 native；规则表自解释；只影响白名单 guest | 需确认同值规则不会引起循环（`redirect_path` 只匹配一次，不会） |
| B. native 早退 | 给 native 传一个"不翻译前缀"（`/storage/emulated/0/vsandbox/`），`redirect_path` 命中即返回空 | 零规则表膨胀 | 需要新增 JNI 参数与全局状态 |
| C. 换根 | B 态不用 `/storage/emulated/0/vsandbox/`，改用 `/data/media/0/…` 等不被 sdcard 规则命中的位置 | 天然豁免 | `/data/media` 对 app 不可见；且不再是"真机形状" |

**同时必须补的一条**：bind 时把 4 个目录建好（`vsandbox/<pkg>/{files,cache}` + `external_data/{files,cache}`），
否则即便翻译修好，第一次写仍会因父目录缺失而 `ENOENT`（`open` 不建目录）。

---

## 五、观测方法的教训

| 教训 | 说明 |
| --- | --- |
| **`openDiag=1` 会改变被测行为** | 它把全量库 patch 上，使 vsandbox 路径被 sdcard 规则翻译 ⇒ **观测即破坏**。以后观测 B 态要用"不 patch libjavacore"的模式，或先修豁免 |
| `opendir/access/stat` 埋点**无效** | Java 层 `File.exists()/listFiles()` 走 JNI（`RegisterNatives`），不经 PLT ⇒ GOT patch 拦不到；本轮 trace 里这三类**零调用**已证实 |
| `webviewwatch` 能写 ≠ 目录可写 | `O_APPEND` 到已存在文件，不证明能在目录内**新建**文件 |
